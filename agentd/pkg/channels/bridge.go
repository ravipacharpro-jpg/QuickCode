package channels

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"strings"
	"sync"
	"time"
)

// Config holds OpenClaw-inspired outbound messaging channel settings.
type Config struct {
	TelegramBotToken string `json:"telegram_bot_token,omitempty"`
	TelegramChatID   string `json:"telegram_chat_id,omitempty"`
	WebhookURL       string `json:"webhook_url,omitempty"`
}

type MessageRecord struct {
	Channel   string    `json:"channel"`
	Text      string    `json:"text"`
	Delivered bool      `json:"delivered"`
	Error     string    `json:"error,omitempty"`
	SentAt    time.Time `json:"sent_at"`
}

type Bridge struct {
	mu      sync.RWMutex
	cfg     Config
	history []MessageRecord
	client  *http.Client
	tgBase  string
}

func NewBridge() *Bridge {
	return &Bridge{
		client: &http.Client{Timeout: 10 * time.Second},
		tgBase: "https://api.telegram.org",
	}
}

func (b *Bridge) Configure(cfg Config) {
	b.mu.Lock()
	defer b.mu.Unlock()
	b.cfg = cfg
}

func (b *Bridge) Status() map[string]interface{} {
	b.mu.RLock()
	defer b.mu.RUnlock()
	return map[string]interface{}{
		"telegram_configured": b.cfg.TelegramBotToken != "" && b.cfg.TelegramChatID != "",
		"webhook_configured":  b.cfg.WebhookURL != "",
		"recent_count":        len(b.history),
	}
}

func (b *Bridge) Send(ctx context.Context, channel, text string) (MessageRecord, error) {
	if strings.TrimSpace(text) == "" {
		return MessageRecord{}, errors.New("message text cannot be empty")
	}
	b.mu.RLock()
	cfg := b.cfg
	base := b.tgBase
	b.mu.RUnlock()

	rec := MessageRecord{Channel: channel, Text: text, SentAt: time.Now().UTC()}
	var err error
	switch channel {
	case "telegram":
		if cfg.TelegramBotToken == "" || cfg.TelegramChatID == "" {
			err = errors.New("telegram bot token or chat_id not configured")
		} else {
			payload, _ := json.Marshal(map[string]string{
				"chat_id": cfg.TelegramChatID,
				"text":    text,
			})
			url := fmt.Sprintf("%s/bot%s/sendMessage", strings.TrimRight(base, "/"), cfg.TelegramBotToken)
			err = b.postJSON(ctx, url, payload)
		}
	case "webhook":
		if cfg.WebhookURL == "" {
			err = errors.New("webhook_url not configured")
		} else {
			payload, _ := json.Marshal(map[string]string{"source": "quickcode", "text": text})
			err = b.postJSON(ctx, cfg.WebhookURL, payload)
		}
	default:
		err = fmt.Errorf("unsupported channel %q", channel)
	}

	if err != nil {
		rec.Error = err.Error()
	} else {
		rec.Delivered = true
	}

	b.mu.Lock()
	b.history = append(b.history, rec)
	if len(b.history) > 50 {
		b.history = b.history[len(b.history)-50:]
	}
	b.mu.Unlock()
	return rec, err
}

func (b *Bridge) postJSON(ctx context.Context, url string, payload []byte) error {
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, url, bytes.NewReader(payload))
	if err != nil {
		return err
	}
	req.Header.Set("Content-Type", "application/json")
	resp, err := b.client.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return fmt.Errorf("channel endpoint returned HTTP %d", resp.StatusCode)
	}
	return nil
}
