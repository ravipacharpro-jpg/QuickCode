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
	"strings"
	"syscall"
	"time"

	"quickcode-agentd/pkg/agents"
	"quickcode-agentd/pkg/bootstrap"
	"quickcode-agentd/pkg/channels"
	"quickcode-agentd/pkg/mcp"
)

const tokenEnvVar = "QUICKCODE_AGENTD_TOKEN"

type options struct {
	bind         string
	port         string
	rootDir      string
	manifestPath string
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

	reg := agents.NewDefaultRegistry(opts.agyBin, opts.openCodeBin, opts.claudeBin, opts.codexBin, opts.dshBin)
	ch := channels.NewBridge()
	var manifest *bootstrap.Manifest
	if opts.manifestPath != "" {
		if m, err := bootstrap.LoadManifest(opts.manifestPath); err == nil {
			manifest = m
		} else {
			log.Printf("manifest warning: %v", err)
		}
	}

	ln, err := net.Listen("tcp", net.JoinHostPort(opts.bind, opts.port))
	if err != nil {
		os.Exit(1)
	}

	srv := &http.Server{
		Handler:           newHandler(token, reg, ch, manifest, opts.rootDir, nil),
		ReadHeaderTimeout: 10 * time.Second,
	}

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	go func() {
		<-ctx.Done()
		shutCtx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		_ = srv.Shutdown(shutCtx)
		reg.StopAll()
	}()

	fmt.Printf("READY port=%d\n", ln.Addr().(*net.TCPAddr).Port)
	_ = os.Stdout.Sync()

	if err := srv.Serve(ln); err != nil && !errors.Is(err, http.ErrServerClosed) {
		reg.StopAll()
		os.Exit(1)
	}
}

func newHandler(token string, reg *agents.Registry, ch *channels.Bridge, manifest *bootstrap.Manifest, rootDir string, dispatch mcp.BridgeDispatch) http.Handler {
	mcpSrv := mcp.NewServer(reg, ch, manifest, rootDir, dispatch)
	mux := http.NewServeMux()
	mux.HandleFunc("/health", func(w http.ResponseWriter, r *http.Request) {
		writeJSON(w, http.StatusOK, map[string]interface{}{"ok": true, "agents": reg.SupportedKinds()})
	})
	mux.Handle("/mcp", mcpSrv)
	mux.HandleFunc("/api/agents", func(w http.ResponseWriter, r *http.Request) {
		writeJSON(w, http.StatusOK, map[string]interface{}{"agents": reg.SupportedKinds(), "tasks": reg.List()})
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
	mux.HandleFunc("/api/channels/config", func(w http.ResponseWriter, r *http.Request) {
		if r.Method == http.MethodGet {
			writeJSON(w, http.StatusOK, ch.Status())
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
	return withAuth(token, mux)
}

func parseFlags() options {
	var opts options
	flag.StringVar(&opts.bind, "bind", "127.0.0.1", "loopback bind")
	flag.StringVar(&opts.port, "port", "0", "listen port")
	flag.StringVar(&opts.rootDir, "root", "/data/quickcode", "runtime root")
	flag.StringVar(&opts.manifestPath, "manifest", "", "runtime manifest path")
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
