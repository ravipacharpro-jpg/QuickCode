package main

import (
	"context"
	"crypto/rand"
	"crypto/subtle"
	"encoding/hex"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"log"
	"net"
	"net/http"
	"os"
	"os/signal"
	"path/filepath"
	"strings"
	"syscall"
	"time"

	"quickcode-agentd/pkg/agents"
	"quickcode-agentd/pkg/agyhub"
	"quickcode-agentd/pkg/bootstrap"
	"quickcode-agentd/pkg/channels"
	"quickcode-agentd/pkg/installers"
	"quickcode-agentd/pkg/mcp"
)

const (
	tokenEnvVar       = "QUICKCODE_AGENTD_TOKEN"
	bridgeTokenEnvVar = "QUICKCODE_BRIDGE_TOKEN"
)

type options struct {
	bind         string
	port         string
	homeDir      string
	rootDir      string
	workspace    string
	manifestPath string
	bridgeURL    string
	agyBin       string
	openCodeBin  string
	claudeBin    string
	codexBin     string
	dshBin       string
}

func main() {
	opts := parseFlags()
	if !isLoopback(opts.bind) {
		fmt.Fprintf(os.Stderr, "refusing non-loopback bind %q\n", opts.bind)
		os.Exit(2)
	}
	token, err := resolveToken(os.Getenv(tokenEnvVar))
	if err != nil {
		os.Exit(1)
	}
	home := agents.ResolveHomeDir(opts.homeDir)
	ws := opts.workspace
	if strings.TrimSpace(ws) == "" {
		ws = filepath.Join(home, "workspace")
	}

	ln, err := net.Listen("tcp", net.JoinHostPort(opts.bind, opts.port))
	if err != nil {
		os.Exit(1)
	}
	listenPort := ln.Addr().(*net.TCPAddr).Port

	reg := agents.NewDefaultRegistry(home, opts.agyBin, opts.openCodeBin, opts.claudeBin, opts.codexBin, opts.dshBin)
	ch := channels.NewBridgeWithHome(home)
	hub := agyhub.NewSupervisor(home, ws, listenPort, token)
	agents.EnsureRuntimePathLinks(home)
	_ = hub.WriteMCPConfigs()
	inst := installers.NewManager(home, func(kind agents.Kind) {
		agents.EnsureRuntimePathLinks(home)
		if kind == agents.KindAntigravity || kind == agents.KindOpenCode {
			_ = hub.WriteMCPConfigs()
		}
	})

	var manifest *bootstrap.Manifest
	if opts.manifestPath != "" {
		if m, err := bootstrap.LoadManifest(opts.manifestPath); err == nil {
			manifest = m
		} else {
			log.Printf("manifest warning: %v", err)
		}
	}

	srv := &http.Server{
		Handler:           newHandler(token, reg, ch, inst, hub, manifest, opts.rootDir, opts.bridgeURL, os.Getenv(bridgeTokenEnvVar)),
		ReadHeaderTimeout: 10 * time.Second,
	}

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	go func() {
		<-ctx.Done()
		shutCtx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		_ = srv.Shutdown(shutCtx)
		hub.Stop()
		reg.StopAll()
	}()

	// If agy is already installed and logged in, warm the hub automatically in background.
	go func() {
		if loggedIn, _, _ := hub.CheckAuth(context.Background()); loggedIn {
			_ = hub.Start(context.Background())
		}
	}()

	fmt.Printf("READY port=%d\n", listenPort)
	_ = os.Stdout.Sync()

	if err := srv.Serve(ln); err != nil && !errors.Is(err, http.ErrServerClosed) {
		hub.Stop()
		reg.StopAll()
		os.Exit(1)
	}
}

func newHandler(token string, reg *agents.Registry, ch *channels.Bridge, inst *installers.Manager, hub *agyhub.Supervisor, manifest *bootstrap.Manifest, rootDir, bridgeURL, bridgeToken string) http.Handler {
	mcpSrv := mcp.NewServer(reg, ch, manifest, rootDir, bridgeURL, bridgeToken)
	reg.SetOnTaskFinished(func(t agents.Task) {
		mcpSrv.BroadcastEvent("notifications/task_finished", t)
	})
	mux := http.NewServeMux()
	mux.HandleFunc("/health", func(w http.ResponseWriter, r *http.Request) {
		writeJSON(w, http.StatusOK, map[string]interface{}{
			"ok":     true,
			"agents": reg.SupportedKinds(),
		})
	})
	mux.Handle("/mcp", mcpSrv)

	mux.HandleFunc("/api/agents", func(w http.ResponseWriter, r *http.Request) {
		probe := r.URL.Query().Get("probe") == "1"
		writeJSON(w, http.StatusOK, map[string]interface{}{
			"agents":  reg.SupportedKinds(),
			"catalog": reg.Catalog(probe),
			"tasks":   reg.List(),
			"jobs":    inst.Jobs(),
		})
	})
	mux.HandleFunc("/api/agents/delegate", func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
			return
		}
		var body struct {
			Agent     string `json:"agent"`
			Workspace string `json:"workspace"`
			Prompt    string `json:"prompt"`
		}
		if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": err.Error()})
			return
		}
		kind, ok := agents.ValidKind(body.Agent)
		if !ok {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": "unsupported agent"})
			return
		}
		t, err := reg.Delegate(kind, body.Workspace, body.Prompt)
		if err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": err.Error()})
			return
		}
		writeJSON(w, http.StatusAccepted, t)
	})
	mux.HandleFunc("/api/agents/tasks/stop", func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
			return
		}
		var body struct {
			TaskID string `json:"task_id"`
		}
		if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, map[string]bool{"stopped": reg.Stop(body.TaskID)})
	})
	mux.HandleFunc("/api/agents/install", func(w http.ResponseWriter, r *http.Request) {
		if r.Method == http.MethodGet {
			writeJSON(w, http.StatusOK, map[string]interface{}{"jobs": inst.Jobs()})
			return
		}
		if r.Method != http.MethodPost {
			http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
			return
		}
		var body struct {
			Agent string `json:"agent"`
		}
		if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": err.Error()})
			return
		}
		kind, ok := agents.ValidKind(body.Agent)
		if !ok {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": "unsupported agent"})
			return
		}
		snap, err := inst.StartInstall(kind)
		if err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": err.Error()})
			return
		}
		writeJSON(w, http.StatusAccepted, snap)
	})

	mux.HandleFunc("/api/shell/exec", func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
			return
		}
		var body struct {
			Command   string `json:"command"`
			Workspace string `json:"workspace"`
		}
		if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": err.Error()})
			return
		}
		runCtx, cancel := context.WithTimeout(r.Context(), 2*time.Minute)
		defer cancel()
		out, code, err := reg.ExecShell(runCtx, body.Workspace, body.Command)
		errText := ""
		if err != nil {
			errText = err.Error()
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{
			"exit_code": code,
			"output":    out,
			"error":     errText,
		})
	})

	// OpenCode no-API-key & custom key/mode configuration
	mux.HandleFunc("/api/opencode/config", func(w http.ResponseWriter, r *http.Request) {
		if r.Method == http.MethodGet {
			writeJSON(w, http.StatusOK, reg.GetOpenCodeStatus())
			return
		}
		if r.Method != http.MethodPost {
			http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
			return
		}
		var body agents.OpenCodeConfigParams
		if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": err.Error()})
			return
		}
		st, err := reg.ConfigureOpenCode(body)
		if err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]interface{}{"error": err.Error(), "status": st})
			return
		}
		writeJSON(w, http.StatusOK, st)
	})

	// Antigravity (agy) model / execution mode / Live Voice preset config
	mux.HandleFunc("/api/agy/config", func(w http.ResponseWriter, r *http.Request) {
		if r.Method == http.MethodGet {
			writeJSON(w, http.StatusOK, reg.GetAgyStatus())
			return
		}
		if r.Method != http.MethodPost {
			http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
			return
		}
		var body struct {
			Model     string `json:"model"`
			Mode      string `json:"mode"`
			Effort    string `json:"effort"`
			VoiceName string `json:"voice_name"`
		}
		if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": err.Error()})
			return
		}
		st, err := reg.ConfigureAgy(body.Model, body.Mode, body.VoiceName, body.Effort)
		if err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]interface{}{"error": err.Error(), "status": st})
			return
		}
		writeJSON(w, http.StatusOK, st)
	})

	// Google OAuth + agy --hub lifecycle routes for Live Voice
	mux.HandleFunc("/api/agy/hub/status", func(w http.ResponseWriter, r *http.Request) {
		writeJSON(w, http.StatusOK, hub.Status(r.Context()))
	})
	mux.HandleFunc("/api/agy/hub/start", func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
			return
		}
		if err := hub.StartAsync(r.Context(), 3500*time.Millisecond); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]interface{}{"ok": false, "error": err.Error(), "status": hub.Status(r.Context())})
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"ok": true, "status": hub.Status(r.Context())})
	})
	mux.HandleFunc("/api/agy/hub/stop", func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
			return
		}
		hub.Stop()
		writeJSON(w, http.StatusOK, map[string]interface{}{"ok": true})
	})
	mux.HandleFunc("/api/agy/auth/login", func(w http.ResponseWriter, r *http.Request) {
		if r.Method == http.MethodGet {
			writeJSON(w, http.StatusOK, hub.LoginStatus())
			return
		}
		if r.Method != http.MethodPost {
			http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
			return
		}
		snap, err := hub.StartLogin()
		if err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, snap)
	})
	mux.HandleFunc("/api/agy/auth/complete", func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
			return
		}
		var body struct {
			Input string `json:"input"`
		}
		if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": err.Error()})
			return
		}
		if err := hub.SubmitLoginCode(body.Input); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, hub.LoginStatus())
	})
	mux.HandleFunc("/api/agy/auth/logout", func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
			return
		}
		hub.Logout()
		writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
	})
	mux.HandleFunc("/api/agy/accounts/switch", func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
			return
		}
		var body struct {
			Email string `json:"email"`
		}
		if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": err.Error()})
			return
		}
		if err := hub.SwitchAccount(r.Context(), body.Email); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, hub.Status(r.Context()))
	})
	mux.HandleFunc("/api/agy/accounts/remove", func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
			return
		}
		var body struct {
			Email string `json:"email"`
		}
		if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": err.Error()})
			return
		}
		if err := hub.RemoveAccount(r.Context(), body.Email); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, hub.Status(r.Context()))
	})
	mux.HandleFunc("/api/agy/approvals", func(w http.ResponseWriter, r *http.Request) {
		writeJSON(w, http.StatusOK, map[string]interface{}{
			"pending":      hub.PollApprovals(r.Context()),
			"always_allow": hub.ListAlwaysAllow(),
		})
	})
	mux.HandleFunc("/api/agy/approvals/respond", func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
			return
		}
		var body agyhub.RespondApprovalRequest
		if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": err.Error()})
			return
		}
		pending, err := hub.RespondApproval(r.Context(), body, nil)
		if err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{
			"ok":           true,
			"pending":      pending,
			"always_allow": hub.ListAlwaysAllow(),
		})
	})
	mux.HandleFunc("/api/agy/approvals/rules/remove", func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
			return
		}
		var body struct {
			Key string `json:"key"`
		}
		if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": err.Error()})
			return
		}
		rules := hub.RemoveAlwaysAllow(body.Key)
		writeJSON(w, http.StatusOK, map[string]interface{}{"ok": true, "always_allow": rules})
	})

	// Phase 3 Telegram & Webhook Channel Bridge routes
	mux.HandleFunc("/api/channels/config", func(w http.ResponseWriter, r *http.Request) {
		if r.Method == http.MethodGet {
			writeJSON(w, http.StatusOK, ch.Status())
			return
		}
		if r.Method != http.MethodPost {
			http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
			return
		}
		var cfg channels.Config
		if err := json.NewDecoder(r.Body).Decode(&cfg); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": err.Error()})
			return
		}
		ch.Configure(cfg)
		writeJSON(w, http.StatusOK, ch.Status())
	})
	mux.HandleFunc("/api/channels/send", func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
			return
		}
		var body struct {
			Channel string `json:"channel"`
			Text    string `json:"text"`
		}
		if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": err.Error()})
			return
		}
		rec, err := ch.Send(r.Context(), body.Channel, body.Text)
		if err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]interface{}{"ok": false, "record": rec, "error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"ok": true, "record": rec, "status": ch.Status()})
	})

	return withAuth(token, mux)
}

func parseFlags() options {
	var opts options
	flag.StringVar(&opts.bind, "bind", "127.0.0.1", "loopback bind")
	flag.StringVar(&opts.port, "port", "0", "listen port")
	flag.StringVar(&opts.homeDir, "home", "", "guest home directory")
	flag.StringVar(&opts.rootDir, "root", "/", "runtime root")
	flag.StringVar(&opts.workspace, "workspace", "", "default workspace directory")
	flag.StringVar(&opts.manifestPath, "manifest", "", "runtime manifest path")
	flag.StringVar(&opts.bridgeURL, "bridge-url", "", "Android loopback host bridge URL")
	flag.StringVar(&opts.agyBin, "agy-bin", "", "agy path")
	flag.StringVar(&opts.openCodeBin, "opencode-bin", "", "opencode path")
	flag.StringVar(&opts.claudeBin, "claude-bin", "", "claude path")
	flag.StringVar(&opts.codexBin, "codex-bin", "", "codex path")
	flag.StringVar(&opts.dshBin, "dsh-bin", "", "dsh path")
	flag.Parse()
	return opts
}

func isLoopback(bind string) bool {
	if strings.EqualFold(bind, "localhost") {
		return true
	}
	ip := net.ParseIP(bind)
	return ip != nil && ip.IsLoopback()
}

func resolveToken(env string) (string, error) {
	if t := strings.TrimSpace(env); t != "" {
		return t, nil
	}
	buf := make([]byte, 32)
	if _, err := rand.Read(buf); err != nil {
		return "", err
	}
	return hex.EncodeToString(buf), nil
}

func withAuth(token string, next http.Handler) http.Handler {
	expected := []byte(token)
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/health" {
			next.ServeHTTP(w, r)
			return
		}
		auth := r.Header.Get("Authorization")
		if !strings.HasPrefix(auth, "Bearer ") {
			writeJSON(w, http.StatusUnauthorized, map[string]string{"error": "unauthorized"})
			return
		}
		got := strings.TrimSpace(strings.TrimPrefix(auth, "Bearer "))
		if len(got) != len(expected) || subtle.ConstantTimeCompare(expected, []byte(got)) != 1 {
			writeJSON(w, http.StatusUnauthorized, map[string]string{"error": "unauthorized"})
			return
		}
		next.ServeHTTP(w, r)
	})
}

func writeJSON(w http.ResponseWriter, code int, v interface{}) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(v)
}
