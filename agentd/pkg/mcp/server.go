package mcp

import (
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"strings"
	"sync"
	"time"

	"quickcode-agentd/pkg/agents"
	"quickcode-agentd/pkg/bootstrap"
)

type Server struct {
	registry *agents.Registry
	manifest *bootstrap.Manifest
	rootDir  string

	mu        sync.Mutex
	sessionID string
	sseSubs   map[chan string]struct{}
}

func NewServer(reg *agents.Registry, manifest *bootstrap.Manifest, rootDir string) *Server {
	return &Server{
		registry:  reg,
		manifest:  manifest,
		rootDir:   rootDir,
		sessionID: fmt.Sprintf("qc-mcp-%d", time.Now().UnixNano()),
		sseSubs:   make(map[chan string]struct{}),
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
				"serverInfo":      map[string]string{"name": "quickcode-mcp", "version": "1.0.0"},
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
	return []toolDef{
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
	}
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
			"root_dir":              s.rootDir,
			"agents":                s.registry.Catalog(true),
			"plan":                  plan,
			"pending_download_bytes": pending,
		})
	default:
		return rpcResponse{JSONRPC: "2.0", ID: id, Error: &rpcError{Code: -32601, Message: fmt.Sprintf("unknown tool %q", params.Name)}}
	}
}

func okToolResult(id interface{}, v interface{}) rpcResponse {
	raw, _ := json.Marshal(v)
	return rpcResponse{
		JSONRPC: "2.0",
		ID:      id,
		Result: map[string]interface{}{
			"content": []map[string]string{
				{"type": "text", "text": string(raw)},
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
