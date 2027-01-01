package agyhub

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestMultiAccountStoreAndSwitch(t *testing.T) {
	home := t.TempDir()
	sup := NewSupervisor(home, filepath.Join(home, "ws"), 0, "")

	acc1Tok := `{"access_token":"tok-1","id_token_email":"one@gmail.com"}`
	acc2Tok := `{"access_token":"tok-2","id_token_email":"two@gmail.com"}`

	sup.snapshotAccountFiles([]byte(acc1Tok), []byte("sess-1"))
	sup.snapshotAccountFiles([]byte(acc2Tok), []byte("sess-2"))
	sup.writeTokenFiles([]byte(acc2Tok), []byte("sess-2"))

	accounts := sup.ListAccounts()
	if len(accounts) != 2 {
		t.Fatalf("expected 2 accounts, got %d (%+v)", len(accounts), accounts)
	}
	if sup.ActiveAccountEmail() != "two@gmail.com" {
		t.Fatalf("expected active account two@gmail.com, got %q", sup.ActiveAccountEmail())
	}

	if err := sup.SwitchAccount(context.Background(), "one@gmail.com"); err != nil {
		t.Fatalf("SwitchAccount error: %v", err)
	}
	if sup.ActiveAccountEmail() != "one@gmail.com" {
		t.Fatalf("expected active account one@gmail.com after switch, got %q", sup.ActiveAccountEmail())
	}
	tokPath := filepath.Join(home, ".gemini", "quickcode", "antigravity-oauth-token-unified")
	raw, err := os.ReadFile(tokPath)
	if err != nil || !strings.Contains(string(raw), "tok-1") {
		t.Fatalf("expected switched token tok-1 in %s, got %q (err=%v)", tokPath, string(raw), err)
	}
}

func TestAlwaysAllowPersistenceAndApprovalResponse(t *testing.T) {
	home := t.TempDir()
	sup := NewSupervisor(home, filepath.Join(home, "ws"), 0, "")
	sup.AddAlwaysAllow("run_command:ls", "List directory")
	if !sup.isAlwaysAllowed("run_command:ls") {
		t.Fatalf("expected run_command:ls to be always allowed")
	}
	if sup.isAlwaysAllowed("run_command:rm") {
		t.Fatalf("did not expect run_command:rm to be allowed")
	}

	var calledMethod string
	var gotBody map[string]interface{}
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		calledMethod = filepath.Base(r.URL.Path)
		_ = json.NewDecoder(r.Body).Decode(&gotBody)
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"cascadeSummaries":{}}`))
	}))
	defer srv.Close()

	// Exercise parseRequestedInteraction directly
	ri := map[string]interface{}{
		"permission": map[string]interface{}{
			"reason":                  "Inspect system settings",
			"actionDescription":       "Read Android settings",
			"suggestedPersistPattern": "settings",
		},
	}
	item := parseRequestedInteraction("c-1", "t-1", 4, ri)
	if item == nil || item.Kind != "permission" || item.SuggestedKey != "permission:settings" {
		t.Fatalf("unexpected parsed approval item: %+v", item)
	}

	// Simulate Always Allow removal
	rem := sup.RemoveAlwaysAllow("run_command:ls")
	if len(rem) != 0 || sup.isAlwaysAllowed("run_command:ls") {
		t.Fatalf("expected AlwaysAllow rule removal to persist")
	}
	_ = calledMethod
	_ = gotBody
}
