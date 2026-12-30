package agents

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"os/exec"
	"strings"
	"sync"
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

func ValidKind(raw string) (Kind, bool) {
	switch Kind(raw) {
	case KindAntigravity, KindOpenCode, KindClaude, KindCodex, KindDSH:
		return Kind(raw), true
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

type Runner interface {
	Run(ctx context.Context, workspace, prompt string) (string, error)
}

type CLIRunner struct {
	Binary    string
	BuildArgs func(workspace, prompt string) []string
}

func (c *CLIRunner) Run(ctx context.Context, workspace, prompt string) (string, error) {
	if strings.TrimSpace(c.Binary) == "" {
		return "", errors.New("agent binary is not configured")
	}
	cmd := exec.CommandContext(ctx, c.Binary, c.BuildArgs(workspace, prompt)...)
	cmd.Dir = workspace
	var stdout, stderr bytes.Buffer
	cmd.Stdout = &stdout
	cmd.Stderr = &stderr
	if err := cmd.Run(); err != nil {
		msg := strings.TrimSpace(stderr.String())
		if msg == "" {
			msg = err.Error()
		}
		return "", fmt.Errorf("%s failed: %s", c.Binary, msg)
	}
	return strings.TrimSpace(stdout.String()), nil
}

type Registry struct {
	mu      sync.RWMutex
	runners map[Kind]Runner
	tasks   map[string]*Task
	cancels map[string]context.CancelFunc
	seq     int64
}

func NewRegistry() *Registry {
	return &Registry{
		runners: make(map[Kind]Runner),
		tasks:   make(map[string]*Task),
		cancels: make(map[string]context.CancelFunc),
	}
}

func NewDefaultRegistry(agyBin, openCodeBin, claudeBin, codexBin, dshBin string) *Registry {
	r := NewRegistry()
	_ = r.Register(KindAntigravity, &CLIRunner{Binary: pick(agyBin, "agy"), BuildArgs: func(_, p string) []string { return []string{"run", "--non-interactive", p} }})
	_ = r.Register(KindOpenCode, &CLIRunner{Binary: pick(openCodeBin, "opencode"), BuildArgs: func(_, p string) []string { return []string{"run", p} }})
	_ = r.Register(KindClaude, &CLIRunner{Binary: pick(claudeBin, "claude"), BuildArgs: func(_, p string) []string { return []string{"-p", p, "--output-format", "stream-json"} }})
	_ = r.Register(KindCodex, &CLIRunner{Binary: pick(codexBin, "codex"), BuildArgs: func(_, p string) []string { return []string{"exec", p} }})
	_ = r.Register(KindDSH, &CLIRunner{Binary: pick(dshBin, "dsh"), BuildArgs: func(_, p string) []string { return []string{"run", p} }})
	return r
}

func pick(v, fallback string) string {
	if strings.TrimSpace(v) != "" {
		return v
	}
	return fallback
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
	return nil
}

func (r *Registry) SupportedKinds() []Kind {
	r.mu.RLock()
	defer r.mu.RUnlock()
	order := []Kind{KindAntigravity, KindOpenCode, KindClaude, KindCodex, KindDSH}
	out := make([]Kind, 0, len(order))
	for _, k := range order {
		if _, ok := r.runners[k]; ok {
			out = append(out, k)
		}
	}
	return out
}

func (r *Registry) Delegate(kind Kind, workspace, prompt string) (*Task, error) {
	if strings.TrimSpace(prompt) == "" {
		return nil, errors.New("prompt cannot be empty")
	}
	if strings.TrimSpace(workspace) == "" {
		workspace = "/workspace"
	}
	r.mu.Lock()
	runner, ok := r.runners[kind]
	if !ok {
		r.mu.Unlock()
		return nil, fmt.Errorf("agent %q not registered", kind)
	}
	r.seq++
	id := fmt.Sprintf("qc-%d", r.seq)
	now := time.Now().UTC()
	task := &Task{
		ID:        id,
		Agent:     kind,
		Workspace: workspace,
		Prompt:    prompt,
		Status:    StatusRunning,
		CreatedAt: now,
		UpdatedAt: now,
	}
	ctx, cancel := context.WithCancel(context.Background())
	r.tasks[id] = task
	r.cancels[id] = cancel
	r.mu.Unlock()

	go func() {
		defer cancel()
		out, err := runner.Run(ctx, workspace, prompt)
		r.mu.Lock()
		defer r.mu.Unlock()
		delete(r.cancels, id)
		task.UpdatedAt = time.Now().UTC()
		if task.Status == StatusStopped {
			return
		}
		if err != nil {
			if errors.Is(err, context.Canceled) {
				task.Status = StatusStopped
			} else {
				task.Status = StatusFailed
				task.Error = err.Error()
			}
			return
		}
		task.Status = StatusCompleted
		task.Output = out
	}()

	return r.Get(id)
}

func (r *Registry) Get(id string) (*Task, error) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	t, ok := r.tasks[id]
	if !ok {
		return nil, fmt.Errorf("task %q not found", id)
	}
	cp := *t
	return &cp, nil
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

func (r *Registry) Stop(id string) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	t, ok := r.tasks[id]
	if !ok {
		return fmt.Errorf("task %q not found", id)
	}
	if cancel, exists := r.cancels[id]; exists {
		t.Status = StatusStopped
		t.UpdatedAt = time.Now().UTC()
		cancel()
		delete(r.cancels, id)
	}
	return nil
}

func (r *Registry) StopAll() {
	r.mu.Lock()
	cancels := make([]context.CancelFunc, 0, len(r.cancels))
	for id, c := range r.cancels {
		if t, ok := r.tasks[id]; ok {
			t.Status = StatusStopped
			t.UpdatedAt = time.Now().UTC()
		}
		cancels = append(cancels, c)
	}
	r.cancels = make(map[string]context.CancelFunc)
	r.mu.Unlock()
	for _, c := range cancels {
		c()
	}
}
