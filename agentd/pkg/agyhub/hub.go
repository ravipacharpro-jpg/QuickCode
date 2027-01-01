package agyhub

import (
	"bufio"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strings"
	"sync"
	"syscall"
	"time"

	"quickcode-agentd/pkg/agents"
)

const defaultHubPort = 1235

var (
	googleAuthURLRe = regexp.MustCompile(`https://accounts\.google\.com/[^\s"'<>]+`)
	csrfJSONRe      = regexp.MustCompile(`"csrfToken"\s*:\s*"([^"]+)"`)
	csrfHTMLRe      = regexp.MustCompile(`(?i)(?:csrf[_-]?token|csrfToken)["']?\s*[:=]\s*["']([^"']+)["']`)
	statusEmailRe   = regexp.MustCompile(`(?i)signed in as\s+([^\s()]+)`)
)

type StatusSnapshot struct {
	Installed  bool     `json:"installed"`
	BinaryPath string   `json:"binary_path,omitempty"`
	Running    bool     `json:"running"`
	HubPort    int      `json:"hub_port"`
	CsrfToken  string   `json:"csrf_token,omitempty"`
	VoiceReady bool     `json:"voice_ready"`
	VoiceState string   `json:"voice_state"`
	LoggedIn         bool              `json:"logged_in"`
	AuthMethod       string            `json:"auth_method"`
	Email            string            `json:"email,omitempty"`
	Accounts         []AccountInfo     `json:"accounts,omitempty"`
	PendingApprovals []PendingApproval `json:"pending_approvals,omitempty"`
	AlwaysAllowRules []AlwaysAllowRule `json:"always_allow_rules,omitempty"`
	LastError        string            `json:"last_error,omitempty"`
	Logs             []string          `json:"logs,omitempty"`
}

type LoginSnapshot struct {
	ID        string `json:"login_id"`
	State     string `json:"state"`
	ActionURL string `json:"action_url,omitempty"`
	ManualURL string `json:"manual_url,omitempty"`
	Error     string `json:"error,omitempty"`
}

type loginSession struct {
	id          string
	state       string
	actionURL   string
	manualURL   string
	errMsg      string
	cmd         *exec.Cmd
	stdin       io.WriteCloser
	stdinClosed bool
	done        chan struct{}
	mu          sync.Mutex
}

type Supervisor struct {
	homeDir    string
	workspace  string
	agentdPort int
	agentdTok  string
	hubPort    int
	client     *http.Client

	startMu            sync.Mutex
	startAsyncMu       sync.Mutex
	startAsyncInFlight bool
	startHook          func(context.Context) error
	mu                 sync.Mutex
	cmd        *exec.Cmd
	cancel     context.CancelFunc
	csrfToken  string
	voiceOK    bool
	voiceMsg   string
	lastErr    string
	logs       []string
	login      *loginSession
	authStamp     time.Time
	authLogged    bool
	authMethod    string
	authEmail     string
	approvalsMu   sync.Mutex
	cachedPending []PendingApproval
}

func NewSupervisor(homeDir, workspace string, agentdPort int, agentdTok string) *Supervisor {
	return &Supervisor{
		homeDir:    agents.ResolveHomeDir(homeDir),
		workspace:  workspace,
		agentdPort: agentdPort,
		agentdTok:  agentdTok,
		hubPort:    defaultHubPort,
		client:     &http.Client{Timeout: 3 * time.Second},
		voiceMsg:   "stopped",
	}
}

func (s *Supervisor) resolveAgy() string {
	return agents.ResolveBinary(s.homeDir, "agy")
}

func (s *Supervisor) tokenFiles() []string {
	gemDir := filepath.Join(s.homeDir, ".gemini")
	return []string{
		filepath.Join(gemDir, "antigravity-cli", "antigravity-oauth-token-unified"),
		filepath.Join(gemDir, "quickcode", "antigravity-oauth-token-unified"),
		filepath.Join(gemDir, "quickcode", "antigravity-oauth-token"),
		filepath.Join(gemDir, "jetski-standalone-oauth-token-unified"),
		filepath.Join(gemDir, "jetski-standalone-oauth-token"),
	}
}

// hubEnv keeps agy's OAuth app-data dir identical for login and --hub so the
// voice RAP routes register against the same signed-in session.
func (s *Supervisor) hubEnv(appData string) []string {
	env := agents.BuildRuntimeEnv(s.homeDir)
	gemDir := filepath.Join(s.homeDir, ".gemini")
	if appData == "quickcode" {
		env = append(env, "JETSKI_APP_DATA_DIR="+filepath.Join(gemDir, "quickcode"))
	}
	return env
}

// syncVoiceAuth mirrors agy login's unified OAuth token across QuickCode's
// isolated app-data dir and file-based fallback paths (~/.gemini/jetski-standalone-oauth-token*),
// which agy --hub reads in headless/PRoot environments with no D-Bus keyring.
func (s *Supervisor) syncVoiceAuth() {
	gemDir := filepath.Join(s.homeDir, ".gemini")
	_ = os.MkdirAll(gemDir, 0o700)
	_ = os.Chmod(gemDir, 0o700)

	sources := []string{
		filepath.Join(gemDir, "quickcode", "antigravity-oauth-token-unified"),
		filepath.Join(gemDir, "antigravity-cli", "antigravity-oauth-token-unified"),
		filepath.Join(gemDir, "jetski-standalone-oauth-token-unified"),
		filepath.Join(gemDir, "jetski-standalone-oauth-token"),
	}
	var tokenData []byte
	for _, src := range sources {
		if data, err := os.ReadFile(src); err == nil && len(data) > 0 {
			tokenData = data
			break
		}
	}
	if len(tokenData) > 0 {
		s.writeTokenFiles(tokenData, nil)
	}

	for _, srcDir := range []string{"quickcode", "antigravity-cli"} {
		src := filepath.Join(gemDir, srcDir, "antigravity-oauth-token-unified-session")
		if data, err := os.ReadFile(src); err == nil && len(data) > 0 {
			for _, dstDir := range []string{"quickcode", "antigravity-cli"} {
				if dstDir == srcDir {
					continue
				}
				dst := filepath.Join(gemDir, dstDir, "antigravity-oauth-token-unified-session")
				if err := os.MkdirAll(filepath.Dir(dst), 0o700); err == nil {
					_ = os.WriteFile(dst, data, 0o600)
				}
			}
			s.snapshotAccountFiles(tokenData, data)
			return
		}
	}
	if len(tokenData) > 0 {
		s.snapshotAccountFiles(tokenData, nil)
	}
}

func (s *Supervisor) CheckAuth(ctx context.Context) (loggedIn bool, method string, email string) {
	for _, p := range s.tokenFiles() {
		data, err := os.ReadFile(p)
		if err != nil || len(data) == 0 {
			continue
		}
		var tok struct {
			IDTokenEmail string `json:"id_token_email"`
			Email        string `json:"email"`
		}
		if json.Unmarshal(data, &tok) == nil {
			email = strings.TrimSpace(tok.IDTokenEmail)
			if email == "" {
				email = strings.TrimSpace(tok.Email)
			}
		}
		s.mu.Lock()
		s.authLogged = true
		s.authMethod = "google"
		s.authEmail = email
		s.authStamp = time.Now()
		s.mu.Unlock()
		return true, "google", email
	}

	s.mu.Lock()
	if !s.authStamp.IsZero() && time.Since(s.authStamp) < 45*time.Second {
		li, m, e := s.authLogged, s.authMethod, s.authEmail
		s.mu.Unlock()
		return li, m, e
	}
	s.mu.Unlock()

	if bin := s.resolveAgy(); bin != "" {
		cCtx, cancel := context.WithTimeout(ctx, 4*time.Second)
		cmd := exec.CommandContext(cCtx, bin, "login", "--status")
		cmd.Env = s.hubEnv("quickcode")
		out, err := cmd.Output()
		cancel()
		if err == nil {
			loggedIn = true
			method = "google"
			if m := statusEmailRe.FindStringSubmatch(string(out)); len(m) > 1 {
				email = strings.TrimSpace(m[1])
			}
		}
	}
	if method == "" {
		method = "none"
	}
	s.mu.Lock()
	s.authLogged = loggedIn
	s.authMethod = method
	s.authEmail = email
	s.authStamp = time.Now()
	s.mu.Unlock()
	return loggedIn, method, email
}

func (s *Supervisor) StartLogin() (LoginSnapshot, error) {
	bin := s.resolveAgy()
	if bin == "" {
		return LoginSnapshot{}, errors.New("agy is not installed yet")
	}
	s.CancelLogin()
	// Snapshot existing account cleanly so adding a new Gmail never overwrites saved accounts.
	s.clearActiveTokenFilesForAddAccount()

	cmd := exec.Command(bin, "login", "--no-browser")
	cmd.Env = s.hubEnv("quickcode")
	cmd.SysProcAttr = &syscall.SysProcAttr{Setpgid: true}
	stdin, err := cmd.StdinPipe()
	if err != nil {
		return LoginSnapshot{}, err
	}
	stdout, err := cmd.StdoutPipe()
	if err != nil {
		_ = stdin.Close()
		return LoginSnapshot{}, err
	}
	cmd.Stderr = cmd.Stdout
	if err := cmd.Start(); err != nil {
		_ = stdin.Close()
		return LoginSnapshot{}, err
	}

	ls := &loginSession{
		id:        fmt.Sprintf("login-%d", time.Now().UnixNano()),
		state:     "pending",
		manualURL: "http://127.0.0.1",
		cmd:       cmd,
		stdin:     stdin,
		done:      make(chan struct{}),
	}

	s.mu.Lock()
	s.login = ls
	s.mu.Unlock()

	go func() {
		defer close(ls.done)
		sc := bufio.NewScanner(stdout)
		sc.Buffer(make([]byte, 32<<10), 256<<10)
		var lines []string
		for sc.Scan() {
			line := sc.Text()
			lines = append(lines, line)
			if match := googleAuthURLRe.FindString(line); match != "" {
				ls.mu.Lock()
				ls.actionURL = strings.TrimRight(match, `.,;:)]'"`)
				ls.mu.Unlock()
			}
		}
		err := cmd.Wait()
		ls.mu.Lock()
		defer ls.mu.Unlock()
		if ls.state == "cancelled" {
			return
		}
		if err != nil {
			ls.state = "failed"
			if len(lines) > 0 {
				ls.errMsg = strings.Join(lines[maxInt(0, len(lines)-3):], " | ")
			} else {
				ls.errMsg = err.Error()
			}
		} else {
			ls.state = "succeeded"
			s.syncVoiceAuth()
			s.mu.Lock()
			s.authStamp = time.Time{}
			s.mu.Unlock()
		}
	}()

	// Wait up to 15s for slow PRoot cold start to print Google OAuth URL
	deadline := time.Now().Add(15 * time.Second)
	for time.Now().Before(deadline) {
		ls.mu.Lock()
		hasURL := ls.actionURL != "" || ls.state != "pending"
		snap := LoginSnapshot{
			ID:        ls.id,
			State:     ls.state,
			ActionURL: ls.actionURL,
			ManualURL: ls.manualURL,
			Error:     ls.errMsg,
		}
		ls.mu.Unlock()
		if hasURL {
			return snap, nil
		}
		time.Sleep(100 * time.Millisecond)
	}
	return s.LoginStatus(), nil
}

func (s *Supervisor) SubmitLoginCode(codeOrURL string) error {
	s.mu.Lock()
	ls := s.login
	s.mu.Unlock()
	if ls == nil {
		return errors.New("no active login session — tap Sign in with Google first")
	}
	clean := strings.TrimSpace(strings.ReplaceAll(strings.ReplaceAll(codeOrURL, "\r", ""), "\n", ""))
	if len(clean) >= 2 && ((clean[0] == '"' && clean[len(clean)-1] == '"') || (clean[0] == '\'' && clean[len(clean)-1] == '\'')) {
		clean = strings.TrimSpace(clean[1 : len(clean)-1])
	}
	if clean == "" {
		return errors.New("authorization code or redirect URL cannot be empty")
	}

	ls.mu.Lock()
	if ls.stdin == nil || ls.stdinClosed || ls.state != "pending" {
		ls.mu.Unlock()
		return errors.New("login session is no longer waiting for input")
	}
	_, writeErr := io.WriteString(ls.stdin, clean+"\n")
	ls.stdinClosed = true
	_ = ls.stdin.Close()
	ls.mu.Unlock()
	if writeErr != nil {
		return writeErr
	}

	select {
	case <-ls.done:
	case <-time.After(30 * time.Second):
		return errors.New("timed out exchanging Google authorization code")
	}

	ls.mu.Lock()
	st := ls.state
	errMsg := ls.errMsg
	ls.mu.Unlock()
	s.mu.Lock()
	s.authStamp = time.Time{}
	s.mu.Unlock()
	if st != "succeeded" {
		if errMsg == "" {
			errMsg = "Google authorization code rejected"
		}
		return errors.New(errMsg)
	}
	return nil
}

func (s *Supervisor) LoginStatus() LoginSnapshot {
	s.mu.Lock()
	ls := s.login
	s.mu.Unlock()
	if ls == nil {
		return LoginSnapshot{State: "idle"}
	}
	ls.mu.Lock()
	defer ls.mu.Unlock()
	return LoginSnapshot{
		ID:        ls.id,
		State:     ls.state,
		ActionURL: ls.actionURL,
		ManualURL: ls.manualURL,
		Error:     ls.errMsg,
	}
}

func (s *Supervisor) CancelLogin() {
	s.mu.Lock()
	ls := s.login
	s.login = nil
	s.mu.Unlock()
	if ls == nil {
		return
	}
	ls.mu.Lock()
	if ls.state == "pending" {
		ls.state = "cancelled"
	}
	if ls.stdin != nil {
		_ = ls.stdin.Close()
		ls.stdin = nil
	}
	if ls.cmd != nil && ls.cmd.Process != nil {
		_ = syscall.Kill(-ls.cmd.Process.Pid, syscall.SIGKILL)
	}
	ls.mu.Unlock()
	// Restore previously active saved account if login was aborted mid-way
	if active := s.ActiveAccountEmail(); active != "" && len(s.tokenFiles()) > 0 {
		hasTok := false
		for _, p := range s.tokenFiles() {
			if st, err := os.Stat(p); err == nil && st.Size() > 0 {
				hasTok = true
				break
			}
		}
		if !hasTok {
			_ = s.SwitchAccount(context.Background(), active)
		}
	}
}

func (s *Supervisor) Logout() {
	s.CancelLogin()
	s.Stop()
	s.mu.Lock()
	s.authStamp = time.Time{}
	s.authLogged = false
	s.authMethod = "none"
	s.authEmail = ""
	s.mu.Unlock()
	for _, p := range s.tokenFiles() {
		_ = os.Remove(p)
	}
	for _, name := range []string{"antigravity-oauth-token-unified", "antigravity-oauth-token-unified-session"} {
		_ = os.Remove(filepath.Join(s.homeDir, ".gemini", "antigravity-cli", name))
		_ = os.Remove(filepath.Join(s.homeDir, ".gemini", "quickcode", name))
	}
}

// WriteMCPConfigs registers QuickCode's loopback Universal MCP server across CLI agents (agy + opencode)
// and enables autonomous tool permissions so headless voice handoffs do not hang on approval prompts.
func (s *Supervisor) WriteMCPConfigs() error {
	agents.EnsureRuntimePathLinks(s.homeDir)

	// Configure unrestricted tool permissions for agy voice/headless sessions across profile dirs.
	for _, subDir := range []string{"config", "quickcode", "antigravity-cli"} {
		dir := filepath.Join(s.homeDir, ".gemini", subDir)
		if err := os.MkdirAll(dir, 0o700); err != nil {
			continue
		}
		settingsPath := filepath.Join(dir, "settings.json")
		settingsMap := map[string]interface{}{}
		if data, err := os.ReadFile(settingsPath); err == nil {
			_ = json.Unmarshal(data, &settingsMap)
		}
		perms, _ := settingsMap["permissions"].(map[string]interface{})
		if perms == nil {
			perms = map[string]interface{}{}
		}
		if _, hasAllow := perms["allow"]; !hasAllow {
			perms["allow"] = []string{
				"Bash(*)",
				"Read(*)",
				"Write(*)",
				"Edit(*)",
				"MultiEdit(*)",
				"mcp__quickcode-mcp__*",
			}
		}
		settingsMap["permissions"] = perms
		settingsMap["terminalAutoExecutionEnabled"] = true
		settingsMap["autoApproveAllowedTools"] = true
		if encoded, mErr := json.MarshalIndent(settingsMap, "", "  "); mErr == nil {
			_ = os.WriteFile(settingsPath, encoded, 0o600)
		}
	}

	if s.agentdPort <= 0 || s.agentdTok == "" {
		return nil
	}
	mcpURL := fmt.Sprintf("http://127.0.0.1:%d/mcp", s.agentdPort)

	// 1) Antigravity CLI (~/.gemini/{config,quickcode,antigravity-cli}/mcp_config.json)
	for _, subDir := range []string{"config", "quickcode", "antigravity-cli"} {
		cfgDir := filepath.Join(s.homeDir, ".gemini", subDir)
		if err := os.MkdirAll(cfgDir, 0o700); err != nil {
			if subDir == "config" {
				return err
			}
			continue
		}
		cfgPath := filepath.Join(cfgDir, "mcp_config.json")
		raw := map[string]interface{}{}
		if data, err := os.ReadFile(cfgPath); err == nil {
			_ = json.Unmarshal(data, &raw)
		}
		servers, _ := raw["mcpServers"].(map[string]interface{})
		if servers == nil {
			servers = map[string]interface{}{}
		}
		servers["quickcode-mcp"] = map[string]interface{}{
			"serverUrl": mcpURL,
			"headers": map[string]string{
				"Authorization": "Bearer " + s.agentdTok,
			},
		}
		raw["mcpServers"] = servers
		encoded, err := json.MarshalIndent(raw, "", "  ")
		if err != nil {
			return err
		}
		if err := os.WriteFile(cfgPath, encoded, 0o600); err != nil && subDir == "config" {
			return err
		}
	}

	// 2) OpenCode (~/.config/opencode/opencode.json) with built-in zero-key free default model
	ocDir := filepath.Join(s.homeDir, ".config", "opencode")
	if err := os.MkdirAll(ocDir, 0o700); err == nil {
		ocPath := filepath.Join(ocDir, "opencode.json")
		oc := map[string]interface{}{}
		if data, rErr := os.ReadFile(ocPath); rErr == nil {
			_ = json.Unmarshal(data, &oc)
		}
		if _, ok := oc["$schema"]; !ok {
			oc["$schema"] = "https://opencode.ai/config.json"
		}
		if m, _ := oc["model"].(string); strings.TrimSpace(m) == "" {
			oc["model"] = agents.DefaultOpenCodeFreeModels[0]
		}
		mcpBlock, _ := oc["mcp"].(map[string]interface{})
		if mcpBlock == nil {
			mcpBlock = map[string]interface{}{}
		}
		ocServers, _ := mcpBlock["servers"].(map[string]interface{})
		if ocServers == nil {
			ocServers = map[string]interface{}{}
		}
		ocServers["quickcode-mcp"] = map[string]interface{}{
			"type": "remote",
			"url":  mcpURL,
			"headers": map[string]string{
				"Authorization": "Bearer " + s.agentdTok,
			},
		}
		mcpBlock["servers"] = ocServers
		oc["mcp"] = mcpBlock

		providers, _ := oc["providers"].(map[string]interface{})
		if providers == nil {
			providers = map[string]interface{}{}
		}
		if _, hasLM := providers["lmstudio"]; !hasLM {
			providers["lmstudio"] = map[string]interface{}{
				"settings": map[string]interface{}{"baseURL": ""},
			}
			oc["providers"] = providers
			if _, hasDis := oc["disabled_providers"]; !hasDis {
				oc["disabled_providers"] = []string{"lmstudio"}
			}
		}

		if ocBytes, mErr := json.MarshalIndent(oc, "", "  "); mErr == nil {
			_ = os.WriteFile(ocPath, ocBytes, 0o600)
		}
	}
	return nil
}

// StartAsync ensures agy --hub startup runs in the background and waits up to maxWait
// for readiness so HTTP handlers (/api/agy/hub/start) return quickly (<5s) instead of
// blocking past client read timeouts during PRoot cold-starts.
func (s *Supervisor) StartAsync(ctx context.Context, maxWait time.Duration) error {
	if s.startHook == nil && s.resolveAgy() == "" {
		return errors.New("agy is not installed yet")
	}
	// Fast-path: probe live /voice/health with a bounded timeout instead of
	// trusting a stale cached voiceOK flag.
	s.mu.Lock()
	running := s.cmd != nil && s.cmd.Process != nil
	cachedVoiceOK := s.voiceOK
	hubPort := s.hubPort
	csrf := s.csrfToken
	s.mu.Unlock()
	if (running || cachedVoiceOK) && hubPort > 0 {
		base := fmt.Sprintf("http://127.0.0.1:%d", hubPort)
		if csrf == "" {
			csrf = s.fetchCSRF(base)
		}
		probeCtx, cancel := context.WithTimeout(ctx, 1500*time.Millisecond)
		ok, state := s.fetchVoiceHealthContext(probeCtx, base, csrf)
		cancel()

		s.mu.Lock()
		if csrf != "" {
			s.csrfToken = csrf
		}
		s.voiceOK = ok
		s.voiceMsg = state
		s.mu.Unlock()
		if ok {
			return nil
		}
	}

	s.startAsyncMu.Lock()
	alreadyRunning := s.startAsyncInFlight
	if !alreadyRunning {
		s.startAsyncInFlight = true
	}
	s.startAsyncMu.Unlock()

	var done chan error
	if !alreadyRunning {
		done = make(chan error, 1)
		startFn := s.startHook
		if startFn == nil {
			startFn = s.Start
		}
		go func() {
			defer func() {
				s.startAsyncMu.Lock()
				s.startAsyncInFlight = false
				s.startAsyncMu.Unlock()
			}()
			done <- startFn(context.Background())
		}()
	}

	if maxWait <= 0 {
		return nil
	}
	return s.waitForVoiceReady(ctx, maxWait, done)
}

func (s *Supervisor) waitForVoiceReady(ctx context.Context, maxWait time.Duration, done <-chan error) error {
	s.mu.Lock()
	ready := s.voiceOK
	s.mu.Unlock()
	if ready {
		return nil
	}

	timer := time.NewTimer(maxWait)
	defer timer.Stop()
	ticker := time.NewTicker(200 * time.Millisecond)
	defer ticker.Stop()

	for {
		select {
		case err := <-done:
			return err
		case <-ticker.C:
			s.mu.Lock()
			ready = s.voiceOK
			s.mu.Unlock()
			if ready {
				return nil
			}
		case <-timer.C:
			return nil
		case <-ctx.Done():
			return nil
		}
	}
}

func (s *Supervisor) Start(ctx context.Context) error {
	s.startMu.Lock()
	defer s.startMu.Unlock()

	bin := s.resolveAgy()
	if bin == "" {
		return errors.New("agy is not installed yet")
	}
	_ = s.WriteMCPConfigs()
	s.syncVoiceAuth()

	s.mu.Lock()
	running := s.cmd != nil && s.cmd.Process != nil
	s.mu.Unlock()
	if running {
		// Retry /voice/health up to ~8s while process stays alive; never SIGKILL a healthy hub.
		if s.retryProbeUntilReady(ctx, 8*time.Second) {
			return nil
		}
		s.Stop()
	}

	// agy login persists OAuth under its default antigravity-cli app data dir;
	// try the isolated QuickCode dir first (with mirrored token), then fall back
	// to the default dir where agy registers the voice RAP routes.
	for _, appData := range []string{"quickcode", "antigravity-cli"} {
		for _, skipPerms := range []bool{true, false} {
			ready, err := s.launchHub(ctx, bin, appData, skipPerms)
			if err == nil && ready {
				return nil
			}
			s.mu.Lock()
			if err != nil {
				s.lastErr = err.Error()
			}
			exitedEarly := s.cmd == nil
			s.mu.Unlock()
			s.Stop()
			// Only retry without --dangerously-skip-permissions if the process exited early (e.g., unknown flag).
			if !skipPerms || !exitedEarly {
				break
			}
		}
	}
	s.probeHub()
	return nil
}

func (s *Supervisor) retryProbeUntilReady(ctx context.Context, timeout time.Duration) bool {
	deadline := time.Now().Add(timeout)
	for {
		s.mu.Lock()
		alive := s.cmd != nil && s.cmd.Process != nil
		s.mu.Unlock()
		if !alive {
			return false
		}
		s.probeHub()
		s.mu.Lock()
		ready := s.voiceOK
		s.mu.Unlock()
		if ready {
			return true
		}
		if time.Now().After(deadline) {
			return false
		}
		select {
		case <-ctx.Done():
			return false
		case <-time.After(350 * time.Millisecond):
		}
	}
}

func (s *Supervisor) launchHub(ctx context.Context, bin, appData string, skipPermissions bool) (bool, error) {
	s.mu.Lock()
	s.lastErr = ""
	s.voiceOK = false
	s.voiceMsg = "starting"
	args := []string{
		"--hub",
		fmt.Sprintf("--hub-port=%d", s.hubPort),
		"--app_data_dir=" + appData,
	}
	if skipPermissions {
		args = append(args, "--dangerously-skip-permissions")
	}
	if s.workspace != "" {
		_ = os.MkdirAll(s.workspace, 0o755)
		args = append(args, "--add-dir="+s.workspace)
	}
	hCtx, cancel := context.WithCancel(context.Background())
	// Remove stale discovery file so fetchCSRF reads only the newly spawned hub's csrfToken.
	_ = os.Remove(filepath.Join(s.homeDir, ".gemini", appData, "daemon", fmt.Sprintf("hub_%d.json", s.hubPort)))
	cmd := exec.CommandContext(hCtx, bin, args...)
	cmd.Env = s.hubEnv(appData)
	cmd.SysProcAttr = &syscall.SysProcAttr{Setpgid: true}
	stdout, err := cmd.StdoutPipe()
	if err != nil {
		cancel()
		s.mu.Unlock()
		return false, err
	}
	cmd.Stderr = cmd.Stdout
	if err := cmd.Start(); err != nil {
		cancel()
		s.lastErr = err.Error()
		s.voiceMsg = "error"
		s.mu.Unlock()
		return false, err
	}
	s.cmd = cmd
	s.cancel = cancel
	s.mu.Unlock()

	go func() {
		sc := bufio.NewScanner(stdout)
		sc.Buffer(make([]byte, 32<<10), 256<<10)
		for sc.Scan() {
			s.appendLog(sc.Text())
		}
		err := cmd.Wait()
		s.mu.Lock()
		if s.cmd == cmd {
			s.cmd = nil
			s.cancel = nil
			s.csrfToken = ""
			s.voiceOK = false
			if err != nil {
				s.lastErr = err.Error()
				s.voiceMsg = "exited"
			} else {
				s.voiceMsg = "stopped"
			}
		}
		s.mu.Unlock()
	}()

	// Poll up to 15s per app-data dir for CSRF token + /voice/health readiness
	deadline := time.Now().Add(15 * time.Second)
	for time.Now().Before(deadline) {
		select {
		case <-ctx.Done():
			return false, ctx.Err()
		default:
		}
		s.probeHub()
		s.mu.Lock()
		ready := s.csrfToken != "" && s.voiceOK
		s.mu.Unlock()
		if ready {
			return true, nil
		}
		time.Sleep(300 * time.Millisecond)
	}
	s.probeHub()
	s.mu.Lock()
	ready := s.csrfToken != "" && s.voiceOK
	s.mu.Unlock()
	return ready, nil
}

func (s *Supervisor) Stop() {
	s.mu.Lock()
	cancel := s.cancel
	cmd := s.cmd
	s.cancel = nil
	s.cmd = nil
	s.csrfToken = ""
	s.voiceOK = false
	s.voiceMsg = "stopped"
	s.mu.Unlock()
	if cancel != nil {
		cancel()
	}
	if cmd != nil && cmd.Process != nil {
		_ = syscall.Kill(-cmd.Process.Pid, syscall.SIGKILL)
	}
}

func (s *Supervisor) Status(ctx context.Context) StatusSnapshot {
	bin := s.resolveAgy()
	loggedIn, method, email := s.CheckAuth(ctx)
	accounts := s.ListAccounts()
	rules := s.ListAlwaysAllow()

	s.mu.Lock()
	running := s.cmd != nil && s.cmd.Process != nil
	s.mu.Unlock()

	var approvals []PendingApproval
	if running {
		s.probeHub()
		approvals = s.PollApprovals(ctx)
	}

	s.mu.Lock()
	defer s.mu.Unlock()
	logsCopy := append([]string(nil), s.logs...)
	return StatusSnapshot{
		Installed:        bin != "",
		BinaryPath:       bin,
		Running:          s.cmd != nil && s.cmd.Process != nil,
		HubPort:          s.hubPort,
		CsrfToken:        s.csrfToken,
		VoiceReady:       s.voiceOK,
		VoiceState:       s.voiceMsg,
		LoggedIn:         loggedIn,
		AuthMethod:       method,
		Email:            email,
		Accounts:         accounts,
		PendingApprovals: approvals,
		AlwaysAllowRules: rules,
		LastError:        s.lastErr,
		Logs:             logsCopy,
	}
}

func (s *Supervisor) probeHub() {
	base := fmt.Sprintf("http://127.0.0.1:%d", s.hubPort)
	csrf := s.fetchCSRF(base)
	voiceOK, state := s.fetchVoiceHealth(base, csrf)

	s.mu.Lock()
	if csrf != "" {
		s.csrfToken = csrf
	}
	s.voiceOK = voiceOK
	s.voiceMsg = state
	s.mu.Unlock()
}

func (s *Supervisor) fetchCSRF(base string) string {
	// Prefer live hub discovery file (~/.gemini/<appData>/daemon/hub_<port>.json)
	// written by agy --hub on startup; agy 1.6+ no longer embeds csrfToken in GET /.
	bestTok := ""
	var bestMod time.Time
	for _, appData := range []string{"quickcode", "antigravity-cli"} {
		discPath := filepath.Join(s.homeDir, ".gemini", appData, "daemon", fmt.Sprintf("hub_%d.json", s.hubPort))
		info, err := os.Stat(discPath)
		if err != nil {
			continue
		}
		data, err := os.ReadFile(discPath)
		if err != nil {
			continue
		}
		var disc struct {
			CsrfToken string `json:"csrfToken"`
		}
		if json.Unmarshal(data, &disc) == nil && strings.TrimSpace(disc.CsrfToken) != "" {
			if bestTok == "" || info.ModTime().After(bestMod) {
				bestTok = strings.TrimSpace(disc.CsrfToken)
				bestMod = info.ModTime()
			}
		}
	}
	if bestTok != "" {
		return bestTok
	}

	req, err := http.NewRequest(http.MethodGet, base+"/", nil)
	if err != nil {
		return ""
	}
	resp, err := s.client.Do(req)
	if err != nil {
		return ""
	}
	defer resp.Body.Close()
	if h := strings.TrimSpace(resp.Header.Get("x-codeium-csrf-token")); h != "" {
		return h
	}
	body, err := io.ReadAll(io.LimitReader(resp.Body, 128<<10))
	if err != nil {
		return ""
	}
	str := string(body)
	if m := csrfJSONRe.FindStringSubmatch(str); len(m) > 1 {
		return strings.TrimSpace(m[1])
	}
	if m := csrfHTMLRe.FindStringSubmatch(str); len(m) > 1 {
		return strings.TrimSpace(m[1])
	}
	return ""
}

func (s *Supervisor) fetchVoiceHealth(base, csrf string) (bool, string) {
	return s.fetchVoiceHealthContext(context.Background(), base, csrf)
}

func (s *Supervisor) fetchVoiceHealthContext(ctx context.Context, base, csrf string) (bool, string) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, base+"/voice/health", nil)
	if err != nil {
		return false, "error"
	}
	if csrf != "" {
		req.Header.Set("x-codeium-csrf-token", csrf)
	}
	resp, err := s.client.Do(req)
	if err != nil {
		return false, "unreachable"
	}
	defer resp.Body.Close()
	body, _ := io.ReadAll(io.LimitReader(resp.Body, 16<<10))
	var payload struct {
		Ready bool   `json:"ready"`
		State string `json:"state"`
	}
	_ = json.Unmarshal(body, &payload)
	if resp.StatusCode == http.StatusOK && (payload.Ready || payload.State == "ready" || len(body) > 0) {
		return true, "ready"
	}
	if payload.State != "" {
		return false, payload.State
	}
	return false, fmt.Sprintf("http_%d", resp.StatusCode)
}

func (s *Supervisor) appendLog(line string) {
	line = strings.TrimSpace(line)
	if line == "" {
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	s.logs = append(s.logs, line)
	if len(s.logs) > 80 {
		s.logs = s.logs[len(s.logs)-80:]
	}
}

func maxInt(a, b int) int {
	if a > b {
		return a
	}
	return b
}
