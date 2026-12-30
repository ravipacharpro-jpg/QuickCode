package mcp

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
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

func TestUniversalMcpRouterPhase2Bridge(t *testing.T) {
	reg := agents.NewRegistry()
	for _, k := range agents.AllKinds {
		_ = reg.Register(k, &stubRunner{tag: string(k)})
	}

	manifest, err := bootstrap.ParseManifest([]byte(`{"schema":1,"arch":"arm64-v8a","components":[{"id":"ubuntu-rootfs","display_name":"Ubuntu","version":"24.04.5","arch":"arm64-v8a","size_bytes":100,"required":true,"marker_file":"etc/os-release"}]}`))
	if err != nil {
		t.Fatalf("manifest error: %v", err)
	}

	bridge := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Authorization") != "Bearer bridge-tok" {
			http.Error(w, "unauthorized", http.StatusUnauthorized)
			return
		}
		switch r.URL.Path {
		case "/bridge/phone":
			_, _ = w.Write([]byte(`{"ok":true,"layer":"internal","opened":"com.android.settings"}`))
		case "/bridge/browser":
			_, _ = w.Write([]byte(`{"ok":true,"result":"Example Domain"}`))
		default:
			http.NotFound(w, r)
		}
	}))
	defer bridge.Close()

	ch := channels.NewBridge()
	ch.Configure(channels.Config{WebhookURL: bridge.URL + "/hook"})
	srv := NewServer(reg, ch, manifest, t.TempDir(), bridge.URL, "bridge-tok")

	listResp := srv.Handle(context.Background(), rpcRequest{JSONRPC: "2.0", ID: json.RawMessage(`1`), Method: "tools/list"})
	if listResp.Error != nil {
		t.Fatalf("tools/list error: %+v", listResp.Error)
	}

	// Phone bridge tool works
	phoneParams, _ := json.Marshal(map[string]interface{}{
		"name":      "phone_dispatch",
		"arguments": map[string]string{"layer": "internal", "action": "open_app", "query": "Settings"},
	})
	phoneResp := srv.Handle(context.Background(), rpcRequest{JSONRPC: "2.0", ID: json.RawMessage(`2`), Method: "tools/call", Params: phoneParams})
	if phoneResp.Error != nil {
		t.Fatalf("phone_dispatch error: %+v", phoneResp.Error)
	}
	rawPhone, _ := json.Marshal(phoneResp.Result)
	if !strings.Contains(string(rawPhone), "com.android.settings") {
		t.Fatalf("unexpected phone bridge output: %s", rawPhone)
	}

	// Browser CDP bridge tool works
	browserParams, _ := json.Marshal(map[string]interface{}{
		"name":      "browser_action",
		"arguments": map[string]string{"action": "eval", "expression": "document.title"},
	})
	browserResp := srv.Handle(context.Background(), rpcRequest{JSONRPC: "2.0", ID: json.RawMessage(`3`), Method: "tools/call", Params: browserParams})
	if browserResp.Error != nil {
		t.Fatalf("browser_action error: %+v", browserResp.Error)
	}

	// Agent delegation works
	delParams, _ := json.Marshal(map[string]interface{}{
		"name":      "agent_delegate",
		"arguments": map[string]string{"agent": "codex", "workspace": t.TempDir(), "prompt": "verify"},
	})
	delResp := srv.Handle(context.Background(), rpcRequest{JSONRPC: "2.0", ID: json.RawMessage(`4`), Method: "tools/call", Params: delParams})
	if delResp.Error != nil {
		t.Fatalf("delegate error: %+v", delResp.Error)
	}

	deadline := time.Now().Add(2 * time.Second)
	for time.Now().Before(deadline) {
		tasks := reg.List()
		if len(tasks) == 1 && tasks[0].Status == agents.StatusCompleted {
			return
		}
		time.Sleep(10 * time.Millisecond)
	}
	t.Fatalf("delegated task did not complete")
}
