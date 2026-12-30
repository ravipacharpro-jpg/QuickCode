package installers

import (
	"archive/tar"
	"compress/gzip"
	"context"
	"crypto/sha256"
	"crypto/sha512"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"runtime"
	"strings"
	"sync"
	"time"

	"quickcode-agentd/pkg/agents"
)

const (
	agyManifestBaseURL    = "https://antigravity-cli-auto-updater-974169037036.us-central1.run.app/manifests"
	openCodeLatestURL     = "https://opencode.ai/update/api/latest/cli/npm"
	claudeReleasesURL     = "https://downloads.claude.ai/claude-code-releases"
	codexGitHubLatestURL  = "https://api.github.com/repos/openai/codex/releases/latest"
	codexGitHubWebLatest  = "https://github.com/openai/codex/releases/latest"
	node26ARM64URL        = "https://nodejs.org/dist/v26.13.0/node-v26.13.0-linux-arm64.tar.xz"
	node26ARM64SHA256     = "406fe3fbde1c054adff8b297c16fdb5af6659db327c1ac8acd46b56ef1af9a92"
	pinnedDshVersion      = "0.2.2-rc.5"
	pinnedSharpWasm       = "0.35.5"
	maxExtractedBinBytes  = 1 << 30
)

var semverRe = regexp.MustCompile(`^[0-9]+\.[0-9]+\.[0-9]+$`)

type JobSnapshot struct {
	Agent    agents.Kind `json:"agent"`
	Running  bool        `json:"running"`
	Success  bool        `json:"success"`
	Stage    string      `json:"stage"`
	Error    string      `json:"error,omitempty"`
	Log      string      `json:"log"`
	Started  time.Time   `json:"started"`
	Finished *time.Time  `json:"finished,omitempty"`
}

type job struct {
	mu       sync.Mutex
	agent    agents.Kind
	running  bool
	success  bool
	stage    string
	errMsg   string
	logBuf   strings.Builder
	started  time.Time
	finished *time.Time
}

func (j *job) logf(stage, format string, args ...interface{}) {
	j.mu.Lock()
	defer j.mu.Unlock()
	if stage != "" {
		j.stage = stage
	}
	fmt.Fprintf(&j.logBuf, format+"\n", args...)
	if j.logBuf.Len() > 192<<10 {
		s := j.logBuf.String()
		j.logBuf.Reset()
		j.logBuf.WriteString("…\n" + s[len(s)-(96<<10):])
	}
}

func (j *job) snapshot() JobSnapshot {
	j.mu.Lock()
	defer j.mu.Unlock()
	return JobSnapshot{
		Agent:    j.agent,
		Running:  j.running,
		Success:  j.success,
		Stage:    j.stage,
		Error:    j.errMsg,
		Log:      j.logBuf.String(),
		Started:  j.started,
		Finished: j.finished,
	}
}

type Manager struct {
	homeDir string
	client  *http.Client

	mu   sync.Mutex
	jobs map[agents.Kind]*job

	onInstalled func(kind agents.Kind)
}

func NewManager(homeDir string, onInstalled func(kind agents.Kind)) *Manager {
	return &Manager{
		homeDir:     agents.ResolveHomeDir(homeDir),
		client:      &http.Client{Timeout: 20 * time.Minute},
		jobs:        make(map[agents.Kind]*job),
		onInstalled: onInstalled,
	}
}

func (m *Manager) Jobs() []JobSnapshot {
	m.mu.Lock()
	defer m.mu.Unlock()
	out := make([]JobSnapshot, 0, len(agents.AllKinds))
	for _, k := range agents.AllKinds {
		if j, ok := m.jobs[k]; ok {
			out = append(out, j.snapshot())
		}
	}
	return out
}

func (m *Manager) StartInstall(kind agents.Kind) (JobSnapshot, error) {
	if _, ok := agents.ValidKind(string(kind)); !ok {
		return JobSnapshot{}, fmt.Errorf("unsupported agent %q", kind)
	}
	m.mu.Lock()
	if cur, ok := m.jobs[kind]; ok {
		cur.mu.Lock()
		running := cur.running
		snap := JobSnapshot{
			Agent:    cur.agent,
			Running:  cur.running,
			Success:  cur.success,
			Stage:    cur.stage,
			Error:    cur.errMsg,
			Log:      cur.logBuf.String(),
			Started:  cur.started,
			Finished: cur.finished,
		}
		cur.mu.Unlock()
		if running {
			m.mu.Unlock()
			return snap, nil
		}
	}
	j := &job{
		agent:   kind,
		running: true,
		stage:   "starting",
		started: time.Now().UTC(),
	}
	m.jobs[kind] = j
	m.mu.Unlock()

	go m.runInstallJob(kind, j)
	return j.snapshot(), nil
}

func (m *Manager) runInstallJob(kind agents.Kind, j *job) {
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Minute)
	defer cancel()

	var err error
	switch kind {
	case agents.KindAntigravity:
		err = m.installAgy(ctx, j)
	case agents.KindOpenCode:
		err = m.installOpenCode(ctx, j)
	case agents.KindClaude:
		err = m.installClaude(ctx, j)
	case agents.KindCodex:
		err = m.installCodex(ctx, j)
	case agents.KindDSH:
		err = m.installDSH(ctx, j)
	default:
		err = fmt.Errorf("unknown agent %s", kind)
	}

	now := time.Now().UTC()
	j.mu.Lock()
	j.running = false
	j.finished = &now
	if err != nil {
		j.success = false
		j.stage = "failed"
		j.errMsg = err.Error()
		fmt.Fprintf(&j.logBuf, "ERROR: %v\n", err)
	} else {
		j.success = true
		j.stage = "completed"
		fmt.Fprintln(&j.logBuf, "READY.")
	}
	j.mu.Unlock()

	if err == nil && m.onInstalled != nil {
		m.onInstalled(kind)
	}
}

func (m *Manager) localBinDir() string {
	return filepath.Join(m.homeDir, ".local", "bin")
}

func (m *Manager) installAgy(ctx context.Context, j *job) error {
	goos := runtime.GOOS
	if goos == "android" {
		goos = "linux"
	}
	manifestURL := fmt.Sprintf("%s/%s_%s.json", agyManifestBaseURL, goos, runtime.GOARCH)
	j.logf("manifest", "Fetching %s", manifestURL)
	var manifest struct {
		Version string `json:"version"`
		URL     string `json:"url"`
		SHA512  string `json:"sha512"`
	}
	if err := m.getJSON(ctx, manifestURL, &manifest); err != nil {
		return err
	}
	if manifest.URL == "" || strings.TrimSpace(manifest.SHA512) == "" {
		return errors.New("agy manifest incomplete")
	}

	tmp, err := os.CreateTemp("", "qc-agy-*.tar.gz")
	if err != nil {
		return err
	}
	tmpPath := tmp.Name()
	_ = tmp.Close()
	defer os.Remove(tmpPath)

	j.logf("downloading", "Downloading agy %s", manifest.Version)
	gotSHA512, _, err := m.downloadWithSHA512(ctx, manifest.URL, tmpPath, j)
	if err != nil {
		return err
	}
	if !strings.EqualFold(gotSHA512, strings.TrimSpace(manifest.SHA512)) {
		return fmt.Errorf("agy sha512 mismatch: got %s expected %s", gotSHA512, manifest.SHA512)
	}
	j.logf("extracting", "SHA-512 verified; extracting binary")

	dest := filepath.Join(m.localBinDir(), "agy")
	if err := extractSingleBinaryFromTarGz(tmpPath, dest, func(name string) bool {
		base := filepath.Base(name)
		return base == "agy" || base == "antigravity"
	}); err != nil {
		return err
	}
	v := agents.ProbeVersion(m.homeDir, dest)
	j.logf("verifying", "Installed %s (%s)", dest, v)
	return nil
}

func (m *Manager) installOpenCode(ctx context.Context, j *job) error {
	target := "linux-" + mapArch(runtime.GOARCH)
	j.logf("manifest", "Fetching latest OpenCode release for %s", target)
	var latest struct {
		Version  string `json:"version"`
		Package  string `json:"package"`
		Metadata struct {
			Package string `json:"package"`
		} `json:"metadata"`
	}
	if err := m.getJSON(ctx, openCodeLatestURL, &latest); err != nil {
		return err
	}
	pkg := latest.Metadata.Package
	if pkg == "" {
		pkg = latest.Package
	}
	if pkg == "" {
		pkg = "@opencode/cli"
	}
	if latest.Version == "" {
		return errors.New("empty opencode version")
	}
	archPkg := strings.TrimSuffix(pkg, "/cli") + "/cli-" + target
	metaURL := "https://registry.npmjs.org/" + strings.Replace(url.PathEscape(archPkg), "%40", "@", 1) + "/" + latest.Version
	var meta struct {
		Dist struct {
			Tarball   string `json:"tarball"`
			Integrity string `json:"integrity"`
		} `json:"dist"`
	}
	if err := m.getJSON(ctx, metaURL, &meta); err != nil {
		return err
	}
	if meta.Dist.Tarball == "" {
		return errors.New("opencode registry metadata missing tarball URL")
	}

	tmp, err := os.CreateTemp("", "qc-opencode-*.tgz")
	if err != nil {
		return err
	}
	tmpPath := tmp.Name()
	_ = tmp.Close()
	defer os.Remove(tmpPath)

	j.logf("downloading", "Downloading OpenCode %s", latest.Version)
	_, gotB64, err := m.downloadWithSHA512(ctx, meta.Dist.Tarball, tmpPath, j)
	if err != nil {
		return err
	}
	if strings.HasPrefix(meta.Dist.Integrity, "sha512-") {
		want := strings.TrimPrefix(meta.Dist.Integrity, "sha512-")
		if gotB64 != want {
			return fmt.Errorf("opencode sha512 mismatch")
		}
		j.logf("verifying", "SHA-512 SRI integrity verified")
	}

	dest := filepath.Join(m.localBinDir(), "opencode")
	if err := extractSingleBinaryFromTarGz(tmpPath, dest, func(name string) bool {
		return strings.TrimPrefix(name, "./") == "package/bin/opencode" || filepath.Base(name) == "opencode"
	}); err != nil {
		return err
	}
	j.logf("verifying", "Installed %s (%s)", dest, agents.ProbeVersion(m.homeDir, dest))
	return nil
}

func (m *Manager) installClaude(ctx context.Context, j *job) error {
	platform := "linux-" + mapArch(runtime.GOARCH)
	j.logf("manifest", "Checking latest Claude Code release")
	verBytes, err := m.getBytes(ctx, claudeReleasesURL+"/latest", 2048)
	if err != nil {
		return err
	}
	version := strings.TrimSpace(string(verBytes))
	if !semverRe.MatchString(version) {
		return fmt.Errorf("unexpected claude version %q", version)
	}
	var manifest struct {
		Platforms map[string]struct {
			Checksum string `json:"checksum"`
			Size     int64  `json:"size"`
		} `json:"platforms"`
	}
	if err := m.getJSON(ctx, claudeReleasesURL+"/"+version+"/manifest.json", &manifest); err != nil {
		return err
	}
	entry, ok := manifest.Platforms[platform]
	if !ok || len(entry.Checksum) != 64 {
		return fmt.Errorf("claude release missing platform %s", platform)
	}

	versionsDir := filepath.Join(m.homeDir, ".local", "share", "claude", "versions")
	if err := os.MkdirAll(versionsDir, 0o755); err != nil {
		return err
	}
	target := filepath.Join(versionsDir, version)
	tmp := target + ".part"
	defer os.Remove(tmp)

	j.logf("downloading", "Downloading Claude Code %s (%s)", version, platform)
	gotSHA, err := m.downloadWithSHA256(ctx, claudeReleasesURL+"/"+version+"/"+platform+"/claude", tmp, j)
	if err != nil {
		return err
	}
	if !strings.EqualFold(gotSHA, entry.Checksum) {
		return fmt.Errorf("claude sha256 mismatch: got %s expected %s", gotSHA, entry.Checksum)
	}
	if err := os.Chmod(tmp, 0o755); err != nil {
		return err
	}
	if err := os.Rename(tmp, target); err != nil {
		return err
	}
	if err := os.MkdirAll(m.localBinDir(), 0o755); err != nil {
		return err
	}
	link := filepath.Join(m.localBinDir(), "claude")
	_ = os.Remove(link + ".tmp")
	if err := os.Symlink(target, link+".tmp"); err != nil {
		return err
	}
	if err := os.Rename(link+".tmp", link); err != nil {
		return err
	}
	j.logf("verifying", "Installed %s -> %s (%s)", link, version, agents.ProbeVersion(m.homeDir, link))
	return nil
}

func (m *Manager) installCodex(ctx context.Context, j *job) error {
	target := "aarch64-unknown-linux-musl"
	if runtime.GOARCH == "amd64" {
		target = "x86_64-unknown-linux-musl"
	}
	assetName := "codex-" + target + ".tar.gz"
	j.logf("manifest", "Looking up latest OpenAI Codex release (%s)", assetName)

	type ghRelease struct {
		TagName string `json:"tag_name"`
		Assets  []struct {
			Name   string `json:"name"`
			URL    string `json:"browser_download_url"`
			Digest string `json:"digest"`
		} `json:"assets"`
	}
	var rel ghRelease
	if err := m.getJSON(ctx, codexGitHubLatestURL, &rel); err != nil {
		// Fallback via web redirect tag resolution
		tagURL, rErr := m.resolveFinalURL(ctx, codexGitHubWebLatest)
		if rErr != nil {
			return err
		}
		parts := strings.Split(strings.TrimSuffix(tagURL, "/"), "/")
		tag := parts[len(parts)-1]
		rel.TagName = tag
		dlURL := fmt.Sprintf("https://github.com/openai/codex/releases/download/%s/%s", tag, assetName)
		rel.Assets = append(rel.Assets, struct {
			Name   string `json:"name"`
			URL    string `json:"browser_download_url"`
			Digest string `json:"digest"`
		}{Name: assetName, URL: dlURL})
	}

	var dlURL, digest string
	for _, a := range rel.Assets {
		if a.Name == assetName {
			dlURL = a.URL
			digest = a.Digest
			break
		}
	}
	if dlURL == "" {
		return fmt.Errorf("codex release missing asset %s", assetName)
	}

	tmp, err := os.CreateTemp("", "qc-codex-*.tar.gz")
	if err != nil {
		return err
	}
	tmpPath := tmp.Name()
	_ = tmp.Close()
	defer os.Remove(tmpPath)

	j.logf("downloading", "Downloading Codex %s", rel.TagName)
	gotSHA, err := m.downloadWithSHA256(ctx, dlURL, tmpPath, j)
	if err != nil {
		return err
	}
	if strings.HasPrefix(digest, "sha256:") {
		want := strings.TrimPrefix(digest, "sha256:")
		if !strings.EqualFold(gotSHA, want) {
			return fmt.Errorf("codex sha256 mismatch: got %s expected %s", gotSHA, want)
		}
		j.logf("verifying", "SHA-256 verified")
	}

	if err := os.MkdirAll(m.localBinDir(), 0o755); err != nil {
		return err
	}
	extracted, err := extractMatchingBinaries(tmpPath, m.localBinDir(), func(name string) string {
		base := filepath.Base(name)
		if base == "codex" || base == "codex-"+target {
			return "codex"
		}
		if strings.HasPrefix(base, "codex-code-mode-host") {
			return "codex-code-mode-host"
		}
		return ""
	})
	if err != nil {
		return err
	}
	if _, ok := extracted["codex"]; !ok {
		return errors.New("codex archive did not contain codex binary")
	}
	j.logf("verifying", "Installed %s (%s)", extracted["codex"], agents.ProbeVersion(m.homeDir, extracted["codex"]))
	return nil
}

func (m *Manager) installDSH(ctx context.Context, j *job) error {
	nodeBin, err := m.ensureNode26(ctx, j)
	if err != nil {
		return err
	}
	nodeBinDir := filepath.Dir(nodeBin)
	npmBin := filepath.Join(nodeBinDir, "npm")
	pnpmBin := filepath.Join(nodeBinDir, "pnpm")
	if _, err := os.Stat(pnpmBin); err != nil {
		j.logf("configuring", "Installing pnpm via Node 26")
		if err := m.runLogged(ctx, j, nodeBinDir, npmBin, "install", "-g", "pnpm"); err != nil {
			return fmt.Errorf("install pnpm: %w", err)
		}
	}

	dshDir := filepath.Join(m.homeDir, ".local", "share", "dsh")
	if err := os.MkdirAll(dshDir, 0o755); err != nil {
		return err
	}
	if err := os.WriteFile(filepath.Join(dshDir, "package.json"), []byte(`{"name":"quickcode-dsh","private":true}`+"\n"), 0o644); err != nil {
		return err
	}
	j.logf("downloading", "Installing @deepseek-ai/dsh@%s with pnpm", pinnedDshVersion)
	if err := m.runLogged(ctx, j, nodeBinDir, pnpmBin, "add", "--dir", dshDir, "@deepseek-ai/dsh@"+pinnedDshVersion, "@img/sharp-wasm32@"+pinnedSharpWasm); err != nil {
		return fmt.Errorf("pnpm add dsh: %w", err)
	}

	dshEntry := filepath.Join(dshDir, "node_modules", ".bin", "dsh")
	if _, err := os.Stat(dshEntry); err != nil {
		return fmt.Errorf("dsh entrypoint missing at %s", dshEntry)
	}

	if err := os.MkdirAll(m.localBinDir(), 0o755); err != nil {
		return err
	}
	wrapper := filepath.Join(m.localBinDir(), "dsh")
	script := fmt.Sprintf("#!/bin/sh\nexport PATH=%q:\"$PATH\"\nexec %q \"$@\"\n", nodeBinDir, dshEntry)
	if err := os.WriteFile(wrapper, []byte(script), 0o755); err != nil {
		return err
	}
	j.logf("verifying", "Installed %s (%s)", wrapper, agents.ProbeVersion(m.homeDir, wrapper))
	return nil
}

func (m *Manager) ensureNode26(ctx context.Context, j *job) (string, error) {
	nodeBin := "/opt/quickcode/node/bin/node"
	if fi, err := os.Stat(nodeBin); err == nil && !fi.IsDir() {
		return nodeBin, nil
	}
	if existing := agents.ResolveBinary(m.homeDir, "node"); existing != "" {
		return existing, nil
	}
	j.logf("downloading", "Downloading Node.js 26.13.0 arm64")
	tmp, err := os.CreateTemp("", "qc-node-*.tar.xz")
	if err != nil {
		return "", err
	}
	tmpPath := tmp.Name()
	_ = tmp.Close()
	defer os.Remove(tmpPath)

	gotSHA, err := m.downloadWithSHA256(ctx, node26ARM64URL, tmpPath, j)
	if err != nil {
		return "", err
	}
	if !strings.EqualFold(gotSHA, node26ARM64SHA256) {
		return "", fmt.Errorf("node sha256 mismatch: got %s expected %s", gotSHA, node26ARM64SHA256)
	}
	j.logf("extracting", "Node SHA-256 verified; extracting /opt/quickcode/node")
	parent := "/opt/quickcode/node"
	if err := os.MkdirAll(parent, 0o755); err != nil {
		parent = filepath.Join(m.homeDir, ".local", "share", "node")
		_ = os.MkdirAll(parent, 0o755)
	}
	cmd := exec.CommandContext(ctx, "tar", "-xJf", tmpPath, "--strip-components=1", "-C", parent)
	if out, err := cmd.CombinedOutput(); err != nil {
		return "", fmt.Errorf("extract node: %v: %s", err, string(out))
	}
	return filepath.Join(parent, "bin", "node"), nil
}

func (m *Manager) runLogged(ctx context.Context, j *job, extraBinDir, bin string, args ...string) error {
	cmd := exec.CommandContext(ctx, bin, args...)
	env := agents.BuildRuntimeEnv(m.homeDir)
	if extraBinDir != "" {
		for i, kv := range env {
			if strings.HasPrefix(kv, "PATH=") {
				env[i] = "PATH=" + extraBinDir + ":" + strings.TrimPrefix(kv, "PATH=")
			}
		}
	}
	cmd.Env = env
	out, err := cmd.CombinedOutput()
	for _, line := range strings.Split(strings.TrimSpace(string(out)), "\n") {
		if strings.TrimSpace(line) != "" {
			j.logf("", "%s", line)
		}
	}
	return err
}

func (m *Manager) getJSON(ctx context.Context, rawURL string, dst interface{}) error {
	data, err := m.getBytes(ctx, rawURL, 8<<20)
	if err != nil {
		return err
	}
	return json.Unmarshal(data, dst)
}

func (m *Manager) getBytes(ctx context.Context, rawURL string, limit int64) ([]byte, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, rawURL, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("User-Agent", "QuickCode-Agentd/1.0")
	resp, err := m.client.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("GET %s: HTTP %d", rawURL, resp.StatusCode)
	}
	return io.ReadAll(io.LimitReader(resp.Body, limit))
}

func (m *Manager) resolveFinalURL(ctx context.Context, rawURL string) (string, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, rawURL, nil)
	if err != nil {
		return "", err
	}
	resp, err := m.client.Do(req)
	if err != nil {
		return "", err
	}
	resp.Body.Close()
	return resp.Request.URL.String(), nil
}

func (m *Manager) downloadWithSHA256(ctx context.Context, rawURL, destPath string, j *job) (string, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, rawURL, nil)
	if err != nil {
		return "", err
	}
	req.Header.Set("User-Agent", "QuickCode-Agentd/1.0")
	resp, err := m.client.Do(req)
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return "", fmt.Errorf("GET %s: HTTP %d", rawURL, resp.StatusCode)
	}
	f, err := os.OpenFile(destPath, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o600)
	if err != nil {
		return "", err
	}
	defer f.Close()
	h := sha256.New()
	var written int64
	last := time.Now()
	buf := make([]byte, 128<<10)
	for {
		n, rerr := resp.Body.Read(buf)
		if n > 0 {
			if _, werr := f.Write(buf[:n]); werr != nil {
				return "", werr
			}
			_, _ = h.Write(buf[:n])
			written += int64(n)
			if time.Since(last) > 2*time.Second {
				last = time.Now()
				if resp.ContentLength > 0 {
					j.logf("downloading", "%d / %d MB", written>>20, resp.ContentLength>>20)
				} else {
					j.logf("downloading", "%d MB", written>>20)
				}
			}
		}
		if rerr == io.EOF {
			break
		}
		if rerr != nil {
			return "", rerr
		}
	}
	return hex.EncodeToString(h.Sum(nil)), nil
}

func (m *Manager) downloadWithSHA512(ctx context.Context, rawURL, destPath string, j *job) (string, string, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, rawURL, nil)
	if err != nil {
		return "", "", err
	}
	req.Header.Set("User-Agent", "QuickCode-Agentd/1.0")
	resp, err := m.client.Do(req)
	if err != nil {
		return "", "", err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return "", "", fmt.Errorf("GET %s: HTTP %d", rawURL, resp.StatusCode)
	}
	f, err := os.OpenFile(destPath, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o600)
	if err != nil {
		return "", "", err
	}
	defer f.Close()
	h := sha512.New()
	var written int64
	last := time.Now()
	buf := make([]byte, 128<<10)
	for {
		n, rerr := resp.Body.Read(buf)
		if n > 0 {
			if _, werr := f.Write(buf[:n]); werr != nil {
				return "", "", werr
			}
			_, _ = h.Write(buf[:n])
			written += int64(n)
			if time.Since(last) > 2*time.Second {
				last = time.Now()
				if resp.ContentLength > 0 {
					j.logf("downloading", "%d / %d MB", written>>20, resp.ContentLength>>20)
				} else {
					j.logf("downloading", "%d MB", written>>20)
				}
			}
		}
		if rerr == io.EOF {
			break
		}
		if rerr != nil {
			return "", "", rerr
		}
	}
	sum := h.Sum(nil)
	return hex.EncodeToString(sum), base64.StdEncoding.EncodeToString(sum), nil
}

func extractSingleBinaryFromTarGz(archivePath, destPath string, match func(name string) bool) error {
	if err := os.MkdirAll(filepath.Dir(destPath), 0o755); err != nil {
		return err
	}
	res, err := extractMatchingBinaries(archivePath, filepath.Dir(destPath), func(name string) string {
		if match(name) {
			return filepath.Base(destPath)
		}
		return ""
	})
	if err != nil {
		return err
	}
	if _, ok := res[filepath.Base(destPath)]; !ok {
		return fmt.Errorf("expected binary not found in %s", archivePath)
	}
	return nil
}

func extractMatchingBinaries(archivePath, destDir string, targetName func(name string) string) (map[string]string, error) {
	f, err := os.Open(archivePath)
	if err != nil {
		return nil, err
	}
	defer f.Close()
	gz, err := gzip.NewReader(f)
	if err != nil {
		return nil, err
	}
	defer gz.Close()

	tr := tar.NewReader(gz)
	outPaths := make(map[string]string)
	for {
		hdr, err := tr.Next()
		if err == io.EOF {
			break
		}
		if err != nil {
			return nil, err
		}
		if hdr.Typeflag != tar.TypeReg {
			continue
		}
		destName := targetName(hdr.Name)
		if destName == "" {
			continue
		}
		destPath := filepath.Join(destDir, destName)
		tmp := destPath + ".tmp"
		out, err := os.OpenFile(tmp, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o755)
		if err != nil {
			return nil, err
		}
		n, copyErr := io.Copy(out, io.LimitReader(tr, maxExtractedBinBytes+1))
		closeErr := out.Close()
		if copyErr != nil || closeErr != nil || n > maxExtractedBinBytes {
			_ = os.Remove(tmp)
			if copyErr != nil {
				return nil, copyErr
			}
			if closeErr != nil {
				return nil, closeErr
			}
			return nil, errors.New("archive entry exceeded max size")
		}
		if err := os.Rename(tmp, destPath); err != nil {
			_ = os.Remove(tmp)
			return nil, err
		}
		outPaths[destName] = destPath
	}
	return outPaths, nil
}

func mapArch(goarch string) string {
	if goarch == "amd64" {
		return "x64"
	}
	return goarch
}
