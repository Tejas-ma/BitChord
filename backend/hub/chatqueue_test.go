package hub

import (
	"net/http"
	"net/http/httptest"
	"runtime"
	"strings"
	"testing"
	"time"

	"github.com/gorilla/websocket"
)

func chatSocketPair(t *testing.T) (*websocket.Conn, *websocket.Conn) {
	t.Helper()
	upgrader := websocket.Upgrader{CheckOrigin: func(*http.Request) bool { return true }}
	serverConns := make(chan *websocket.Conn, 1)
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		conn, err := upgrader.Upgrade(w, r, nil)
		if err != nil {
			return
		}
		serverConns <- conn
		<-r.Context().Done()
	}))
	t.Cleanup(srv.Close)

	url := "ws" + strings.TrimPrefix(srv.URL, "http")
	client, _, err := websocket.DefaultDialer.Dial(url, nil)
	if err != nil {
		t.Fatalf("dial: %v", err)
	}
	var server *websocket.Conn
	select {
	case server = <-serverConns:
	case <-time.After(2 * time.Second):
		t.Fatal("no server connection")
	}
	t.Cleanup(func() {
		_ = client.Close()
		_ = server.Close()
	})
	return client, server
}

// A full queue drops its oldest message, never its newest.
func TestEnqueueChatDropsOldest(t *testing.T) {
	sc := &SafeConn{chatSignal: make(chan struct{}, 1)}
	for i := 0; i < chatQueueSize+8; i++ {
		sc.EnqueueChat(i)
	}
	if len(sc.chatQueue) != chatQueueSize {
		t.Fatalf("expected a queue of %d, got %d", chatQueueSize, len(sc.chatQueue))
	}
	if sc.chatQueue[0] != 8 {
		t.Fatalf("expected the eight oldest to be dropped, first is %v", sc.chatQueue[0])
	}
	if sc.chatQueue[chatQueueSize-1] != chatQueueSize+7 {
		t.Fatalf("expected the newest kept, last is %v", sc.chatQueue[chatQueueSize-1])
	}
}

// The writer drains the queue through the ordinary write path, in order.
func TestChatWriterDrainsQueue(t *testing.T) {
	client, server := chatSocketPair(t)
	sc := NewSafeConn(server)
	defer sc.Close()

	for i := 0; i < 3; i++ {
		sc.EnqueueChat(map[string]interface{}{"seq": i})
	}

	for i := 0; i < 3; i++ {
		var got map[string]interface{}
		_ = client.SetReadDeadline(time.Now().Add(2 * time.Second))
		if err := client.ReadJSON(&got); err != nil {
			t.Fatalf("read %d: %v", i, err)
		}
		if got["seq"] != float64(i) {
			t.Fatalf("expected message %d, got %v", i, got)
		}
	}
}

// Every connection starts exactly one chat writer, and Stop ends it. Repeating
// this must not grow the goroutine count.
func TestChatWriterGoroutineDoesNotLeak(t *testing.T) {
	_, server := chatSocketPair(t)

	runtime.GC()
	time.Sleep(20 * time.Millisecond)
	before := runtime.NumGoroutine()

	for i := 0; i < 50; i++ {
		sc := NewSafeConn(server)
		sc.Stop()
		sc.WaitStopped()
	}

	time.Sleep(100 * time.Millisecond)
	after := runtime.NumGoroutine()
	if after > before+2 {
		t.Fatalf("goroutines grew from %d to %d over 50 connections", before, after)
	}
}

// Detach stops the connection's writer, so a removed member leaves no goroutine
// behind.
func TestDetachStopsChatWriter(t *testing.T) {
	_, server := chatSocketPair(t)
	h := NewHub()
	sc := h.Attach("AAAAAA", "m1", server)
	if len(h.MembersOnline("AAAAAA")) != 1 {
		t.Fatal("expected the member to be attached")
	}
	h.Detach("AAAAAA", "m1", sc)
	done := make(chan struct{})
	go func() {
		sc.WaitStopped()
		close(done)
	}()
	select {
	case <-done:
	case <-time.After(2 * time.Second):
		t.Fatal("the chat writer did not stop after Detach")
	}
}
