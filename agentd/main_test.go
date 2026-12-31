package main

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"quickcode-agentd/pkg/agents"
	"quickcode-agentd/pkg/agyhub"
	"quickcode-agentd/pkg/channels"
	"quickcode-agentd/pkg/installers"
)

func TestDaemonRoutesAndAuth(t *testing.T) {
	tmp := t.TempDir()
	reg := agents.NewDefaultRegistry(tmp, "agy", "opencode", "claude", "codex", "dsh")
	ch := channels.NewBridgeWithHome(tmp)
	inst := installers.NewManager(tmp, nil)
	hub := agyhub.NewSupervisor(tmp, tmp, 9999, "tok-123")
	h := newHandler("tok-123", reg, ch, inst, hub, nil, tmp, "", "")

	// Unauthenticated /health succeeds
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/health", nil))
	if rec.Code != http.StatusOK {
		t.Fatalf("expected 200 on /health, got %d", rec.Code)
	}

	// Missing auth rejected on /api/agents and /mcp
	for _, path := range []string{"/api/agents", "/mcp", "/api/agy/hub/status"} {
		rec = httptest.NewRecorder()
		h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, path, nil))
		if rec.Code != http.StatusUnauthorized {
			t.Fatalf("expected 401 on %s without bearer token, got %d", path, rec.Code)
		}
	}

	// Valid auth lists all 5 agents + catalog
	req := httptest.NewRequest(http.MethodGet, "/api/agents", nil)
	req.Header.Set("Authorization", "Bearer tok-123")
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	var body struct {
		Agents  []agents.Kind      `json:"agents"`
		Catalog []agents.AgentInfo `json:"catalog"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &body); err != nil {
		t.Fatalf("decode failed: %v", err)
	}
	if len(body.Agents) != 5 || len(body.Catalog) != 5 {
		t.Fatalf("expected 5 agents and 5 catalog entries, got %d / %d", len(body.Agents), len(body.Catalog))
	}

	// MCP SSE POST negotiation returns text/event-stream frame
	mcpReq := httptest.NewRequest(http.MethodPost, "/mcp", bytes.NewBufferString(`{"jsonrpc":"2.0","id":1,"method":"tools/list"}`))
	mcpReq.Header.Set("Authorization", "Bearer tok-123")
	mcpReq.Header.Set("Accept", "application/json, text/event-stream")
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, mcpReq)
	if rec.Code != http.StatusOK {
		t.Fatalf("expected 200 on /mcp POST, got %d", rec.Code)
	}
	if !strings.Contains(rec.Header().Get("Content-Type"), "text/event-stream") || !strings.Contains(rec.Body.String(), "agent_delegate") {
		t.Fatalf("unexpected SSE /mcp response: ct=%q body=%s", rec.Header().Get("Content-Type"), rec.Body.String())
	}

	// OpenCode no-API-key configuration + WriteMCPConfigs
	if err := hub.WriteMCPConfigs(); err != nil {
		t.Fatalf("WriteMCPConfigs: %v", err)
	}
	ocReq := httptest.NewRequest(http.MethodPost, "/api/opencode/config", bytes.NewBufferString(`{"model":"opencode/deepseek-v4.1-flash-free","mode":"plan","custom_provider":"openrouter","custom_api_key":"sk-or-v1-1234567890"}`))
	ocReq.Header.Set("Authorization", "Bearer tok-123")
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, ocReq)
	if rec.Code != http.StatusOK {
		t.Fatalf("expected 200 on /api/opencode/config, got %d: %s", rec.Code, rec.Body.String())
	}
	var ocRes struct {
		ActiveModel    string   `json:"active_model"`
		Mode           string   `json:"mode"`
		McpConfigured  bool     `json:"mcp_configured"`
		HasCustomKey   bool     `json:"has_custom_key"`
		APIKeyHint     string   `json:"api_key_hint"`
		Models         []string `json:"models"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &ocRes); err != nil {
		t.Fatalf("decode opencode config: %v", err)
	}
	if ocRes.ActiveModel != "opencode/deepseek-v4.1-flash-free" || ocRes.Mode != "plan" || !ocRes.HasCustomKey || strings.Contains(rec.Body.String(), "1234567890") || !ocRes.McpConfigured || len(ocRes.Models) < 5 {
		t.Fatalf("unexpected opencode config: %+v body=%s", ocRes, rec.Body.String())
	}

	// Antigravity config route
	agyReq := httptest.NewRequest(http.MethodPost, "/api/agy/config", bytes.NewBufferString(`{"model":"gemini-2.5-pro","mode":"plan","voice_name":"Kore"}`))
	agyReq.Header.Set("Authorization", "Bearer tok-123")
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, agyReq)
	if rec.Code != http.StatusOK {
		t.Fatalf("expected 200 on /api/agy/config, got %d: %s", rec.Code, rec.Body.String())
	}
	if !strings.Contains(rec.Body.String(), `"gemini-2.5-pro"`) || !strings.Contains(rec.Body.String(), `"Kore"`) {
		t.Fatalf("unexpected agy config response: %s", rec.Body.String())
	}

	// Shell exec route returns 200 JSON instead of 404
	shReq := httptest.NewRequest(http.MethodPost, "/api/shell/exec", bytes.NewBufferString(`{"command":"echo quickcode-ok"}`))
	shReq.Header.Set("Authorization", "Bearer tok-123")
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, shReq)
	if rec.Code != http.StatusOK || !strings.Contains(rec.Body.String(), "quickcode-ok") {
		t.Fatalf("unexpected /api/shell/exec response (%d): %s", rec.Code, rec.Body.String())
	}
}
