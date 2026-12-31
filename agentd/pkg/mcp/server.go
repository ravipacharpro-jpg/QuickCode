package mcp

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"strings"
	"sync"
	"time"

	"quickcode-agentd/pkg/agents"
	"quickcode-agentd/pkg/bootstrap"
	"quickcode-agentd/pkg/channels"
)

type Server struct {
	registry    *agents.Registry
	channels    *channels.Bridge
	manifest    *bootstrap.Manifest
	rootDir     string
	bridgeURL   string
	bridgeToken string
	bridgeHTTP  *http.Client

	mu        sync.Mutex
	sessionID string
	sseSubs   map[chan string]struct{}
}

func NewServer(reg *agents.Registry, ch *channels.Bridge, manifest *bootstrap.Manifest, rootDir, bridgeURL, bridgeToken string) *Server {
	return &Server{
		registry:    reg,
		channels:    ch,
		manifest:    manifest,
		rootDir:     rootDir,
		bridgeURL:   strings.TrimRight(strings.TrimSpace(bridgeURL), "/"),
		bridgeToken: strings.TrimSpace(bridgeToken),
		bridgeHTTP:  &http.Client{Timeout: 30 * time.Second},
		sessionID:   fmt.Sprintf("qc-mcp-%d", time.Now().UnixNano()),
		sseSubs:     make(map[chan string]struct{}),
	}
}

type rpcRequest struct {
	JSONRPC string          `json:"jsonrpc"`
	ID      json.RawMessage `json:"id,omitempty"`
	Method  string          `json:"method"`
	Params  json.RawMessage `json:"params,omitempty"`
}

type rpcResponse struct {
	JSONRPC string      `json:"jsonrpc"`
	ID      interface{} `json:"id,omitempty"`
	Result  interface{} `json:"result,omitempty"`
	Error   *rpcError   `json:"error,omitempty"`
}

type rpcError struct {
	Code    int    `json:"code"`
	Message string `json:"message"`
}

type toolDef struct {
	Name        string                 `json:"name"`
	Description string                 `json:"description"`
	InputSchema map[string]interface{} `json:"inputSchema"`
}

func (s *Server) BroadcastEvent(eventType string, payload interface{}) {
	data, err := json.Marshal(map[string]interface{}{
		"jsonrpc": "2.0",
		"method":  eventType,
		"params":  payload,
	})
	if err != nil {
		return
	}
	frame := "event: message\ndata: " + string(data) + "\n\n"
	s.mu.Lock()
	for ch := range s.sseSubs {
		select {
		case ch <- frame:
		default:
		}
	}
	s.mu.Unlock()
}

func (s *Server) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Mcp-Session-Id", s.sessionID)
	if r.Method == http.MethodGet {
		s.serveSSEStream(w, r)
		return
	}
	if r.Method == http.MethodDelete {
		w.WriteHeader(http.StatusNoContent)
		return
	}
	if r.Method != http.MethodPost {
		http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
		return
	}

	var req rpcRequest
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		writeRPC(w, r, rpcResponse{JSONRPC: "2.0", Error: &rpcError{Code: -32700, Message: "invalid JSON"}})
		return
	}
	if strings.HasPrefix(req.Method, "notifications/") {
		w.WriteHeader(http.StatusAccepted)
		return
	}
	resp := s.Handle(r.Context(), req)
	writeRPC(w, r, resp)
}

func (s *Server) serveSSEStream(w http.ResponseWriter, r *http.Request) {
	flusher, ok := w.(http.Flusher)
	if !ok {
		http.Error(w, "streaming unsupported", http.StatusInternalServerError)
		return
	}
	w.Header().Set("Content-Type", "text/event-stream")
	w.Header().Set("Cache-Control", "no-cache")
	w.Header().Set("Connection", "keep-alive")
	w.WriteHeader(http.StatusOK)

	ch := make(chan string, 32)
	s.mu.Lock()
	s.sseSubs[ch] = struct{}{}
	s.mu.Unlock()
	defer func() {
		s.mu.Lock()
		delete(s.sseSubs, ch)
		s.mu.Unlock()
	}()

	_, _ = fmt.Fprintf(w, "event: endpoint\ndata: /mcp\n\n")
	flusher.Flush()

	ticker := time.NewTicker(15 * time.Second)
	defer ticker.Stop()
	for {
		select {
		case <-r.Context().Done():
			return
		case msg := <-ch:
			_, _ = fmt.Fprint(w, msg)
			flusher.Flush()
		case <-ticker.C:
			_, _ = fmt.Fprint(w, ": ping\n\n")
			flusher.Flush()
		}
	}
}

func (s *Server) Handle(ctx context.Context, req rpcRequest) rpcResponse {
	var id interface{}
	if len(req.ID) > 0 && string(req.ID) != "null" {
		id = req.ID
	}
	switch req.Method {
	case "initialize":
		return rpcResponse{
			JSONRPC: "2.0",
			ID:      id,
			Result: map[string]interface{}{
				"protocolVersion": "2025-11-25",
				"serverInfo":      map[string]string{"name": "quickcode-mcp", "version": "1.1.0"},
				"capabilities":    map[string]interface{}{"tools": map[string]bool{"listChanged": true}},
			},
		}
	case "ping":
		return rpcResponse{JSONRPC: "2.0", ID: id, Result: map[string]interface{}{}}
	case "tools/list":
		return rpcResponse{
			JSONRPC: "2.0",
			ID:      id,
			Result:  map[string]interface{}{"tools": s.tools()},
		}
	case "tools/call":
		return s.callTool(ctx, id, req)
	default:
		return rpcResponse{
			JSONRPC: "2.0",
			ID:      id,
			Error:   &rpcError{Code: -32601, Message: fmt.Sprintf("method %q not found", req.Method)},
		}
	}
}

func (s *Server) tools() []toolDef {
	defs := []toolDef{
		{
			Name:        "agent_list",
			Description: "List all QuickCode coding agents (antigravity, opencode, claude, codex, dsh), their install status, and delegated tasks.",
			InputSchema: map[string]interface{}{"type": "object", "properties": map[string]interface{}{}},
		},
		{
			Name:        "agent_delegate",
			Description: "Delegate a coding task to antigravity, opencode, claude, codex, or dsh.",
			InputSchema: map[string]interface{}{
				"type": "object",
				"properties": map[string]interface{}{
					"agent":     map[string]interface{}{"type": "string", "enum": []string{"antigravity", "opencode", "claude", "codex", "dsh"}},
					"prompt":    map[string]interface{}{"type": "string"},
					"workspace": map[string]interface{}{"type": "string"},
				},
				"required": []string{"agent", "prompt"},
			},
		},
		{
			Name:        "agent_status",
			Description: "Inspect status and output of a delegated agent task.",
			InputSchema: map[string]interface{}{
				"type":       "object",
				"properties": map[string]interface{}{"task_id": map[string]interface{}{"type": "string"}},
				"required":   []string{"task_id"},
			},
		},
		{
			Name:        "agent_stop",
			Description: "Stop a running delegated task.",
			InputSchema: map[string]interface{}{
				"type":       "object",
				"properties": map[string]interface{}{"task_id": map[string]interface{}{"type": "string"}},
				"required":   []string{"task_id"},
			},
		},
		{
			Name:        "terminal_exec",
			Description: "Execute a command inside QuickCode Ubuntu PRoot runtime.",
			InputSchema: map[string]interface{}{
				"type": "object",
				"properties": map[string]interface{}{
					"command":   map[string]interface{}{"type": "string"},
					"workspace": map[string]interface{}{"type": "string"},
				},
				"required": []string{"command"},
			},
		},
		{
			Name:        "runtime_status",
			Description: "Inspect PRoot runtime components and binary readiness.",
			InputSchema: map[string]interface{}{"type": "object", "properties": map[string]interface{}{}},
		},
		{
			Name:        "channel_send",
			Description: "Send an alert or summary message through Telegram Bot API or Webhook.",
			InputSchema: map[string]interface{}{
				"type": "object",
				"properties": map[string]interface{}{
					"channel": map[string]interface{}{"type": "string", "enum": []string{"telegram", "webhook"}},
					"text":    map[string]interface{}{"type": "string"},
				},
				"required": []string{"channel", "text"},
			},
		},
	}
	if s.bridgeURL != "" {
		defs = append(defs,
			toolDef{
				Name:        "phone_dispatch",
				Description: "Execute a 3-layer phone automation action on Android. internal actions: telemetry, list_apps, open_app, open_url, web_search, open_settings; accessibility actions: read_tree, click, long_tap, tap_xy, type, type_submit, enter, back, home, recents, notifications, quick_settings, scroll_up, scroll_down, scroll_left, scroll_right; virtual_screen: start, stop, navigate, tap, eval, snapshot.",
				InputSchema: map[string]interface{}{
					"type": "object",
					"properties": map[string]interface{}{
						"layer":  map[string]interface{}{"type": "string", "enum": []string{"internal", "accessibility", "virtual_screen"}},
						"action": map[string]interface{}{"type": "string"},
						"query":  map[string]interface{}{"type": "string"},
						"index":  map[string]interface{}{"type": "integer"},
						"text":   map[string]interface{}{"type": "string"},
					},
					"required": []string{"layer", "action"},
				},
			},
			toolDef{
				Name:        "browser_action",
				Description: "Drive QuickCode built-in Chromium WebView via Android DevTools CDP (navigate, eval, dom, screenshot, click).",
				InputSchema: map[string]interface{}{
					"type": "object",
					"properties": map[string]interface{}{
						"action":     map[string]interface{}{"type": "string", "enum": []string{"targets", "navigate", "eval", "dom", "screenshot"}},
						"url":        map[string]interface{}{"type": "string"},
						"expression": map[string]interface{}{"type": "string"},
					},
					"required": []string{"action"},
				},
			},
		)
	}
	return defs
}

func (s *Server) callTool(ctx context.Context, id interface{}, req rpcRequest) rpcResponse {
	var params struct {
		Name      string          `json:"name"`
		Arguments json.RawMessage `json:"arguments"`
	}
	if err := json.Unmarshal(req.Params, &params); err != nil {
		return rpcResponse{JSONRPC: "2.0", ID: id, Error: &rpcError{Code: -32602, Message: "invalid params"}}
	}

	switch params.Name {
	case "agent_list":
		return okToolResult(id, map[string]interface{}{
			"catalog": s.registry.Catalog(false),
			"tasks":   s.registry.List(),
		})
	case "agent_delegate":
		var args struct {
			Agent     string `json:"agent"`
			Prompt    string `json:"prompt"`
			Workspace string `json:"workspace"`
		}
		if err := json.Unmarshal(params.Arguments, &args); err != nil {
			return rpcResponse{JSONRPC: "2.0", ID: id, Error: &rpcError{Code: -32602, Message: err.Error()}}
		}
		kind, ok := agents.ValidKind(args.Agent)
		if !ok {
			return rpcResponse{JSONRPC: "2.0", ID: id, Error: &rpcError{Code: -32602, Message: "unsupported agent"}}
		}
		t, err := s.registry.Delegate(kind, args.Workspace, args.Prompt)
		if err != nil {
			return rpcResponse{JSONRPC: "2.0", ID: id, Error: &rpcError{Code: -32000, Message: err.Error()}}
		}
		s.BroadcastEvent("notifications/task_started", t)
		return okToolResult(id, t)
	case "agent_status":
		var args struct {
			TaskID string `json:"task_id"`
		}
		if err := json.Unmarshal(params.Arguments, &args); err != nil {
			return rpcResponse{JSONRPC: "2.0", ID: id, Error: &rpcError{Code: -32602, Message: err.Error()}}
		}
		t, ok := s.registry.Get(args.TaskID)
		if !ok {
			return rpcResponse{JSONRPC: "2.0", ID: id, Error: &rpcError{Code: -32004, Message: "task not found"}}
		}
		return okToolResult(id, t)
	case "agent_stop":
		var args struct {
			TaskID string `json:"task_id"`
		}
		if err := json.Unmarshal(params.Arguments, &args); err != nil {
			return rpcResponse{JSONRPC: "2.0", ID: id, Error: &rpcError{Code: -32602, Message: err.Error()}}
		}
		return okToolResult(id, map[string]bool{"stopped": s.registry.Stop(args.TaskID)})
	case "terminal_exec":
		var args struct {
			Command   string `json:"command"`
			Workspace string `json:"workspace"`
		}
		if err := json.Unmarshal(params.Arguments, &args); err != nil {
			return rpcResponse{JSONRPC: "2.0", ID: id, Error: &rpcError{Code: -32602, Message: err.Error()}}
		}
		runCtx, cancel := context.WithTimeout(ctx, 2*time.Minute)
		defer cancel()
		out, code, err := s.registry.ExecShell(runCtx, args.Workspace, args.Command)
		errText := ""
		if err != nil {
			errText = err.Error()
		}
		return okToolResult(id, map[string]interface{}{
			"exit_code": code,
			"output":    out,
			"error":     errText,
		})
	case "runtime_status":
		var plan []bootstrap.PlanItem
		var pending int64
		if s.manifest != nil {
			plan, pending = bootstrap.BuildPlan(s.manifest, s.rootDir)
		}
		return okToolResult(id, map[string]interface{}{
			"root_dir":               s.rootDir,
			"agents":                 s.registry.Catalog(true),
			"plan":                   plan,
			"pending_download_bytes": pending,
			"bridge_connected":       s.bridgeURL != "",
		})
	case "channel_send":
		if s.channels == nil {
			return rpcResponse{JSONRPC: "2.0", ID: id, Error: &rpcError{Code: -32000, Message: "channel bridge disabled"}}
		}
		var args struct {
			Channel string `json:"channel"`
			Text    string `json:"text"`
		}
		if err := json.Unmarshal(params.Arguments, &args); err != nil {
			return rpcResponse{JSONRPC: "2.0", ID: id, Error: &rpcError{Code: -32602, Message: err.Error()}}
		}
		rec, err := s.channels.Send(ctx, args.Channel, args.Text)
		if err != nil {
			return rpcResponse{JSONRPC: "2.0", ID: id, Error: &rpcError{Code: -32000, Message: err.Error()}}
		}
		return okToolResult(id, rec)
	case "phone_dispatch":
		raw, err := s.callAndroidBridge(ctx, "/bridge/phone", params.Arguments)
		if err != nil {
			return rpcResponse{JSONRPC: "2.0", ID: id, Error: &rpcError{Code: -32000, Message: err.Error()}}
		}
		return okToolResultRaw(id, raw)
	case "browser_action":
		raw, err := s.callAndroidBridge(ctx, "/bridge/browser", params.Arguments)
		if err != nil {
			return rpcResponse{JSONRPC: "2.0", ID: id, Error: &rpcError{Code: -32000, Message: err.Error()}}
		}
		return okToolResultRaw(id, raw)
	default:
		return rpcResponse{JSONRPC: "2.0", ID: id, Error: &rpcError{Code: -32601, Message: fmt.Sprintf("unknown tool %q", params.Name)}}
	}
}

func (s *Server) callAndroidBridge(ctx context.Context, path string, args json.RawMessage) (string, error) {
	if s.bridgeURL == "" {
		return "", errors.New("Android host bridge is not configured")
	}
	payload := args
	if len(payload) == 0 {
		payload = json.RawMessage("{}")
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, s.bridgeURL+path, bytes.NewReader(payload))
	if err != nil {
		return "", err
	}
	req.Header.Set("Content-Type", "application/json")
	if s.bridgeToken != "" {
		req.Header.Set("Authorization", "Bearer "+s.bridgeToken)
	}
	resp, err := s.bridgeHTTP.Do(req)
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(io.LimitReader(resp.Body, 4<<20))
	if err != nil {
		return "", err
	}
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return "", fmt.Errorf("bridge HTTP %d: %s", resp.StatusCode, strings.TrimSpace(string(body)))
	}
	return string(body), nil
}

func okToolResult(id interface{}, v interface{}) rpcResponse {
	raw, _ := json.Marshal(v)
	return okToolResultRaw(id, string(raw))
}

func okToolResultRaw(id interface{}, text string) rpcResponse {
	return rpcResponse{
		JSONRPC: "2.0",
		ID:      id,
		Result: map[string]interface{}{
			"content": []map[string]string{
				{"type": "text", "text": text},
			},
		},
	}
}

func writeRPC(w http.ResponseWriter, r *http.Request, resp rpcResponse) {
	accept := strings.ToLower(r.Header.Get("Accept"))
	encoded, _ := json.Marshal(resp)
	if strings.Contains(accept, "text/event-stream") {
		w.Header().Set("Content-Type", "text/event-stream")
		w.Header().Set("Cache-Control", "no-cache")
		w.WriteHeader(http.StatusOK)
		_, _ = fmt.Fprintf(w, "event: message\ndata: %s\n\n", encoded)
		if f, ok := w.(http.Flusher); ok {
			f.Flush()
		}
		return
	}
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(http.StatusOK)
	_, _ = w.Write(encoded)
}
