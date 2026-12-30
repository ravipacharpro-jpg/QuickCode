package bootstrap

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"path/filepath"
)

type Component struct {
	ID          string   `json:"id"`
	DisplayName string   `json:"display_name"`
	Version     string   `json:"version"`
	Arch        string   `json:"arch"`
	URL         string   `json:"url"`
	SHA256      string   `json:"sha256"`
	SizeBytes   int64    `json:"size_bytes"`
	Required    bool     `json:"required"`
	MarkerFile  string   `json:"marker_file"`
	DependsOn   []string `json:"depends_on,omitempty"`
}

type Manifest struct {
	Schema     int         `json:"schema"`
	Arch       string      `json:"arch"`
	Components []Component `json:"components"`
}

type PlanItem struct {
	Component Component `json:"component"`
	Installed bool      `json:"installed"`
	Action    string    `json:"action"`
}

func LoadManifest(path string) (*Manifest, error) {
	data, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	return ParseManifest(data)
}

func ParseManifest(data []byte) (*Manifest, error) {
	var m Manifest
	if err := json.Unmarshal(data, &m); err != nil {
		return nil, fmt.Errorf("invalid manifest: %w", err)
	}
	if m.Schema != 1 {
		return nil, fmt.Errorf("unsupported schema %d", m.Schema)
	}
	if m.Arch != "arm64-v8a" {
		return nil, fmt.Errorf("unsupported arch %q", m.Arch)
	}
	seen := make(map[string]bool, len(m.Components))
	for _, c := range m.Components {
		if c.ID == "" {
			return nil, errors.New("component id cannot be empty")
		}
		if seen[c.ID] {
			return nil, fmt.Errorf("duplicate component %q", c.ID)
		}
		seen[c.ID] = true
	}
	return &m, nil
}

func BuildPlan(m *Manifest, rootDir string) ([]PlanItem, int64) {
	items := make([]PlanItem, 0, len(m.Components))
	var downloadBytes int64
	for _, c := range m.Components {
		installed := false
		if c.MarkerFile != "" {
			st, err := os.Stat(filepath.Join(rootDir, filepath.FromSlash(c.MarkerFile)))
			if err == nil && !st.IsDir() {
				installed = true
			}
		}
		action := "install"
		if installed {
			action = "skip"
		} else {
			downloadBytes += c.SizeBytes
		}
		items = append(items, PlanItem{Component: c, Installed: installed, Action: action})
	}
	return items, downloadBytes
}

func VerifyFileSHA256(path, expectedHex string) error {
	f, err := os.Open(path)
	if err != nil {
		return err
	}
	defer f.Close()
	h := sha256.New()
	if _, err := io.Copy(h, f); err != nil {
		return err
	}
	got := hex.EncodeToString(h.Sum(nil))
	if got != expectedHex {
		return fmt.Errorf("sha256 mismatch: got %s want %s", got, expectedHex)
	}
	return nil
}
