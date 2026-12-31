package agyhub

import (
	"os"
	"path/filepath"
	"testing"
)

func TestSyncVoiceAuthMirrorsUnifiedAndJetskiTokens(t *testing.T) {
	home := t.TempDir()
	src := filepath.Join(home, ".gemini", "antigravity-cli", "antigravity-oauth-token-unified")
	if err := os.MkdirAll(filepath.Dir(src), 0o700); err != nil {
		t.Fatal(err)
	}
	payload := `{"token":{"access_token":"ya29.test"},"unified":true,"id_token_email":"user@example.com"}`
	if err := os.WriteFile(src, []byte(payload), 0o600); err != nil {
		t.Fatal(err)
	}

	sup := NewSupervisor(home, "", 1235, 0, "")
	sup.syncVoiceAuth()

	expected := []string{
		filepath.Join(home, ".gemini", "quickcode", "antigravity-oauth-token-unified"),
		filepath.Join(home, ".gemini", "jetski-standalone-oauth-token-unified"),
		filepath.Join(home, ".gemini", "jetski-standalone-oauth-token"),
	}
	for _, dst := range expected {
		got, err := os.ReadFile(dst)
		if err != nil {
			t.Fatalf("expected mirrored token at %s: %v", dst, err)
		}
		if string(got) != payload {
			t.Fatalf("token mismatch at %s: got %q", dst, string(got))
		}
	}
}
