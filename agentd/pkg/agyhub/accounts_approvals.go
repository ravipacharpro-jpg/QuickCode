package agyhub

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
	"time"
)

type AccountInfo struct {
	Email   string `json:"email"`
	AddedAt string `json:"added_at,omitempty"`
	Active  bool   `json:"active"`
}

type accountRecord struct {
	Email          string `json:"email"`
	AddedAt        string `json:"added_at"`
	OAuthTokenJSON string `json:"oauth_token_json"`
	SessionJSON    string `json:"session_json,omitempty"`
}

type activeAccountMeta struct {
	Email string `json:"email"`
}

type AlwaysAllowRule struct {
	Key     string `json:"key"`
	Label   string `json:"label"`
	AddedAt string `json:"added_at,omitempty"`
}

type PendingApproval struct {
	ID           string `json:"id"`
	CascadeID    string `json:"cascade_id"`
	TrajectoryID string `json:"trajectory_id"`
	StepIndex    int    `json:"step_index"`
	Kind         string `json:"kind"`
	Title        string `json:"title"`
	Reason       string `json:"reason"`
	Detail       string `json:"detail,omitempty"`
	SuggestedKey string `json:"suggested_key"`
	rawMeta      map[string]interface{}
}

type RespondApprovalRequest struct {
	CascadeID    string `json:"cascade_id"`
	TrajectoryID string `json:"trajectory_id"`
	StepIndex    int    `json:"step_index"`
	Kind         string `json:"kind"`
	Allow        bool   `json:"allow"`
	Scope        string `json:"scope"` // "once", "conversation", "always"
	SuggestedKey string `json:"suggested_key"`
	Label        string `json:"label"`
}

var unsafeEmailCharRe = regexp.MustCompile(`[^a-zA-Z0-9._@-]`)

func (s *Supervisor) accountsDir() string {
	return filepath.Join(s.homeDir, ".gemini", "quickcode", "accounts")
}

func (s *Supervisor) activeAccountFile() string {
	return filepath.Join(s.accountsDir(), "_active.json")
}

func (s *Supervisor) alwaysAllowFile() string {
	return filepath.Join(s.homeDir, ".gemini", "quickcode", "always_allow.json")
}

func accountFilename(email string) string {
	clean := unsafeEmailCharRe.ReplaceAllString(strings.ToLower(strings.TrimSpace(email)), "_")
	if clean == "" {
		clean = "default"
	}
	return clean + ".json"
}

func extractTokenEmail(raw []byte) string {
	var tok struct {
		IDTokenEmail string `json:"id_token_email"`
		Email        string `json:"email"`
	}
	if json.Unmarshal(raw, &tok) == nil {
		if e := strings.TrimSpace(tok.IDTokenEmail); e != "" {
			return e
		}
		if e := strings.TrimSpace(tok.Email); e != "" {
			return e
		}
	}
	return ""
}

// snapshotAccountFiles saves the currently active Google OAuth token into the multi-account store.
func (s *Supervisor) snapshotAccountFiles(tokenData, sessionData []byte) {
	if len(tokenData) == 0 {
		return
	}
	email := extractTokenEmail(tokenData)
	if email == "" {
		// Fall back cleanly if token has no email field
		email = "google-account"
	}
	dir := s.accountsDir()
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return
	}
	path := filepath.Join(dir, accountFilename(email))
	addedAt := time.Now().Format(time.RFC3339)
	if existingRaw, err := os.ReadFile(path); err == nil {
		var prev accountRecord
		if json.Unmarshal(existingRaw, &prev) == nil && prev.AddedAt != "" {
			addedAt = prev.AddedAt
		}
	}
	rec := accountRecord{
		Email:          email,
		AddedAt:        addedAt,
		OAuthTokenJSON: string(tokenData),
		SessionJSON:    string(sessionData),
	}
	if encoded, err := json.MarshalIndent(rec, "", "  "); err == nil {
		_ = os.WriteFile(path, encoded, 0o600)
	}
	if activeEnc, err := json.Marshal(activeAccountMeta{Email: email}); err == nil {
		_ = os.WriteFile(s.activeAccountFile(), activeEnc, 0o600)
	}
}

func (s *Supervisor) ActiveAccountEmail() string {
	if data, err := os.ReadFile(s.activeAccountFile()); err == nil {
		var meta activeAccountMeta
		if json.Unmarshal(data, &meta) == nil && strings.TrimSpace(meta.Email) != "" {
			return strings.TrimSpace(meta.Email)
		}
	}
	for _, p := range s.tokenFiles() {
		if data, err := os.ReadFile(p); err == nil && len(data) > 0 {
			if e := extractTokenEmail(data); e != "" {
				return e
			}
		}
	}
	return ""
}

func (s *Supervisor) ListAccounts() []AccountInfo {
	// Ensure current on-disk OAuth token is indexed in accounts/
	for _, p := range s.tokenFiles() {
		if data, err := os.ReadFile(p); err == nil && len(data) > 0 {
			var sess []byte
			for _, subDir := range []string{"quickcode", "antigravity-cli"} {
				sp := filepath.Join(s.homeDir, ".gemini", subDir, "antigravity-oauth-token-unified-session")
				if sd, sErr := os.ReadFile(sp); sErr == nil && len(sd) > 0 {
					sess = sd
					break
				}
			}
			s.snapshotAccountFiles(data, sess)
			break
		}
	}

	entries, err := os.ReadDir(s.accountsDir())
	if err != nil {
		return nil
	}
	activeEmail := strings.ToLower(strings.TrimSpace(s.ActiveAccountEmail()))
	var out []AccountInfo
	for _, ent := range entries {
		if ent.IsDir() || strings.HasPrefix(ent.Name(), "_") || !strings.HasSuffix(ent.Name(), ".json") {
			continue
		}
		raw, err := os.ReadFile(filepath.Join(s.accountsDir(), ent.Name()))
		if err != nil {
			continue
		}
		var rec accountRecord
		if json.Unmarshal(raw, &rec) != nil || strings.TrimSpace(rec.Email) == "" {
			continue
		}
		out = append(out, AccountInfo{
			Email:   rec.Email,
			AddedAt: rec.AddedAt,
			Active:  strings.EqualFold(rec.Email, activeEmail),
		})
	}
	sort.Slice(out, func(i, j int) bool {
		if out[i].Active != out[j].Active {
			return out[i].Active
		}
		return strings.ToLower(out[i].Email) < strings.ToLower(out[j].Email)
	})
	return out
}

func (s *Supervisor) writeTokenFiles(tokenData, sessionData []byte) {
	gemDir := filepath.Join(s.homeDir, ".gemini")
	targets := []string{
		filepath.Join(gemDir, "quickcode", "antigravity-oauth-token-unified"),
		filepath.Join(gemDir, "antigravity-cli", "antigravity-oauth-token-unified"),
		filepath.Join(gemDir, "jetski-standalone-oauth-token-unified"),
		filepath.Join(gemDir, "jetski-standalone-oauth-token"),
	}
	for _, dst := range targets {
		if err := os.MkdirAll(filepath.Dir(dst), 0o700); err == nil {
			_ = os.WriteFile(dst, tokenData, 0o600)
		}
	}
	if len(sessionData) > 0 {
		for _, dirName := range []string{"quickcode", "antigravity-cli"} {
			dst := filepath.Join(gemDir, dirName, "antigravity-oauth-token-unified-session")
			if err := os.MkdirAll(filepath.Dir(dst), 0o700); err == nil {
				_ = os.WriteFile(dst, sessionData, 0o600)
			}
		}
	}
}

func (s *Supervisor) SwitchAccount(ctx context.Context, email string) error {
	cleanEmail := strings.TrimSpace(email)
	if cleanEmail == "" {
		return errors.New("email is required")
	}
	// Preserve current token in accounts/ before switching
	_ = s.ListAccounts()

	path := filepath.Join(s.accountsDir(), accountFilename(cleanEmail))
	raw, err := os.ReadFile(path)
	if err != nil {
		return fmt.Errorf("saved account not found: %s", cleanEmail)
	}
	var rec accountRecord
	if err := json.Unmarshal(raw, &rec); err != nil || strings.TrimSpace(rec.OAuthTokenJSON) == "" {
		return fmt.Errorf("saved credentials corrupt for %s", cleanEmail)
	}

	s.writeTokenFiles([]byte(rec.OAuthTokenJSON), []byte(rec.SessionJSON))
	if enc, mErr := json.Marshal(activeAccountMeta{Email: rec.Email}); mErr == nil {
		_ = os.WriteFile(s.activeAccountFile(), enc, 0o600)
	}

	s.mu.Lock()
	wasRunning := s.cmd != nil && s.cmd.Process != nil
	s.authStamp = time.Time{}
	s.authLogged = true
	s.authMethod = "google"
	s.authEmail = rec.Email
	s.mu.Unlock()

	if wasRunning {
		s.Stop()
		_ = s.StartAsync(ctx, 3500*time.Millisecond)
	}
	return nil
}

func (s *Supervisor) RemoveAccount(ctx context.Context, email string) error {
	cleanEmail := strings.TrimSpace(email)
	if cleanEmail == "" {
		return errors.New("email is required")
	}
	wasActive := strings.EqualFold(cleanEmail, s.ActiveAccountEmail())
	_ = os.Remove(filepath.Join(s.accountsDir(), accountFilename(cleanEmail)))
	if wasActive {
		remaining := s.ListAccounts()
		if len(remaining) > 0 {
			return s.SwitchAccount(ctx, remaining[0].Email)
		}
		s.Logout()
	}
	return nil
}

func (s *Supervisor) clearActiveTokenFilesForAddAccount() {
	_ = s.ListAccounts() // snapshot current active account first!
	for _, p := range s.tokenFiles() {
		_ = os.Remove(p)
	}
	for _, dirName := range []string{"quickcode", "antigravity-cli"} {
		_ = os.Remove(filepath.Join(s.homeDir, ".gemini", dirName, "antigravity-oauth-token-unified-session"))
	}
}

// --- Persistent Always-Allow Permission Store ---

func (s *Supervisor) ListAlwaysAllow() []AlwaysAllowRule {
	data, err := os.ReadFile(s.alwaysAllowFile())
	if err != nil {
		return nil
	}
	var rules []AlwaysAllowRule
	if json.Unmarshal(data, &rules) != nil {
		return nil
	}
	return rules
}

func (s *Supervisor) saveAlwaysAllow(rules []AlwaysAllowRule) {
	path := s.alwaysAllowFile()
	if err := os.MkdirAll(filepath.Dir(path), 0o700); err != nil {
		return
	}
	if encoded, err := json.MarshalIndent(rules, "", "  "); err == nil {
		_ = os.WriteFile(path, encoded, 0o600)
	}
}

func (s *Supervisor) AddAlwaysAllow(key, label string) []AlwaysAllowRule {
	k := strings.TrimSpace(key)
	if k == "" {
		return s.ListAlwaysAllow()
	}
	s.approvalsMu.Lock()
	defer s.approvalsMu.Unlock()
	rules := s.ListAlwaysAllow()
	for _, r := range rules {
		if r.Key == k {
			return rules
		}
	}
	rules = append(rules, AlwaysAllowRule{
		Key:     k,
		Label:   strings.TrimSpace(label),
		AddedAt: time.Now().Format(time.RFC3339),
	})
	s.saveAlwaysAllow(rules)
	return rules
}

func (s *Supervisor) RemoveAlwaysAllow(key string) []AlwaysAllowRule {
	k := strings.TrimSpace(key)
	s.approvalsMu.Lock()
	defer s.approvalsMu.Unlock()
	rules := s.ListAlwaysAllow()
	out := make([]AlwaysAllowRule, 0, len(rules))
	for _, r := range rules {
		if r.Key != k {
			out = append(out, r)
		}
	}
	s.saveAlwaysAllow(out)
	return out
}

func (s *Supervisor) isAlwaysAllowed(key string) bool {
	if strings.TrimSpace(key) == "" {
		return false
	}
	for _, r := range s.ListAlwaysAllow() {
		if r.Key == "*" || r.Key == key {
			return true
		}
	}
	return false
}

// --- Cascade Tool Permission Bridge (agy --hub LanguageServerService) ---

func (s *Supervisor) callHubRPC(ctx context.Context, method string, body interface{}) ([]byte, error) {
	s.mu.Lock()
	running := s.cmd != nil && s.cmd.Process != nil
	port := s.hubPort
	csrf := s.csrfToken
	s.mu.Unlock()
	if !running || port <= 0 {
		return nil, errors.New("agy hub is not running")
	}
	encoded, err := json.Marshal(body)
	if err != nil {
		return nil, err
	}
	url := fmt.Sprintf("http://127.0.0.1:%d/exa.language_server_pb.LanguageServerService/%s", port, method)
	reqCtx, cancel := context.WithTimeout(ctx, 2500*time.Millisecond)
	defer cancel()
	req, err := http.NewRequestWithContext(reqCtx, http.MethodPost, url, bytes.NewReader(encoded))
	if err != nil {
		return nil, err
	}
	req.Header.Set("Content-Type", "application/json")
	if csrf != "" {
		req.Header.Set("x-codeium-csrf-token", csrf)
	}
	resp, err := s.client.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	raw, _ := io.ReadAll(io.LimitReader(resp.Body, 2<<20))
	if resp.StatusCode >= 400 {
		return raw, fmt.Errorf("%s failed (%d): %s", method, resp.StatusCode, strings.TrimSpace(string(raw)))
	}
	return raw, nil
}

func (s *Supervisor) PollApprovals(ctx context.Context) []PendingApproval {
	rawAll, err := s.callHubRPC(ctx, "GetAllCascadeTrajectories", map[string]interface{}{})
	if err != nil {
		return nil
	}
	var allResp struct {
		CascadeSummaries map[string]json.RawMessage `json:"cascadeSummaries"`
	}
	if json.Unmarshal(rawAll, &allResp) != nil || len(allResp.CascadeSummaries) == 0 {
		return nil
	}

	var pending []PendingApproval
	for cascadeID := range allResp.CascadeSummaries {
		stepsRaw, sErr := s.callHubRPC(ctx, "GetCascadeTrajectorySteps", map[string]interface{}{
			"cascadeId": cascadeID,
		})
		if sErr != nil {
			continue
		}
		var stepsPayload struct {
			TrajectoryID string `json:"trajectoryId"`
			Steps        []struct {
				Status   string                 `json:"status"`
				Metadata map[string]interface{} `json:"metadata"`
			} `json:"steps"`
		}
		if json.Unmarshal(stepsRaw, &stepsPayload) != nil {
			continue
		}
		trajID := strings.TrimSpace(stepsPayload.TrajectoryID)
		if trajID == "" {
			trajID = cascadeID
		}
		for idx, st := range stepsPayload.Steps {
			if !strings.Contains(st.Status, "WAITING_FOR_USER") {
				continue
			}
			ri, _ := st.Metadata["requestedInteraction"].(map[string]interface{})
			if len(ri) == 0 {
				continue
			}
			item := parseRequestedInteraction(cascadeID, trajID, idx, ri)
			if item == nil {
				continue
			}
			if s.isAlwaysAllowed(item.SuggestedKey) {
				_, _ = s.RespondApproval(ctx, RespondApprovalRequest{
					CascadeID:    item.CascadeID,
					TrajectoryID: item.TrajectoryID,
					StepIndex:    item.StepIndex,
					Kind:         item.Kind,
					Allow:        true,
					Scope:        "conversation",
					SuggestedKey: item.SuggestedKey,
				}, item.rawMeta)
				continue
			}
			pending = append(pending, *item)
		}
	}
	s.approvalsMu.Lock()
	s.cachedPending = pending
	s.approvalsMu.Unlock()
	return pending
}

func strField(m map[string]interface{}, key string) string {
	v, _ := m[key].(string)
	return strings.TrimSpace(v)
}

func parseRequestedInteraction(cascadeID, trajID string, stepIdx int, ri map[string]interface{}) *PendingApproval {
	id := fmt.Sprintf("%s:%d", cascadeID, stepIdx)
	if p, ok := ri["permission"].(map[string]interface{}); ok {
		reason := strField(p, "reason")
		desc := strField(p, "actionDescription")
		pat := strField(p, "suggestedPersistPattern")
		title := desc
		if title == "" {
			title = "Permission Required"
		}
		if reason == "" {
			reason = "Tool requested permission to proceed."
		}
		sKey := "permission:" + pat
		if pat == "" {
			sKey = "permission:" + strings.ToLower(strings.Join(strings.Fields(title), "_"))
		}
		return &PendingApproval{
			ID:           id,
			CascadeID:    cascadeID,
			TrajectoryID: trajID,
			StepIndex:    stepIdx,
			Kind:         "permission",
			Title:        title,
			Reason:       reason,
			Detail:       pat,
			SuggestedKey: sKey,
			rawMeta:      p,
		}
	}
	if fp, ok := ri["filePermission"].(map[string]interface{}); ok {
		path := strField(fp, "absolutePathUri")
		reason := strField(fp, "reason")
		if reason == "" {
			reason = "Allow file access outside workspace"
		}
		return &PendingApproval{
			ID:           id,
			CascadeID:    cascadeID,
			TrajectoryID: trajID,
			StepIndex:    stepIdx,
			Kind:         "file_permission",
			Title:        "File Access Permission",
			Reason:       reason,
			Detail:       path,
			SuggestedKey: "file_permission:" + filepath.Dir(path),
			rawMeta:      fp,
		}
	}
	if rc, ok := ri["runCommand"].(map[string]interface{}); ok {
		cmdLine := strField(rc, "proposedCommandLine")
		if cmdLine == "" {
			cmdLine = strField(rc, "commandLine")
		}
		binName := strings.Fields(cmdLine)
		keyName := "shell"
		if len(binName) > 0 {
			keyName = filepath.Base(binName[0])
		}
		return &PendingApproval{
			ID:           id,
			CascadeID:    cascadeID,
			TrajectoryID: trajID,
			StepIndex:    stepIdx,
			Kind:         "run_command",
			Title:        "Run Terminal Command",
			Reason:       "Assistant wants to run a shell command.",
			Detail:       cmdLine,
			SuggestedKey: "run_command:" + keyName,
			rawMeta:      rc,
		}
	}
	if mcpSpec, ok := ri["mcp"].(map[string]interface{}); ok {
		srv := strField(mcpSpec, "serverName")
		tool := strField(mcpSpec, "toolName")
		label := strings.Trim(srv+"/"+tool, "/")
		if label == "" {
			label = "MCP Tool Call"
		}
		return &PendingApproval{
			ID:           id,
			CascadeID:    cascadeID,
			TrajectoryID: trajID,
			StepIndex:    stepIdx,
			Kind:         "mcp",
			Title:        "MCP Tool Approval",
			Reason:       "Allow MCP tool execution",
			Detail:       label,
			SuggestedKey: "mcp:" + label,
			rawMeta:      mcpSpec,
		}
	}
	if br, ok := ri["openBrowserUrl"].(map[string]interface{}); ok {
		u := strField(br, "url")
		return &PendingApproval{
			ID:           id,
			CascadeID:    cascadeID,
			TrajectoryID: trajID,
			StepIndex:    stepIdx,
			Kind:         "open_browser_url",
			Title:        "Open Browser URL",
			Reason:       "Assistant wants to open a webpage.",
			Detail:       u,
			SuggestedKey: "open_browser_url",
			rawMeta:      br,
		}
	}
	if ap, ok := ri["approvalInteraction"].(map[string]interface{}); ok {
		reason := strField(ap, "reason")
		if reason == "" {
			reason = "Assistant requested approval to continue."
		}
		return &PendingApproval{
			ID:           id,
			CascadeID:    cascadeID,
			TrajectoryID: trajID,
			StepIndex:    stepIdx,
			Kind:         "approval_interaction",
			Title:        "Tool Approval",
			Reason:       reason,
			Detail:       strField(ap, "actionDescription"),
			SuggestedKey: "approval_interaction",
			rawMeta:      ap,
		}
	}
	return nil
}

func (s *Supervisor) RespondApproval(ctx context.Context, req RespondApprovalRequest, specMeta map[string]interface{}) ([]PendingApproval, error) {
	if specMeta == nil {
		s.approvalsMu.Lock()
		for _, item := range s.cachedPending {
			if item.CascadeID == req.CascadeID && item.StepIndex == req.StepIndex {
				specMeta = item.rawMeta
				if req.Kind == "" {
					req.Kind = item.Kind
				}
				if req.SuggestedKey == "" {
					req.SuggestedKey = item.SuggestedKey
				}
				if req.Label == "" {
					req.Label = item.Title
				}
				break
			}
		}
		s.approvalsMu.Unlock()
	}

	if req.Allow && strings.EqualFold(req.Scope, "always") {
		s.AddAlwaysAllow(req.SuggestedKey, req.Label)
	}

	scopeProto := "PERMISSION_SCOPE_ONCE"
	if strings.EqualFold(req.Scope, "conversation") || strings.EqualFold(req.Scope, "always") {
		scopeProto = "PERMISSION_SCOPE_CONVERSATION"
	}

	trajID := strings.TrimSpace(req.TrajectoryID)
	if trajID == "" {
		trajID = req.CascadeID
	}
	interaction := map[string]interface{}{
		"trajectoryId": trajID,
		"stepIndex":    req.StepIndex,
	}
	switch req.Kind {
	case "permission":
		interaction["permission"] = map[string]interface{}{
			"allow": req.Allow,
			"scope": scopeProto,
		}
	case "file_permission":
		interaction["filePermission"] = map[string]interface{}{
			"allow":           req.Allow,
			"scope":           scopeProto,
			"absolutePathUri": strField(specMeta, "absolutePathUri"),
		}
	case "run_command":
		cmdLine := strField(specMeta, "proposedCommandLine")
		interaction["runCommand"] = map[string]interface{}{
			"confirm":              req.Allow,
			"proposedCommandLine":  cmdLine,
			"submittedCommandLine": cmdLine,
		}
	case "mcp":
		interaction["mcp"] = map[string]interface{}{"confirm": req.Allow}
	case "open_browser_url":
		interaction["openBrowserUrl"] = map[string]interface{}{"confirm": req.Allow}
	default:
		interaction["approvalInteraction"] = map[string]interface{}{"confirm": req.Allow}
	}

	body := map[string]interface{}{
		"conversationId": req.CascadeID,
		"interaction":    interaction,
	}
	_, err := s.callHubRPC(ctx, "HandleCascadeUserInteraction", body)
	if err != nil {
		return nil, err
	}
	return s.PollApprovals(ctx), nil
}
