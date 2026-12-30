package channels

import (
	"context"
	"net/http"
	"net/http/httptest"
	"testing"
)

func TestWebhookChannelDelivery(t *testing.T) {
	var hits int
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		hits++
		w.WriteHeader(http.StatusAccepted)
	}))
	defer srv.Close()

	b := NewBridge()
	b.Configure(Config{WebhookURL: srv.URL})
	rec, err := b.Send(context.Background(), "webhook", "QuickCode ready")
	if err != nil {
		t.Fatalf("unexpected send error: %v", err)
	}
	if !rec.Delivered || hits != 1 {
		t.Fatalf("expected delivery=true and hits=1, got %+v hits=%d", rec, hits)
	}
}
