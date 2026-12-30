package mcp

import (
	"context"
	"encoding/json"
	"testing"
	"time"

	"quickcode-agentd/pkg/agents"
	"quickcode-agentd/pkg/bootstrap"
)

type stubRunner struct{ tag string }

func (s *stubRunner) Run(_ context.Context, workspace, prompt string) (string, error) {
	return s.tag + ":" + workspace + ":" + prompt, nil
}

func TestUniversalMcpRouterPhase1(t *testing.T) {
	reg := agents.NewRegistry()
	for _, k := range agents.AllKinds {
		_ = reg.Register(k, &stubRunner{tag: string(k)})
	}

	manifest, err := bootstrap.ParseManifest([]byte(`{"schema":1,"arch":"arm64-v8a","components":[{"id":"ubuntu-rootfs","display_name":"Ubuntu","version":"24.04.5","arch":"arm64-v8a","size_bytes":100,"required":true,"marker_file":"etc/os-release"}]}`))
	if err != nil {
		t.Fatalf("manifest error: %v", err)
	}

	srv := NewServer(reg, manifest, t.TempDir())

	// tools/list must expose Phase 1 real tools only
	listResp := srv.Handle(context.Background(), rpcRequest{JSONRPC: "2.0", ID: json.RawMessage(`1`), Method: "tools/list"})
	if listResp.Error != nil {
		t.Fatalf("tools/list error: %+v", listResp.Error)
	}

	// Delegate to Codex and OpenCode
	for _, target := range []string{"opencode", "codex"} {
		params, _ := json.Marshal(map[string]interface{}{
			"name":      "agent_delegate",
			"arguments": map[string]string{"agent": target, "workspace": t.TempDir(), "prompt": "verify"},
		})
		resp := srv.Handle(context.Background(), rpcRequest{JSONRPC: "2.0", ID: json.RawMessage(`2`), Method: "tools/call", Params: params})
		if resp.Error != nil {
			t.Fatalf("delegate %s error: %+v", target, resp.Error)
		}
	}

	// terminal_exec executes real shell command
	execParams, _ := json.Marshal(map[string]interface{}{
		"name":      "terminal_exec",
		"arguments": map[string]string{"command": "echo quickcode-ok", "workspace": t.TempDir()},
	})
	execResp := srv.Handle(context.Background(), rpcRequest{JSONRPC: "2.0", ID: json.RawMessage(`3`), Method: "tools/call", Params: execParams})
	if execResp.Error != nil {
		t.Fatalf("terminal_exec error: %+v", execResp.Error)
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
