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
	Installed     bool     `json:"installed"`
	BinaryPath    string   `json:"binary_path,omitempty"`
	ActiveModel   string   `json:"active_model"`
	NoKeyReady    bool     `json:"no_key_ready"`
	McpConfigured bool     `json:"mcp_configured"`
	OllamaURL     string   `json:"ollama_url,omitempty"`
	OllamaModels  []string `json:"ollama_models,omitempty"`
	Models        []string `json:"models"`
}

var (
	ocCacheMu    sync.Mutex
	ocCachedAt   time.Time
	ocCachedMods []string
)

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

	return OpenCodeStatus{
		Installed:     bin != "",
		BinaryPath:    bin,
		ActiveModel:   activeModel,
		NoKeyReady:    bin != "",
		McpConfigured: mcpOK,
		OllamaURL:     ollamaURL,
		OllamaModels:  ollamaModels,
		Models:        models,
	}
}

func (r *Registry) ConfigureOpenCode(model, ollamaURL string) (OpenCodeStatus, error) {
	cfg := r.loadOpenCodeMap()
	if _, ok := cfg["$schema"]; !ok {
		cfg["$schema"] = "https://opencode.ai/config.json"
	}
	cleanModel := strings.TrimSpace(model)
	if cleanModel != "" {
		cfg["model"] = cleanModel
	} else if m, _ := cfg["model"].(string); strings.TrimSpace(m) == "" {
		cfg["model"] = DefaultOpenCodeFreeModels[0]
	}

	cleanOllama := strings.TrimRight(strings.TrimSpace(ollamaURL), "/")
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
		fresh := time.Since(ocCachedAt) < 10*time.Minute && len(ocCachedMods) > 0
		cached := append([]string(nil), ocCachedMods...)
		ocCacheMu.Unlock()
		if !fresh {
			go func(b, home string) {
				ctx, cancel := context.WithTimeout(context.Background(), 6*time.Second)
				defer cancel()
				cmd := exec.CommandContext(ctx, b, "models")
				cmd.Env = BuildRuntimeEnv(home)
				out, err := cmd.Output()
				if err != nil {
					return
				}
				var freeList []string
				for _, line := range strings.Split(string(out), "\n") {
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
