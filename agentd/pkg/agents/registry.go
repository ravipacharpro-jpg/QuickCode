package agents

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"syscall"
	"time"
)

type Kind string

const (
	KindAntigravity Kind = "antigravity"
	KindOpenCode    Kind = "opencode"
	KindClaude      Kind = "claude"
	KindCodex       Kind = "codex"
	KindDSH         Kind = "dsh"
)

var AllKinds = []Kind{
	KindAntigravity,
	KindOpenCode,
	KindClaude,
	KindCodex,
	KindDSH,
}

func ValidKind(raw string) (Kind, bool) {
	switch Kind(strings.ToLower(strings.TrimSpace(raw))) {
	case KindAntigravity, "agy":
		return KindAntigravity, true
	case KindOpenCode:
		return KindOpenCode, true
	case KindClaude, "claude-code":
		return KindClaude, true
	case KindCodex:
		return KindCodex, true
	case KindDSH, "deepseek":
		return KindDSH, true
	default:
		return "", false
	}
}

type TaskStatus string

const (
	StatusRunning   TaskStatus = "running"
	StatusCompleted TaskStatus = "completed"
	StatusFailed    TaskStatus = "failed"
	StatusStopped   TaskStatus = "stopped"
)

type Task struct {
	ID        string     `json:"id"`
	Agent     Kind       `json:"agent"`
	Workspace string     `json:"workspace"`
	Prompt    string     `json:"prompt"`
	Status    TaskStatus `json:"status"`
	Output    string     `json:"output,omitempty"`
	Error     string     `json:"error,omitempty"`
	CreatedAt time.Time  `json:"created_at"`
	UpdatedAt time.Time  `json:"updated_at"`
}

type AgentInfo struct {
	Kind        Kind   `json:"kind"`
	DisplayName string `json:"display_name"`
	Installed   bool   `json:"installed"`
	BinaryPath  string `json:"binary_path,omitempty"`
	Version     string `json:"version,omitempty"`
}

type Runner interface {
	Run(ctx context.Context, workspace, prompt string) (string, error)
}

type StreamingRunner interface {
	Runner
	RunStream(ctx context.Context, workspace, prompt string, onChunk func(string)) (string, error)
}

type CLIRunner struct {
	Binary    string
	HomeDir   string
	BuildArgs func(workspace, prompt string) []string
	ExtraEnv  func() []string
}

func (c *CLIRunner) Resolve() string {
	return ResolveBinary(c.HomeDir, c.Binary)
}

func (c *CLIRunner) Run(ctx context.Context, workspace, prompt string) (string, error) {
	return c.RunStream(ctx, workspace, prompt, nil)
}

func (c *CLIRunner) RunStream(ctx context.Context, workspace, prompt string, onChunk func(string)) (string, error) {
	bin := c.Resolve()
	if bin == "" {
		return "", fmt.Errorf("%s is not installed yet", c.Binary)
	}
	if _, err := os.Stat(workspace); err != nil {
		_ = os.MkdirAll(workspace, 0o755)
	}
	cmd := exec.CommandContext(ctx, bin, c.BuildArgs(workspace, prompt)...)
	cmd.Dir = workspace
	cmd.Env = BuildRuntimeEnv(c.HomeDir)
	if c.ExtraEnv != nil {
		cmd.Env = append(cmd.Env, c.ExtraEnv()...)
	}
	cmd.SysProcAttr = &syscall.SysProcAttr{Setpgid: true}
	var outBuf, errBuf cappedBuffer
	outBuf.limit = 512 << 10
	errBuf.limit = 256 << 10
	if onChunk != nil {
		var lastPush time.Time
		var pushMu sync.Mutex
		outBuf.onWrite = func(snapshot string) {
			pushMu.Lock()
			due := time.Since(lastPush) >= 250*time.Millisecond
			if due {
				lastPush = time.Now()
			}
			pushMu.Unlock()
			if due {
				onChunk(strings.TrimSpace(snapshot))
			}
		}
	}
	cmd.Stdout = &outBuf
	cmd.Stderr = &errBuf
	if err := cmd.Start(); err != nil {
		return "", fmt.Errorf("start %s: %w", bin, err)
	}
	done := make(chan error, 1)
	go func() {
		done <- cmd.Wait()
	}()
	select {
	case <-ctx.Done():
		if cmd.Process != nil {
			_ = syscall.Kill(-cmd.Process.Pid, syscall.SIGKILL)
		}
		<-done
		return strings.TrimSpace(outBuf.String()), ctx.Err()
	case err := <-done:
		out := strings.TrimSpace(outBuf.String())
		if err != nil {
			msg := strings.TrimSpace(errBuf.String())
			if msg == "" {
				msg = err.Error()
			}
			if out != "" {
				return out, fmt.Errorf("%s failed: %s", filepath.Base(bin), msg)
			}
			return "", fmt.Errorf("%s failed: %s", filepath.Base(bin), msg)
		}
		if out == "" {
			out = strings.TrimSpace(errBuf.String())
		}
		return out, nil
	}
}

type cappedBuffer struct {
	mu      sync.Mutex
	limit   int
	buf     bytes.Buffer
	onWrite func(string)
}

func (b *cappedBuffer) Write(p []byte) (int, error) {
	b.mu.Lock()
	if b.limit <= 0 {
		b.mu.Unlock()
		return len(p), nil
	}
	if b.buf.Len()+len(p) <= b.limit {
		_, _ = b.buf.Write(p)
	} else {
		keep := b.limit - len(p)
		if keep <= 0 {
			b.buf.Reset()
			_, _ = b.buf.Write(p[len(p)-b.limit:])
		} else {
			cur := b.buf.Bytes()
			tail := append([]byte(nil), cur[len(cur)-keep:]...)
			b.buf.Reset()
			_, _ = b.buf.Write(tail)
			_, _ = b.buf.Write(p)
		}
	}
	cb := b.onWrite
	var snap string
	if cb != nil {
		snap = b.buf.String()
	}
	b.mu.Unlock()
	if cb != nil {
		cb(snap)
	}
	return len(p), nil
}

func (b *cappedBuffer) String() string {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.buf.String()
}

func ResolveHomeDir(explicit string) string {
	if s := strings.TrimSpace(explicit); s != "" {
		return s
	}
	if s := strings.TrimSpace(os.Getenv("HOME")); s != "" {
		return s
	}
	if h, err := os.UserHomeDir(); err == nil && h != "" {
		return h
	}
	return "/root"
}

func BuildRuntimeEnv(homeDir string) []string {
	home := ResolveHomeDir(homeDir)
	extraPath := []string{
		filepath.Join(home, ".local", "bin"),
		filepath.Join(home, ".opencode", "bin"),
		filepath.Join(home, ".quickcode", "bin"),
		"/opt/quickcode/node/bin",
		"/usr/local/sbin",
		"/usr/local/bin",
		"/usr/sbin",
		"/usr/bin",
		"/sbin",
		"/bin",
	}
	curPath := os.Getenv("PATH")
	if curPath != "" {
		extraPath = append(extraPath, curPath)
	}
	seen := make(map[string]bool)
	dedup := make([]string, 0, len(extraPath))
	for _, p := range extraPath {
		for _, part := range strings.Split(p, ":") {
			if part != "" && !seen[part] {
				seen[part] = true
				dedup = append(dedup, part)
			}
		}
	}

	env := make([]string, 0, len(os.Environ())+6)
	for _, kv := range os.Environ() {
		if strings.HasPrefix(kv, "PATH=") || strings.HasPrefix(kv, "HOME=") {
			continue
		}
		env = append(env, kv)
	}
	env = append(env,
		"HOME="+home,
		"PATH="+strings.Join(dedup, ":"),
		"TERM=xterm-256color",
	)
	if os.Getenv("SSL_CERT_FILE") == "" {
		if _, err := os.Stat("/etc/ssl/certs/ca-certificates.crt"); err == nil {
			env = append(env, "SSL_CERT_FILE=/etc/ssl/certs/ca-certificates.crt")
		}
	}
	return env
}

// EnsureRuntimePathLinks guarantees all QuickCode CLI agents and Node tools
// remain discoverable on PATH inside login shells, non-login shells, and subagents.
func EnsureRuntimePathLinks(homeDir string) {
	home := ResolveHomeDir(homeDir)
	line := "export PATH=\"/root/.local/bin:/root/.opencode/bin:/root/.quickcode/bin:/opt/quickcode/node/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin\""

	if fi, err := os.Stat("/etc/profile.d"); err == nil && fi.IsDir() {
		_ = os.WriteFile("/etc/profile.d/quickcode.sh", []byte(line+"\n"), 0o644)
	}
	for _, rcName := range []string{".profile", ".bashrc"} {
		rcPath := filepath.Join(home, rcName)
		existing, _ := os.ReadFile(rcPath)
		if !strings.Contains(string(existing), "/.local/bin") {
			updated := string(existing)
			if len(updated) > 0 && !strings.HasSuffix(updated, "\n") {
				updated += "\n"
			}
			updated += line + "\n"
			_ = os.WriteFile(rcPath, []byte(updated), 0o644)
		}
	}

	if fi, err := os.Stat("/usr/local/bin"); err != nil || !fi.IsDir() {
		return
	}
	toolDirs := []string{
		filepath.Join(home, ".local", "bin"),
		filepath.Join(home, ".opencode", "bin"),
		filepath.Join(home, ".quickcode", "bin"),
		"/opt/quickcode/node/bin",
	}
	for _, tool := range []string{"agy", "opencode", "claude", "codex", "dsh", "node", "npm", "pnpm"} {
		var resolved string
		for _, dir := range toolDirs {
			cand := filepath.Join(dir, tool)
			if st, sErr := os.Stat(cand); sErr == nil && !st.IsDir() && st.Mode()&0o111 != 0 {
				resolved = cand
				break
			}
		}
		if resolved == "" {
			continue
		}
		dst := filepath.Join("/usr/local/bin", tool)
		if cur, rErr := os.Readlink(dst); rErr == nil && cur == resolved {
			continue
		}
		_ = os.Remove(dst)
		_ = os.Symlink(resolved, dst)
	}
}

func ResolveBinary(homeDir, nameOrPath string) string {
	val := strings.TrimSpace(nameOrPath)
	if val == "" {
		return ""
	}
	if strings.ContainsRune(val, filepath.Separator) {
		if fi, err := os.Stat(val); err == nil && !fi.IsDir() && fi.Mode()&0o111 != 0 {
			return val
		}
		return ""
	}
	home := ResolveHomeDir(homeDir)
	candidates := []string{
		filepath.Join(home, ".local", "bin", val),
		filepath.Join(home, ".opencode", "bin", val),
		filepath.Join(home, ".quickcode", "bin", val),
		filepath.Join("/opt/quickcode/bin", val),
		filepath.Join("/usr/local/bin", val),
		filepath.Join("/usr/bin", val),
	}
	for _, cand := range candidates {
		if fi, err := os.Stat(cand); err == nil && !fi.IsDir() && fi.Mode()&0o111 != 0 {
			return cand
		}
	}
	if found, err := exec.LookPath(val); err == nil {
		return found
	}
	return ""
}

func ProbeVersion(homeDir, bin string) string {
	if bin == "" {
		return ""
	}
	ctx, cancel := context.WithTimeout(context.Background(), 4*time.Second)
	defer cancel()
	cmd := exec.CommandContext(ctx, bin, "--version")
	cmd.Env = BuildRuntimeEnv(homeDir)
	out, err := cmd.CombinedOutput()
	if err != nil && len(out) == 0 {
		return ""
	}
	for _, line := range strings.Split(strings.TrimSpace(string(out)), "\n") {
		line = strings.TrimSpace(line)
		if line != "" {
			if len(line) > 80 {
				line = line[:80]
			}
			return line
		}
	}
	return ""
}

type Registry struct {
	mu             sync.RWMutex
	homeDir        string
	bins           map[Kind]string
	runners        map[Kind]Runner
	tasks          map[string]*Task
	cancels        map[string]context.CancelFunc
	versionCache   map[string]cachedVersion
	probing        map[string]bool
	seq            int64
	onTaskFinished func(Task)
}

type cachedVersion struct {
	size    int64
	modUnix int64
	version string
}

func NewRegistry() *Registry {
	return &Registry{
		homeDir:      ResolveHomeDir(""),
		bins:         make(map[Kind]string),
		runners:      make(map[Kind]Runner),
		tasks:        make(map[string]*Task),
		cancels:      make(map[string]context.CancelFunc),
		versionCache: make(map[string]cachedVersion),
		probing:      make(map[string]bool),
	}
}

func NewDefaultRegistry(homeDir, agyBin, openCodeBin, claudeBin, codexBin, dshBin string) *Registry {
	r := NewRegistry()
	r.homeDir = ResolveHomeDir(homeDir)
	bins := map[Kind]string{
		KindAntigravity: pick(agyBin, "agy"),
		KindOpenCode:    pick(openCodeBin, "opencode"),
		KindClaude:      pick(claudeBin, "claude"),
		KindCodex:       pick(codexBin, "codex"),
		KindDSH:         pick(dshBin, "dsh"),
	}
	r.bins = bins
	_ = r.Register(KindAntigravity, &CLIRunner{Binary: bins[KindAntigravity], HomeDir: r.homeDir, BuildArgs: func(_, p string) []string {
		st := r.GetAgyStatus()
		args := []string{"-p", p, "--output-format", "text", "--mode", st.Mode}
		if st.Mode != "plan" {
			args = append(args, "--dangerously-skip-permissions")
		}
		if st.Model != "" {
			args = append(args, "--model", st.Model)
		}
		if st.Effort != "" {
			args = append(args, "--effort", st.Effort)
		}
		return args
	}})
	_ = r.Register(KindOpenCode, &CLIRunner{
		Binary:  bins[KindOpenCode],
		HomeDir: r.homeDir,
		BuildArgs: func(_, p string) []string {
			return []string{"run", "--standalone", "--auto", "--agent", r.SelectedOpenCodeMode(), "--model", r.SelectedOpenCodeModel(), p}
		},
		ExtraEnv: r.SelectedOpenCodeEnv,
	})
	_ = r.Register(KindClaude, &CLIRunner{Binary: bins[KindClaude], HomeDir: r.homeDir, BuildArgs: func(_, p string) []string { return []string{"-p", p, "--output-format", "text"} }})
	_ = r.Register(KindCodex, &CLIRunner{Binary: bins[KindCodex], HomeDir: r.homeDir, BuildArgs: func(_, p string) []string { return []string{"exec", p} }})
	_ = r.Register(KindDSH, &CLIRunner{Binary: bins[KindDSH], HomeDir: r.homeDir, BuildArgs: func(_, p string) []string { return []string{"run", p} }})
	return r
}

func pick(v, fallback string) string {
	if strings.TrimSpace(v) != "" {
		return strings.TrimSpace(v)
	}
	return fallback
}

func displayName(kind Kind) string {
	switch kind {
	case KindAntigravity:
		return "Antigravity CLI (agy)"
	case KindOpenCode:
		return "OpenCode CLI"
	case KindClaude:
		return "Claude Code"
	case KindCodex:
		return "OpenAI Codex CLI"
	case KindDSH:
		return "DeepSeek Harness (dsh)"
	default:
		return string(kind)
	}
}

func (r *Registry) Register(kind Kind, runner Runner) error {
	if _, ok := ValidKind(string(kind)); !ok {
		return fmt.Errorf("unsupported agent %q", kind)
	}
	if runner == nil {
		return errors.New("runner cannot be nil")
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	r.runners[kind] = runner
	if cr, ok := runner.(*CLIRunner); ok {
		r.bins[kind] = cr.Binary
	}
	return nil
}

func (r *Registry) SetOnTaskFinished(cb func(Task)) {
	r.mu.Lock()
	r.onTaskFinished = cb
	r.mu.Unlock()
}

func (r *Registry) SupportedKinds() []Kind {
	r.mu.RLock()
	defer r.mu.RUnlock()
	out := make([]Kind, 0, len(AllKinds))
	for _, k := range AllKinds {
		if _, ok := r.runners[k]; ok {
			out = append(out, k)
		}
	}
	return out
}

func (r *Registry) Catalog(probeVersions bool) []AgentInfo {
	r.mu.RLock()
	home := r.homeDir
	bins := make(map[Kind]string, len(r.bins))
	for k, v := range r.bins {
		bins[k] = v
	}
	r.mu.RUnlock()

	out := make([]AgentInfo, 0, len(AllKinds))
	for _, k := range AllKinds {
		name := pick(bins[k], string(k))
		if k == KindAntigravity && name == "antigravity" {
			name = "agy"
		}
		resolved := ResolveBinary(home, name)
		info := AgentInfo{
			Kind:        k,
			DisplayName: displayName(k),
			Installed:   resolved != "",
			BinaryPath:  resolved,
		}
		if resolved != "" && probeVersions {
			info.Version = r.cachedOrAsyncProbe(home, resolved)
		}
		out = append(out, info)
	}
	return out
}

func (r *Registry) cachedOrAsyncProbe(home, bin string) string {
	fi, err := os.Stat(bin)
	if err != nil {
		return ""
	}
	r.mu.Lock()
	if cv, ok := r.versionCache[bin]; ok && cv.size == fi.Size() && cv.modUnix == fi.ModTime().UnixNano() {
		r.mu.Unlock()
		return cv.version
	}
	alreadyProbing := r.probing[bin]
	if !alreadyProbing {
		r.probing[bin] = true
	}
	r.mu.Unlock()

	if !alreadyProbing {
		go func(b string, sz, mod int64) {
			ver := ProbeVersion(home, b)
			r.mu.Lock()
			r.versionCache[b] = cachedVersion{size: sz, modUnix: mod, version: ver}
			delete(r.probing, b)
			r.mu.Unlock()
		}(bin, fi.Size(), fi.ModTime().UnixNano())
	}
	return ""
}

func (r *Registry) ExecShell(ctx context.Context, workspace, command string) (string, int, error) {
	if strings.TrimSpace(command) == "" {
		return "", 1, errors.New("command cannot be empty")
	}
	ws := strings.TrimSpace(workspace)
	if ws == "" {
		ws = r.homeDir
	}
	_ = os.MkdirAll(ws, 0o755)
	cmd := exec.CommandContext(ctx, "/bin/sh", "-lc", command)
	cmd.Dir = ws
	cmd.Env = BuildRuntimeEnv(r.homeDir)
	cmd.SysProcAttr = &syscall.SysProcAttr{Setpgid: true}
	var out cappedBuffer
	out.limit = 512 << 10
	cmd.Stdout = &out
	cmd.Stderr = &out
	if err := cmd.Start(); err != nil {
		return "", 1, err
	}
	done := make(chan error, 1)
	go func() { done <- cmd.Wait() }()
	select {
	case <-ctx.Done():
		if cmd.Process != nil {
			_ = syscall.Kill(-cmd.Process.Pid, syscall.SIGKILL)
		}
		<-done
		return strings.TrimSpace(out.String()), 124, ctx.Err()
	case err := <-done:
		code := 0
		if err != nil {
			code = 1
			var exitErr *exec.ExitError
			if errors.As(err, &exitErr) {
				code = exitErr.ExitCode()
			}
		}
		return strings.TrimSpace(out.String()), code, err
	}
}

func (r *Registry) Delegate(kind Kind, workspace, prompt string) (*Task, error) {
	if strings.TrimSpace(prompt) == "" {
		return nil, errors.New("prompt cannot be empty")
	}
	if strings.TrimSpace(workspace) == "" {
		workspace = filepath.Join(r.homeDir, "workspace")
	}
	r.mu.Lock()
	runner, ok := r.runners[kind]
	if !ok {
		r.mu.Unlock()
		return nil, fmt.Errorf("agent %q not registered", kind)
	}
	r.seq++
	now := time.Now().UTC()
	id := fmt.Sprintf("%s-%d-%d", kind, now.UnixMilli(), r.seq)
	task := &Task{
		ID:        id,
		Agent:     kind,
		Workspace: workspace,
		Prompt:    prompt,
		Status:    StatusRunning,
		CreatedAt: now,
		UpdatedAt: now,
	}
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Minute)
	r.tasks[id] = task
	r.cancels[id] = cancel
	r.pruneFinishedTasksLocked(64)
	r.mu.Unlock()

	go func() {
		defer cancel()
		var out string
		var err error
		if sr, isStream := runner.(StreamingRunner); isStream {
			out, err = sr.RunStream(ctx, workspace, prompt, func(live string) {
				if live == "" {
					return
				}
				r.mu.Lock()
				if t := r.tasks[id]; t != nil && t.Status == StatusRunning {
					t.Output = live
					t.UpdatedAt = time.Now().UTC()
				}
				r.mu.Unlock()
			})
		} else {
			out, err = runner.Run(ctx, workspace, prompt)
		}
		r.mu.Lock()
		t := r.tasks[id]
		if t == nil {
			r.mu.Unlock()
			return
		}
		t.UpdatedAt = time.Now().UTC()
		t.Output = out
		if t.Status != StatusStopped {
			if err != nil {
				t.Status = StatusFailed
				t.Error = err.Error()
			} else {
				t.Status = StatusCompleted
			}
		}
		cpFinished := *t
		cb := r.onTaskFinished
		r.mu.Unlock()
		if cb != nil {
			cb(cpFinished)
		}
	}()

	cp := *task
	return &cp, nil
}

func (r *Registry) Get(id string) (*Task, bool) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	t, ok := r.tasks[id]
	if !ok {
		return nil, false
	}
	cp := *t
	return &cp, true
}

func (r *Registry) List() []Task {
	r.mu.RLock()
	defer r.mu.RUnlock()
	out := make([]Task, 0, len(r.tasks))
	for _, t := range r.tasks {
		out = append(out, *t)
	}
	return out
}

func (r *Registry) Stop(id string) bool {
	r.mu.Lock()
	defer r.mu.Unlock()
	t, ok := r.tasks[id]
	if !ok {
		return false
	}
	if cancel, exists := r.cancels[id]; exists {
		cancel()
		delete(r.cancels, id)
	}
	if t.Status == StatusRunning {
		t.Status = StatusStopped
		t.UpdatedAt = time.Now().UTC()
	}
	return true
}

func (r *Registry) pruneFinishedTasksLocked(maxTasks int) {
	if len(r.tasks) <= maxTasks {
		return
	}
	var finished []*Task
	for _, t := range r.tasks {
		if t.Status != StatusRunning {
			finished = append(finished, t)
		}
	}
	sort.Slice(finished, func(i, j int) bool {
		return finished[i].UpdatedAt.Before(finished[j].UpdatedAt)
	})
	excess := len(r.tasks) - maxTasks
	for i := 0; i < excess && i < len(finished); i++ {
		delete(r.tasks, finished[i].ID)
		delete(r.cancels, finished[i].ID)
	}
}

func (r *Registry) StopAll() {
	r.mu.Lock()
	cancels := make([]context.CancelFunc, 0, len(r.cancels))
	for id, c := range r.cancels {
		cancels = append(cancels, c)
		delete(r.cancels, id)
	}
	for _, t := range r.tasks {
		if t.Status == StatusRunning {
			t.Status = StatusStopped
			t.UpdatedAt = time.Now().UTC()
		}
	}
	r.mu.Unlock()
	for _, c := range cancels {
		c()
	}
}
