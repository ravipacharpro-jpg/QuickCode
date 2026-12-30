package main

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"

	"quickcode-agentd/pkg/agents"
	"quickcode-agentd/pkg/channels"
)

func TestDaemonRoutesAndAuth(t *testing.T) {
	reg := agents.NewDefaultRegistry("agy", "opencode", "claude", "codex", "dsh")
	h := newHandler("tok-123", reg, channels.NewBridge(), nil, t.TempDir(), nil)

	// Unauthenticated /health succeeds
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/health", nil))
	if rec.Code != http.StatusOK {
		t.Fatalf("expected 200 on /health, got %d", rec.Code)
	}

	// Missing auth rejected
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/api/agents", nil))
	if rec.Code != http.StatusUnauthorized {
		t.Fatalf("expected 401 without bearer token, got %d", rec.Code)
	}

	// Valid auth lists all 5 agents
	req := httptest.NewRequest(http.MethodGet, "/api/agents", nil)
	req.Header.Set("Authorization", "Bearer tok-123")
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	var body struct {
		Agents []agents.Kind `json:"agents"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &body); err != nil {
		t.Fatalf("decode failed: %v", err)
	}
	if len(body.Agents) != 5 {
		t.Fatalf("expected 5 agents, got %v", body.Agents)
	}

	// Channel config works
	cfgReq := httptest.NewRequest(http.MethodPost, "/api/channels/config", bytes.NewBufferString(`{"webhook_url":"https://example.invalid/hook"}`))
	cfgReq.Header.Set("Authorization", "Bearer tok-123")
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, cfgReq)
	if rec.Code != http.StatusOK {
		t.Fatalf("expected 200 configuring channel, got %d", rec.Code)
	}
}
