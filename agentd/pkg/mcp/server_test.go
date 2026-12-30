package mcp

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"quickcode-agentd/pkg/agents"
	"quickcode-agentd/pkg/bootstrap"
	"quickcode-agentd/pkg/channels"
)

type stubRunner struct{ tag string }

func (s *stubRunner) Run(_ context.Context, workspace, prompt string) (string, error) {
	return s.tag + ":" + workspace + ":" + prompt, nil
}

func TestUniversalMcpRouter(t *testing.T) {
	reg := agents.NewRegistry()
	for _, k := range []agents.Kind{agents.KindAntigravity, agents.KindOpenCode, agents.KindClaude, agents.KindCodex, agents.KindDSH} {
		_ = reg.Register(k, &stubRunner{tag: string(k)})
	}

	webhook := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusOK)
	}))
	defer webhook.Close()

	ch := channels.NewBridge()
	ch.Configure(channels.Config{WebhookURL: webhook.URL})

	manifest, err := bootstrap.ParseManifest([]byte(`{"schema":1,"arch":"arm64-v8a","components":[{"id":"agy","display_name":"Antigravity","version":"1.0","arch":"arm64-v8a","size_bytes":100,"required":true,"marker_file":"bin/agy"}]}`))
	if err != nil {
		t.Fatalf("manifest error: %v", err)
	}

	srv := NewServer(reg, ch, manifest, t.TempDir(), nil)

	// Delegate to Codex and OpenCode
	for _, target := range []string{"opencode", "codex"} {
		params, _ := json.Marshal(map[string]interface{}{
			"name":      "agent_delegate",
			"arguments": map[string]string{"agent": target, "workspace": "/workspace/app", "prompt": "verify"},
		})
		resp := srv.Handle(context.Background(), rpcRequest{JSONRPC: "2.0", ID: json.RawMessage(`1`), Method: "tools/call", Params: params})
		if resp.Error != nil {
			t.Fatalf("delegate %s error: %+v", target, resp.Error)
		}
	}

	// Send channel notification
	chParams, _ := json.Marshal(map[string]interface{}{
		"name":      "channel_send",
		"arguments": map[string]string{"channel": "webhook", "text": "Build completed"},
	})
	chResp := srv.Handle(context.Background(), rpcRequest{JSONRPC: "2.0", ID: json.RawMessage(`2`), Method: "tools/call", Params: chParams})
	if chResp.Error != nil {
		t.Fatalf("channel_send error: %+v", chResp.Error)
	}

	deadline := time.Now().Add(2 * time.Second)
	for time.Now().Before(deadline) {
		tasks := reg.List()
		if len(tasks) == 2 && tasks[0].Status == agents.StatusCompleted && tasks[1].Status == agents.StatusCompleted {
			return
		}
		time.Sleep(10 * time.Millisecond)
	}
	t.Fatalf("delegated tasks did not complete")
}
