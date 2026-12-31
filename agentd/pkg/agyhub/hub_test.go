package agyhub

import (
	"context"
	"fmt"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"
)

func TestSyncVoiceAuthMirrorsUnifiedAndJetskiTokens(t *testing.T) {
	home := t.TempDir()
	src := filepath.Join(home, ".gemini", "antigravity-cli", "antigravity-oauth-token-unified")
	if err := os.MkdirAll(filepath.Dir(src), 0o700); err != nil {
		t.Fatal(err)
	}
	payload := `{"token":{"access_token":"ya29.test"},"unified":true,"id_token_email":"user@example.com"}`
	if err := os.WriteFile(src, []byte(payload), 0o600); err != nil {
		t.Fatal(err)
	}

	sup := NewSupervisor(home, "", 0, "")
	sup.syncVoiceAuth()

	expected := []string{
		filepath.Join(home, ".gemini", "quickcode", "antigravity-oauth-token-unified"),
		filepath.Join(home, ".gemini", "jetski-standalone-oauth-token-unified"),
		filepath.Join(home, ".gemini", "jetski-standalone-oauth-token"),
	}
	for _, dst := range expected {
		got, err := os.ReadFile(dst)
		if err != nil {
			t.Fatalf("expected mirrored token at %s: %v", dst, err)
		}
		if string(got) != payload {
			t.Fatalf("token mismatch at %s: got %q", dst, string(got))
		}
	}
}

func TestFetchCSRFFromDiscoveryFile(t *testing.T) {
	home := t.TempDir()
	disc := filepath.Join(home, ".gemini", "quickcode", "daemon", "hub_1235.json")
	if err := os.MkdirAll(filepath.Dir(disc), 0o700); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(disc, []byte(`{"httpPort":1235,"csrfToken":"csrf-abc-123"}`), 0o600); err != nil {
		t.Fatal(err)
	}
	sup := NewSupervisor(home, "", 0, "")
	if got := sup.fetchCSRF("http://127.0.0.1:1"); got != "csrf-abc-123" {
		t.Fatalf("expected csrf-abc-123, got %q", got)
	}
}

func TestRetryProbeResilientAndNeverKillsHealthyHub(t *testing.T) {
	attempts := 0
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/voice/health" {
			attempts++
			if attempts < 2 {
				w.WriteHeader(http.StatusServiceUnavailable)
				_, _ = w.Write([]byte(`{"ready":false,"state":"warming"}`))
				return
			}
			w.WriteHeader(http.StatusOK)
			_, _ = w.Write([]byte(`{"addr":"rap","ready":true,"state":"ready"}`))
			return
		}
		w.WriteHeader(http.StatusOK)
	}))
	defer srv.Close()

	_, portStr, _ := net.SplitHostPort(strings.TrimPrefix(srv.URL, "http://"))
	port, _ := strconv.Atoi(portStr)

	home := t.TempDir()
	binDir := filepath.Join(home, ".local", "bin")
	_ = os.MkdirAll(binDir, 0o755)
	fakeAgy := filepath.Join(binDir, "agy")
	_ = os.WriteFile(fakeAgy, []byte("#!/bin/sh\nsleep 30\n"), 0o755)

	sup := NewSupervisor(home, "", 0, "")
	sup.hubPort = port
	cmd := exec.Command("sleep", "5")
	if err := cmd.Start(); err != nil {
		t.Fatal(err)
	}
	defer func() { _ = cmd.Process.Kill(); _ = cmd.Wait() }()
	sup.cmd = cmd

	if err := sup.Start(context.Background()); err != nil {
		t.Fatalf("expected Start to succeed against healthy warming hub: %v", err)
	}
	if sup.cmd != cmd {
		t.Fatalf("expected healthy hub process to remain alive without SIGKILL")
	}
}

func TestStartAsyncReturnsUnderWaitCap(t *testing.T) {
	home := t.TempDir()
	binDir := filepath.Join(home, ".local", "bin")
	_ = os.MkdirAll(binDir, 0o755)
	fakeAgy := filepath.Join(binDir, "agy")
	_ = os.WriteFile(fakeAgy, []byte("#!/bin/sh\nsleep 10\n"), 0o755)

	ln, _ := net.Listen("tcp", "127.0.0.1:0")
	port := ln.Addr().(*net.TCPAddr).Port
	_ = ln.Close()

	sup := NewSupervisor(home, "", 0, "")
	sup.hubPort = port
	t0 := time.Now()
	if err := sup.StartAsync(context.Background(), 200*time.Millisecond); err != nil {
		t.Fatalf("StartAsync failed: %v", err)
	}
	if elapsed := time.Since(t0); elapsed > 1500*time.Millisecond {
		t.Fatalf("StartAsync blocked too long: %v", elapsed)
	}
	_ = fmt.Sprintf("elapsed=%v", time.Since(t0))
	sup.Stop()
}

func TestStartAsyncSingleFlightConcurrentCalls(t *testing.T) {
	home := t.TempDir()
	ln, _ := net.Listen("tcp", "127.0.0.1:0")
	port := ln.Addr().(*net.TCPAddr).Port
	_ = ln.Close()

	sup := NewSupervisor(home, "", 0, "")
	sup.hubPort = port

	var starts atomic.Int32
	gate := make(chan struct{})
	sup.startHook = func(ctx context.Context) error {
		starts.Add(1)
		<-gate
		sup.mu.Lock()
		sup.voiceOK = true
		sup.voiceMsg = "ready"
		sup.mu.Unlock()
		return nil
	}

	var wg sync.WaitGroup
	errs := make(chan error, 6)
	for i := 0; i < 6; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			errs <- sup.StartAsync(context.Background(), 2*time.Second)
		}()
	}

	// Allow goroutines to enter StartAsync while startHook is still in-flight.
	time.Sleep(60 * time.Millisecond)
	if got := starts.Load(); got != 1 {
		close(gate)
		t.Fatalf("expected exactly 1 in-flight startHook call, got %d", got)
	}
	close(gate)
	wg.Wait()
	close(errs)

	for err := range errs {
		if err != nil {
			t.Fatalf("unexpected StartAsync error: %v", err)
		}
	}
	if got := starts.Load(); got != 1 {
		t.Fatalf("expected total startHook invocations == 1, got %d", got)
	}
}

func TestStartAsyncFastPathProbesLiveHealthAndRecoversStaleCache(t *testing.T) {
	var healthy atomic.Bool
	var seenCSRF atomic.Value
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/voice/health" {
			seenCSRF.Store(r.Header.Get("x-codeium-csrf-token"))
			if healthy.Load() {
				w.WriteHeader(http.StatusOK)
				_, _ = w.Write([]byte(`{"addr":"rap","ready":true,"state":"ready"}`))
				return
			}
			w.WriteHeader(http.StatusServiceUnavailable)
			_, _ = w.Write([]byte(`{"ready":false,"state":"stalled"}`))
			return
		}
		w.WriteHeader(http.StatusNotFound)
	}))
	defer srv.Close()

	_, portStr, _ := net.SplitHostPort(strings.TrimPrefix(srv.URL, "http://"))
	port, _ := strconv.Atoi(portStr)

	home := t.TempDir()
	disc := filepath.Join(home, ".gemini", "quickcode", "daemon", fmt.Sprintf("hub_%d.json", port))
	_ = os.MkdirAll(filepath.Dir(disc), 0o700)
	_ = os.WriteFile(disc, []byte(fmt.Sprintf(`{"httpPort":%d,"csrfToken":"csrf-live-1"}`, port)), 0o600)

	sup := NewSupervisor(home, "", 0, "")
	sup.hubPort = port
	// Simulate stale cached voiceOK=true while live /voice/health is unhealthy.
	sup.mu.Lock()
	sup.voiceOK = true
	sup.voiceMsg = "ready"
	sup.mu.Unlock()

	var recoveries atomic.Int32
	sup.startHook = func(ctx context.Context) error {
		recoveries.Add(1)
		healthy.Store(true)
		sup.mu.Lock()
		sup.voiceOK = true
		sup.voiceMsg = "ready"
		sup.mu.Unlock()
		return nil
	}

	if err := sup.StartAsync(context.Background(), 2*time.Second); err != nil {
		t.Fatalf("recovery StartAsync failed: %v", err)
	}
	if got := recoveries.Load(); got != 1 {
		t.Fatalf("expected stale voiceOK=true with 503 health to trigger 1 recovery, got %d", got)
	}
	if got, _ := seenCSRF.Load().(string); got != "csrf-live-1" {
		t.Fatalf("expected fallback fetchCSRF token csrf-live-1, got %q", got)
	}

	// Subsequent call sees healthy /voice/health 200 and takes fast path without Start.
	if err := sup.StartAsync(context.Background(), 2*time.Second); err != nil {
		t.Fatalf("healthy fast-path StartAsync failed: %v", err)
	}
	if got := recoveries.Load(); got != 1 {
		t.Fatalf("expected healthy fast-path not to invoke startHook again, got %d", got)
	}
}
