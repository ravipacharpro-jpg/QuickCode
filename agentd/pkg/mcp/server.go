package mcp

import (
	"context"
	"encoding/json"
	"fmt"
	"net/http"

	"quickcode-agentd/pkg/agents"
	"quickcode-agentd/pkg/bootstrap"
	"quickcode-agentd/pkg/channels"
)

type BridgeDispatch func(ctx context.Context, target string, payload json.RawMessage) (string, error)

type Server struct {
	registry *agents.Registry
	channels *channels.Bridge
	manifest *bootstrap.Manifest
	rootDir  string
	dispatch BridgeDispatch
}

func NewServer(reg *agents.Registry, ch *channels.Bridge, manifest *bootstrap.Manifest, rootDir string, dispatch BridgeDispatch) *Server {
	return &Server{
		registry: reg,
		channels: ch,
		manifest: manifest,
		rootDir:  rootDir,
		dispatch: dispatch,
	}
}

type rpcRequest struct {
	JSONRPC string          `json:"jsonrpc"`
	ID      json.RawMessage `json:"id,omitempty"`
	Method  string          `json:"method"`
	Params  json.RawMessage `json:"params,omitempty"`
}

type rpcResponse struct {
	JSONRPC string          `json:"jsonrpc"`
	ID      json.RawMessage `json:"id,omitempty"`
	Result  interface{}     `json:"result,omitempty"`
	Error   *rpcError       `json:"error,omitempty"`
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

func (s *Server) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
		return
	}
	var req rpcRequest
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		writeRPC(w, rpcResponse{JSONRPC: "2.0", Error: &rpcError{Code: -32700, Message: "invalid JSON"}})
		return
	}
	writeRPC(w, s.Handle(r.Context(), req))
}

func (s *Server) Handle(ctx context.Context, req rpcRequest) rpcResponse {
	switch req.Method {
	case "initialize":
		return rpcResponse{
			JSONRPC: "2.0",
			ID:      req.ID,
			Result: map[string]interface{}{
				"protocolVersion": "2025-11-25",
				"serverInfo":      map[string]string{"name": "quickcode-mcp", "version": "0.2.0"},
				"capabilities":    map[string]interface{}{"tools": map[string]bool{"listChanged": false}},
			},
		}
	case "tools/list":
		return rpcResponse{
			JSONRPC: "2.0",
			ID:      req.ID,
			Result:  map[string]interface{}{"tools": s.tools()},
		}
	case "tools/call":
		return s.callTool(ctx, req)
	default:
		return rpcResponse{
			JSONRPC: "2.0",
			ID:      req.ID,
			Error:   &rpcError{Code: -32601, Message: fmt.Sprintf("method %q not found", req.Method)},
		}
	}
}

func (s *Server) tools() []toolDef {
	return []toolDef{
		{
			Name:        "agent_list",
			Description: "List QuickCode coding agents (antigravity, opencode, claude, codex, dsh) and delegated tasks.",
			InputSchema: map[string]interface{}{"type": "object", "properties": map[string]interface{}{}},
		},
		{
			Name:        "agent_delegate",
			Description: "Delegate a task from Voice Hub to any coding agent (antigravity, opencode, claude, codex, dsh).",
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
			Description: "Inspect status and output of a delegated task.",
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
			Name:        "phone_dispatch",
			Description: "Run a 3-layer phone automation action (internal, accessibility ui, or virtual_screen).",
			InputSchema: map[string]interface{}{
				"type": "object",
				"properties": map[string]interface{}{
					"layer":  map[string]interface{}{"type": "string", "enum": []string{"internal", "ui", "virtual_screen"}},
					"action": map[string]interface{}{"type": "string"},
					"args":   map[string]interface{}{"type": "object"},
				},
				"required": []string{"layer", "action"},
			},
		},
		{
			Name:        "browser_dispatch",
			Description: "Evaluate JS or navigate QuickCode's Studio WebView browser.",
			InputSchema: map[string]interface{}{
				"type": "object",
				"properties": map[string]interface{}{
					"action": map[string]interface{}{"type": "string"},
					"url":    map[string]interface{}{"type": "string"},
					"script": map[string]interface{}{"type": "string"},
				},
				"required": []string{"action"},
			},
		},
		{
			Name:        "channel_send",
			Description: "Send an outbound summary or alert to Telegram or Webhook (OpenClaw-style channel bridge).",
			InputSchema: map[string]interface{}{
				"type": "object",
				"properties": map[string]interface{}{
					"channel": map[string]interface{}{"type": "string", "enum": []string{"telegram", "webhook"}},
					"text":    map[string]interface{}{"type": "string"},
				},
				"required": []string{"channel", "text"},
			},
		},
		{
			Name:        "bootstrap_plan",
			Description: "Check auto-setup readiness from runtime manifest.",
			InputSchema: map[string]interface{}{"type": "object", "properties": map[string]interface{}{}},
		},
	}
}

func (s *Server) callTool(ctx context.Context, req rpcRequest) rpcResponse {
	var params struct {
		Name      string          `json:"name"`
		Arguments json.RawMessage `json:"arguments"`
	}
	if err := json.Unmarshal(req.Params, &params); err != nil {
		return rpcResponse{JSONRPC: "2.0", ID: req.ID, Error: &rpcError{Code: -32602, Message: "invalid params"}}
	}

	var out string
	var callErr error

	switch params.Name {
	case "agent_list":
		b, _ := json.Marshal(map[string]interface{}{"agents": s.registry.SupportedKinds(), "tasks": s.registry.List()})
		out = string(b)

	case "agent_delegate":
		var args struct {
			Agent     string `json:"agent"`
			Prompt    string `json:"prompt"`
			Workspace string `json:"workspace"`
		}
		if err := json.Unmarshal(params.Arguments, &args); err != nil {
			callErr = err
			break
		}
		kind, ok := agents.ValidKind(args.Agent)
		if !ok {
			callErr = fmt.Errorf("unsupported agent %q", args.Agent)
			break
		}
		t, err := s.registry.Delegate(kind, args.Workspace, args.Prompt)
		if err != nil {
			callErr = err
			break
		}
		b, _ := json.Marshal(t)
		out = string(b)

	case "agent_status":
		var args struct {
			TaskID string `json:"task_id"`
		}
		if err := json.Unmarshal(params.Arguments, &args); err != nil {
			callErr = err
			break
		}
		t, err := s.registry.Get(args.TaskID)
		if err != nil {
			callErr = err
			break
		}
		b, _ := json.Marshal(t)
		out = string(b)

	case "agent_stop":
		var args struct {
			TaskID string `json:"task_id"`
		}
		if err := json.Unmarshal(params.Arguments, &args); err != nil {
			callErr = err
			break
		}
		if err := s.registry.Stop(args.TaskID); err != nil {
			callErr = err
			break
		}
		out = fmt.Sprintf(`{"stopped":%q}`, args.TaskID)

	case "phone_dispatch", "browser_dispatch":
		if s.dispatch == nil {
			callErr = fmt.Errorf("%s requires Android bridge", params.Name)
			break
		}
		out, callErr = s.dispatch(ctx, params.Name, params.Arguments)

	case "channel_send":
		if s.channels == nil {
			callErr = fmt.Errorf("channel bridge unavailable")
			break
		}
		var args struct {
			Channel string `json:"channel"`
			Text    string `json:"text"`
		}
		if err := json.Unmarshal(params.Arguments, &args); err != nil {
			callErr = err
			break
		}
		rec, err := s.channels.Send(ctx, args.Channel, args.Text)
		if err != nil {
			callErr = err
			break
		}
		b, _ := json.Marshal(rec)
		out = string(b)

	case "bootstrap_plan":
		if s.manifest == nil {
			callErr = fmt.Errorf("manifest not loaded")
			break
		}
		plan, total := bootstrap.BuildPlan(s.manifest, s.rootDir)
		b, _ := json.Marshal(map[string]interface{}{"download_bytes": total, "items": plan})
		out = string(b)

	default:
		return rpcResponse{JSONRPC: "2.0", ID: req.ID, Error: &rpcError{Code: -32602, Message: fmt.Sprintf("unknown tool %q", params.Name)}}
	}

	if callErr != nil {
		return rpcResponse{
			JSONRPC: "2.0",
			ID:      req.ID,
			Result:  map[string]interface{}{"isError": true, "content": []map[string]string{{"type": "text", "text": callErr.Error()}}},
		}
	}
	return rpcResponse{
		JSONRPC: "2.0",
		ID:      req.ID,
		Result:  map[string]interface{}{"content": []map[string]string{{"type": "text", "text": out}}},
	}
}

func writeRPC(w http.ResponseWriter, resp rpcResponse) {
	w.Header().Set("Content-Type", "application/json")
	_ = json.NewEncoder(w).Encode(resp)
}
