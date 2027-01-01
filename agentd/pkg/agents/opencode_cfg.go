package agents

import (
	"context"
	"encoding/json"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"sync"
	"syscall"
	"time"
)

var DefaultOpenCodeFreeModels = []string{
	"opencode/big-pickle",
	"opencode/deepseek-v4.1-flash-free",
	"opencode/mimo-v2.6-flash-free",
	"opencode/nemotron-3.5-lightning-free",
	"opencode/crux-alpha-free",
	"opencode/iceman-free",
	"opencode/flint-v1.1-free",
}

type OpenCodeStatus struct {
	Installed      bool     `json:"installed"`
	BinaryPath     string   `json:"binary_path,omitempty"`
	ActiveModel    string   `json:"active_model"`
	Mode           string   `json:"mode"`
	Effort         string   `json:"effort"`
	NoKeyReady     bool     `json:"no_key_ready"`
	McpConfigured  bool     `json:"mcp_configured"`
	OllamaURL      string   `json:"ollama_url,omitempty"`
	OllamaModels   []string `json:"ollama_models,omitempty"`
	Models         []string `json:"models"`
	CustomProvider string   `json:"custom_provider,omitempty"`
	CustomBaseURL  string   `json:"custom_base_url,omitempty"`
	HasCustomKey   bool     `json:"has_custom_key"`
	APIKeyHint     string   `json:"api_key_hint,omitempty"`
}

type OpenCodeConfigParams struct {
	Model          string `json:"model"`
	Mode           string `json:"mode"`
	Effort         string `json:"effort"`
	OllamaURL      string `json:"ollama_url"`
	CustomProvider string `json:"custom_provider"`
	CustomBaseURL  string `json:"custom_base_url"`
	CustomAPIKey   string `json:"custom_api_key"`
	ClearCustomKey bool   `json:"clear_custom_key"`
}

type AgyStatus struct {
	Model           string   `json:"model"`
	Mode            string   `json:"mode"`
	Effort          string   `json:"effort"`
	VoiceName       string   `json:"voice_name"`
	AvailableModels []string `json:"available_models"`
	AvailableModes  []string `json:"available_modes"`
	AvailableVoices []string `json:"available_voices"`
}

type agentPrefs struct {
	OpenCodeMode   string `json:"opencode_mode,omitempty"`
	OpenCodeEffort string `json:"opencode_effort,omitempty"`
	CustomProvider string `json:"custom_provider,omitempty"`
	CustomBaseURL  string `json:"custom_base_url,omitempty"`
	CustomAPIKey   string `json:"custom_api_key,omitempty"`
	AgyModel       string `json:"agy_model,omitempty"`
	AgyMode        string `json:"agy_mode,omitempty"`
	AgyEffort      string `json:"agy_effort,omitempty"`
	AgyVoice       string `json:"agy_voice,omitempty"`
}

var (
	DefaultAgyModels = []string{"", "gemini-2.5-pro", "gemini-2.5-flash"}
	DefaultAgyModes  = []string{"auto", "accept-edits", "plan"}
	DefaultAgyVoices = []string{"Fola", "Kore", "Aoede", "Puck", "Charon", "Fenrir"}
)

var (
	ocCacheMu    sync.Mutex
	ocCachedAt   time.Time
	ocLastProbe  time.Time
	ocProbing    bool
	ocCachedMods []string
)

func normalizeEffort(raw string) string {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "low":
		return "low"
	case "high":
		return "high"
	default:
		return "medium"
	}
}

func (r *Registry) openCodeConfigPath() string {
	return filepath.Join(r.homeDir, ".config", "opencode", "opencode.json")
}

func (r *Registry) loadOpenCodeMap() map[string]interface{} {
	cfg := map[string]interface{}{}
	if data, err := os.ReadFile(r.openCodeConfigPath()); err == nil {
		_ = json.Unmarshal(data, &cfg)
	}
	return cfg
}

func (r *Registry) saveOpenCodeMap(cfg map[string]interface{}) error {
	p := r.openCodeConfigPath()
	if err := os.MkdirAll(filepath.Dir(p), 0o700); err != nil {
		return err
	}
	encoded, err := json.MarshalIndent(cfg, "", "  ")
	if err != nil {
		return err
	}
	return os.WriteFile(p, encoded, 0o600)
}

func (r *Registry) prefsPath() string {
	return filepath.Join(r.homeDir, ".config", "quickcode", "agent_prefs.json")
}

func (r *Registry) loadPrefs() agentPrefs {
	var p agentPrefs
	if data, err := os.ReadFile(r.prefsPath()); err == nil {
		_ = json.Unmarshal(data, &p)
	}
	if p.OpenCodeMode != "plan" {
		p.OpenCodeMode = "build"
	}
	p.OpenCodeEffort = normalizeEffort(p.OpenCodeEffort)
	if p.AgyMode != "accept-edits" && p.AgyMode != "plan" {
		p.AgyMode = "auto"
	}
	p.AgyEffort = normalizeEffort(p.AgyEffort)
	if strings.TrimSpace(p.AgyVoice) == "" {
		p.AgyVoice = "Fola"
	}
	return p
}

func (r *Registry) savePrefs(p agentPrefs) error {
	path := r.prefsPath()
	if err := os.MkdirAll(filepath.Dir(path), 0o700); err != nil {
		return err
	}
	encoded, err := json.MarshalIndent(p, "", "  ")
	if err != nil {
		return err
	}
	return os.WriteFile(path, encoded, 0o600)
}

func maskKeyHint(k string) string {
	k = strings.TrimSpace(k)
	if k == "" {
		return ""
	}
	if len(k) <= 8 {
		return "••••"
	}
	return k[:4] + "…" + k[len(k)-3:]
}

func normalizeProvider(raw string) string {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "openai":
		return "openai"
	case "anthropic":
		return "anthropic"
	case "google", "gemini":
		return "google"
	case "deepseek":
		return "deepseek"
	case "custom":
		return "custom"
	default:
		return "openrouter"
	}
}

func (r *Registry) SelectedOpenCodeMode() string {
	return r.loadPrefs().OpenCodeMode
}

func (r *Registry) SelectedOpenCodeEffort() string {
	return r.loadPrefs().OpenCodeEffort
}

func (r *Registry) SelectedOpenCodeEnv() []string {
	p := r.loadPrefs()
	env := []string{
		"OPENCODE_EFFORT=" + normalizeEffort(p.OpenCodeEffort),
		"QUICKCODE_MODEL_EFFORT=" + normalizeEffort(p.OpenCodeEffort),
	}
	k := strings.TrimSpace(p.CustomAPIKey)
	if k == "" {
		return env
	}
	switch normalizeProvider(p.CustomProvider) {
	case "openai":
		return append(env, "OPENAI_API_KEY="+k)
	case "anthropic":
		return append(env, "ANTHROPIC_API_KEY="+k)
	case "google":
		return append(env, "GEMINI_API_KEY="+k, "GOOGLE_GENERATIVE_AI_API_KEY="+k)
	case "deepseek":
		return append(env, "DEEPSEEK_API_KEY="+k)
	case "custom":
		return append(env, "OPENAI_API_KEY="+k)
	default:
		return append(env, "OPENROUTER_API_KEY="+k)
	}
}

func (r *Registry) GetAgyStatus() AgyStatus {
	p := r.loadPrefs()
	return AgyStatus{
		Model:           strings.TrimSpace(p.AgyModel),
		Mode:            p.AgyMode,
		Effort:          p.AgyEffort,
		VoiceName:       p.AgyVoice,
		AvailableModels: append([]string(nil), DefaultAgyModels...),
		AvailableModes:  append([]string(nil), DefaultAgyModes...),
		AvailableVoices: append([]string(nil), DefaultAgyVoices...),
	}
}

func (r *Registry) ConfigureAgy(model, mode, voiceName, effort string) (AgyStatus, error) {
	p := r.loadPrefs()
	if mode != "" {
		switch strings.ToLower(strings.TrimSpace(mode)) {
		case "accept-edits", "plan", "auto":
			p.AgyMode = strings.ToLower(strings.TrimSpace(mode))
		}
	}
	if strings.TrimSpace(effort) != "" {
		p.AgyEffort = normalizeEffort(effort)
	}
	// model may intentionally be cleared back to "" (auto default)
	if mode != "" || model != "" || (voiceName == "" && effort == "") {
		p.AgyModel = strings.TrimSpace(model)
	}
	if strings.TrimSpace(voiceName) != "" {
		p.AgyVoice = strings.TrimSpace(voiceName)
	}
	if err := r.savePrefs(p); err != nil {
		return r.GetAgyStatus(), err
	}
	return r.GetAgyStatus(), nil
}

func (r *Registry) SelectedOpenCodeModel() string {
	cfg := r.loadOpenCodeMap()
	if m, _ := cfg["model"].(string); strings.TrimSpace(m) != "" {
		return strings.TrimSpace(m)
	}
	return DefaultOpenCodeFreeModels[0]
}

func (r *Registry) GetOpenCodeStatus() OpenCodeStatus {
	bin := ResolveBinary(r.homeDir, "opencode")
	cfg := r.loadOpenCodeMap()
	activeModel, _ := cfg["model"].(string)
	if strings.TrimSpace(activeModel) == "" {
		activeModel = DefaultOpenCodeFreeModels[0]
	}

	mcpOK := false
	if mcpBlock, ok := cfg["mcp"].(map[string]interface{}); ok {
		if servers, ok := mcpBlock["servers"].(map[string]interface{}); ok {
			if _, hasQC := servers["quickcode-mcp"]; hasQC {
				mcpOK = true
			}
		}
	}

	ollamaURL := "http://127.0.0.1:11434"
	if providers, ok := cfg["providers"].(map[string]interface{}); ok {
		if ol, ok := providers["ollama"].(map[string]interface{}); ok {
			if settings, ok := ol["settings"].(map[string]interface{}); ok {
				if base, _ := settings["baseURL"].(string); strings.TrimSpace(base) != "" {
					ollamaURL = strings.TrimSuffix(strings.TrimSuffix(strings.TrimSpace(base), "/v1"), "/")
				}
			}
		}
	}

	ollamaModels := probeOllamaTags(ollamaURL)
	models := r.discoverOpenCodeModels(bin, ollamaModels)
	prefs := r.loadPrefs()

	return OpenCodeStatus{
		Installed:      bin != "",
		BinaryPath:     bin,
		ActiveModel:    activeModel,
		Mode:           prefs.OpenCodeMode,
		Effort:         prefs.OpenCodeEffort,
		NoKeyReady:     bin != "",
		McpConfigured:  mcpOK,
		OllamaURL:      ollamaURL,
		OllamaModels:   ollamaModels,
		Models:         models,
		CustomProvider: prefs.CustomProvider,
		CustomBaseURL:  prefs.CustomBaseURL,
		HasCustomKey:   strings.TrimSpace(prefs.CustomAPIKey) != "",
		APIKeyHint:     maskKeyHint(prefs.CustomAPIKey),
	}
}

func (r *Registry) ConfigureOpenCode(params OpenCodeConfigParams) (OpenCodeStatus, error) {
	cfg := r.loadOpenCodeMap()
	prefs := r.loadPrefs()
	if _, ok := cfg["$schema"]; !ok {
		cfg["$schema"] = "https://opencode.ai/config.json"
	}
	cleanModel := strings.TrimSpace(params.Model)
	if cleanModel != "" {
		cfg["model"] = cleanModel
	} else if m, _ := cfg["model"].(string); strings.TrimSpace(m) == "" {
		cfg["model"] = DefaultOpenCodeFreeModels[0]
	}

	if m := strings.ToLower(strings.TrimSpace(params.Mode)); m == "build" || m == "plan" {
		prefs.OpenCodeMode = m
	}
	if strings.TrimSpace(params.Effort) != "" {
		prefs.OpenCodeEffort = normalizeEffort(params.Effort)
	}
	if params.ClearCustomKey {
		prefs.CustomAPIKey = ""
		prefs.CustomBaseURL = ""
		prefs.CustomProvider = ""
		if providers, ok := cfg["providers"].(map[string]interface{}); ok {
			delete(providers, "custom")
		}
	} else {
		if strings.TrimSpace(params.CustomProvider) != "" {
			prefs.CustomProvider = normalizeProvider(params.CustomProvider)
		}
		if strings.TrimSpace(params.CustomBaseURL) != "" {
			prefs.CustomBaseURL = strings.TrimRight(strings.TrimSpace(params.CustomBaseURL), "/")
		}
		if strings.TrimSpace(params.CustomAPIKey) != "" {
			prefs.CustomAPIKey = strings.TrimSpace(params.CustomAPIKey)
		}
	}

	if prefs.CustomProvider == "custom" && prefs.CustomBaseURL != "" && prefs.CustomAPIKey != "" {
		providers, _ := cfg["providers"].(map[string]interface{})
		if providers == nil {
			providers = map[string]interface{}{}
		}
		customModelID := strings.TrimPrefix(cleanModel, "custom/")
		if customModelID == "" || customModelID == cleanModel {
			customModelID = "default"
		}
		providers["custom"] = map[string]interface{}{
			"name":    "Custom OpenAI-Compatible",
			"package": "@ai-sdk/openai-compatible",
			"settings": map[string]interface{}{
				"baseURL": prefs.CustomBaseURL,
				"apiKey":  prefs.CustomAPIKey,
			},
			"models": map[string]interface{}{
				customModelID: map[string]interface{}{
					"name":         customModelID,
					"capabilities": map[string]interface{}{"tools": true, "input": []string{"text"}, "output": []string{"text"}},
				},
			},
		}
		cfg["providers"] = providers
	}

	cleanOllama := strings.TrimRight(strings.TrimSpace(params.OllamaURL), "/")
	if cleanOllama != "" {
		providers, _ := cfg["providers"].(map[string]interface{})
		if providers == nil {
			providers = map[string]interface{}{}
		}
		tags := probeOllamaTags(cleanOllama)
		modelEntries := map[string]interface{}{}
		for _, m := range tags {
			shortID := strings.TrimPrefix(m, "ollama/")
			modelEntries[shortID] = map[string]interface{}{
				"name":         shortID,
				"capabilities": map[string]interface{}{"tools": true, "input": []string{"text"}, "output": []string{"text"}},
			}
		}
		if len(modelEntries) == 0 && strings.HasPrefix(cleanModel, "ollama/") {
			shortID := strings.TrimPrefix(cleanModel, "ollama/")
			modelEntries[shortID] = map[string]interface{}{
				"name":         shortID,
				"capabilities": map[string]interface{}{"tools": true, "input": []string{"text"}, "output": []string{"text"}},
			}
		}
		if len(modelEntries) > 0 {
			providers["ollama"] = map[string]interface{}{
				"name":    "Ollama Local (No API Key)",
				"package": "@ai-sdk/openai-compatible",
				"settings": map[string]interface{}{
					"baseURL": strings.TrimSuffix(cleanOllama, "/v1") + "/v1",
					"apiKey":  "ollama",
				},
				"models": modelEntries,
			}
			cfg["providers"] = providers
		}
	}

	if err := r.savePrefs(prefs); err != nil {
		return r.GetOpenCodeStatus(), err
	}
	if err := r.saveOpenCodeMap(cfg); err != nil {
		return r.GetOpenCodeStatus(), err
	}
	return r.GetOpenCodeStatus(), nil
}

func (r *Registry) discoverOpenCodeModels(bin string, ollamaModels []string) []string {
	seen := map[string]bool{}
	var merged []string
	add := func(m string) {
		m = strings.TrimSpace(m)
		if m != "" && !seen[m] {
			seen[m] = true
			merged = append(merged, m)
		}
	}
	for _, m := range ollamaModels {
		add(m)
	}
	for _, m := range DefaultOpenCodeFreeModels {
		add(m)
	}

	if bin != "" {
		ocCacheMu.Lock()
		fresh := !ocLastProbe.IsZero() && time.Since(ocLastProbe) < 10*time.Minute
		busy := ocProbing
		cached := append([]string(nil), ocCachedMods...)
		if !fresh && !busy {
			ocProbing = true
			ocLastProbe = time.Now()
		}
		ocCacheMu.Unlock()
		if !fresh && !busy {
			go func(b, home string) {
				defer func() {
					ocCacheMu.Lock()
					ocProbing = false
					ocCacheMu.Unlock()
				}()
				ctx, cancel := context.WithTimeout(context.Background(), 6*time.Second)
				defer cancel()
				cmd := exec.Command(b, "models")
				cmd.Env = BuildRuntimeEnv(home)
				cmd.SysProcAttr = &syscall.SysProcAttr{Setpgid: true}
				var outBuf strings.Builder
				cmd.Stdout = &outBuf
				if err := cmd.Start(); err != nil {
					return
				}
				done := make(chan error, 1)
				go func() {
					done <- cmd.Wait()
				}()
				select {
				case <-ctx.Done():
					if cmd.Process != nil {
						_ = syscall.Kill(-cmd.Process.Pid, syscall.SIGKILL)
					}
					<-done
					return
				case err := <-done:
					if cmd.Process != nil {
						// Kill any orphaned child daemon (e.g. opencode serve --service) in its pgid.
						_ = syscall.Kill(-cmd.Process.Pid, syscall.SIGKILL)
					}
					if err != nil {
						return
					}
				}
				var freeList []string
				for _, line := range strings.Split(outBuf.String(), "\n") {
					line = strings.TrimSpace(line)
					if strings.HasPrefix(line, "opencode/") && (strings.HasSuffix(line, "-free") || line == "opencode/big-pickle") {
						freeList = append(freeList, line)
					}
				}
				if len(freeList) > 0 {
					ocCacheMu.Lock()
					ocCachedAt = time.Now()
					ocCachedMods = freeList
					ocCacheMu.Unlock()
				}
			}(bin, r.homeDir)
		}
		for _, m := range cached {
			add(m)
		}
	}
	return merged
}

func probeOllamaTags(baseURL string) []string {
	clean := strings.TrimRight(strings.TrimSpace(baseURL), "/")
	if clean == "" {
		clean = "http://127.0.0.1:11434"
	}
	if !strings.HasPrefix(clean, "http://127.0.0.1") && !strings.HasPrefix(clean, "http://localhost") {
		return nil
	}
	client := &http.Client{Timeout: 350 * time.Millisecond}
	resp, err := client.Get(strings.TrimSuffix(clean, "/v1") + "/api/tags")
	if err != nil {
		return nil
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return nil
	}
	var payload struct {
		Models []struct {
			Name string `json:"name"`
		} `json:"models"`
	}
	if err := json.NewDecoder(resp.Body).Decode(&payload); err != nil {
		return nil
	}
	out := make([]string, 0, len(payload.Models))
	for _, m := range payload.Models {
		if n := strings.TrimSpace(m.Name); n != "" {
			out = append(out, "ollama/"+n)
		}
	}
	return out
}
