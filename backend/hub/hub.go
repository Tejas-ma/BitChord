package hub

import (
	"errors"
	"sync"
	"time"

	"github.com/gorilla/websocket"
)

// ErrWriteBusy is returned by TryWriteJSON when another write already holds the
// connection, so the caller dropped its frame instead of queueing behind it.
var ErrWriteBusy = errors.New("hub: a write is already in progress")

// TryWriteJSON writes only if the connection is free right now, and gives up
// after deadline. A busy or slow socket loses this frame and nothing else: the
// caller never waits for one member.
//
// This is the chat path. It does not replace WriteJSON, which everything that
// must not be dropped still uses.
func (s *SafeConn) TryWriteJSON(v interface{}, deadline time.Duration) error {
	if !s.mu.TryLock() {
		return ErrWriteBusy
	}
	defer s.mu.Unlock()
	_ = s.conn.SetWriteDeadline(time.Now().Add(deadline))
	return s.conn.WriteJSON(v)
}

// chatQueueSize bounds the per-connection chat backlog. When it is full the
// oldest chat message is dropped, so one slow reader cannot grow memory without
// bound or delay the writer. Playback frames never use this queue.
const chatQueueSize = 32

// SafeConn wraps *websocket.Conn with a mutex to prevent concurrent write panic.
//
// Each connection owns one chat writer goroutine. EnqueueChat only appends to a
// bounded queue; the goroutine drains it through WriteJSON, the ordinary write
// path. The goroutine starts with the connection and stops when it is detached.
type SafeConn struct {
	mu   sync.Mutex
	conn *websocket.Conn

	chatMu     sync.Mutex
	chatQueue  []interface{}
	chatSignal chan struct{}
	stop       chan struct{}
	stopOnce   sync.Once
	stopped    chan struct{}
}

func NewSafeConn(conn *websocket.Conn) *SafeConn {
	s := &SafeConn{
		conn:       conn,
		chatSignal: make(chan struct{}, 1),
		stop:       make(chan struct{}),
		stopped:    make(chan struct{}),
	}
	go s.chatWriter()
	return s
}

func (s *SafeConn) WriteJSON(v interface{}) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	_ = s.conn.SetWriteDeadline(time.Now().Add(5 * time.Second))
	return s.conn.WriteJSON(v)
}

// EnqueueChat queues one chat frame without waiting for the socket. A full
// queue drops its oldest message, never a newer one.
func (s *SafeConn) EnqueueChat(v interface{}) {
	s.chatMu.Lock()
	if len(s.chatQueue) >= chatQueueSize {
		s.chatQueue = s.chatQueue[1:]
	}
	s.chatQueue = append(s.chatQueue, v)
	s.chatMu.Unlock()

	select {
	case s.chatSignal <- struct{}{}:
	default:
	}
}

func (s *SafeConn) chatWriter() {
	defer close(s.stopped)
	for {
		select {
		case <-s.stop:
			return
		case <-s.chatSignal:
		}
		for {
			s.chatMu.Lock()
			if len(s.chatQueue) == 0 {
				s.chatMu.Unlock()
				break
			}
			frame := s.chatQueue[0]
			s.chatQueue = s.chatQueue[1:]
			s.chatMu.Unlock()
			_ = s.WriteJSON(frame)
		}
	}
}

// Stop ends the chat writer goroutine. It does not wait for a write in flight;
// closing the socket is what unblocks one.
func (s *SafeConn) Stop() {
	s.stopOnce.Do(func() { close(s.stop) })
}

// WaitStopped waits until the chat writer goroutine has returned. Tests use it
// to prove that a connection does not leak its goroutine.
func (s *SafeConn) WaitStopped() { <-s.stopped }

func (s *SafeConn) Close() error {
	s.mu.Lock()
	err := s.conn.Close()
	s.mu.Unlock()
	s.Stop()
	return err
}

// ClosePolicy sends a policy-violation close frame and closes the socket. It is
// used for abuse limits that end the connection rather than answer one frame.
func (s *SafeConn) ClosePolicy(message string) error {
	s.mu.Lock()
	_ = s.conn.WriteControl(websocket.CloseMessage,
		websocket.FormatCloseMessage(websocket.ClosePolicyViolation, message),
		time.Now().Add(time.Second))
	err := s.conn.Close()
	s.mu.Unlock()
	s.Stop()
	return err
}

// Hub coordinates active WebSocket connections across rooms.
type Hub struct {
	mu      sync.RWMutex
	sockets map[string]map[string]*SafeConn // code -> memberId -> SafeConn
}

func NewHub() *Hub {
	return &Hub{
		sockets: make(map[string]map[string]*SafeConn),
	}
}

func (h *Hub) Attach(code, memberId string, conn *websocket.Conn) *SafeConn {
	sc := NewSafeConn(conn)
	h.mu.Lock()
	room, ok := h.sockets[code]
	if !ok {
		room = make(map[string]*SafeConn)
		h.sockets[code] = room
	}
	prev := room[memberId]
	room[memberId] = sc
	h.mu.Unlock()

	// Close previous connection outside lock so it doesn't stall other parties
	if prev != nil && prev != sc {
		_ = prev.Close()
	}
	return sc
}

func (h *Hub) Detach(code, memberId string, sc *SafeConn) {
	h.mu.Lock()
	room, ok := h.sockets[code]
	removed := false
	if ok {
		if room[memberId] == sc {
			delete(room, memberId)
			removed = true
		}
		if len(room) == 0 {
			delete(h.sockets, code)
		}
	}
	h.mu.Unlock()

	// The chat writer goroutine belongs to this connection, so it ends with it.
	if removed {
		sc.Stop()
	}
}

func (h *Hub) DropParty(code string) {
	h.mu.Lock()
	room := h.sockets[code]
	delete(h.sockets, code)
	h.mu.Unlock()

	if room != nil {
		for _, sc := range room {
			_ = sc.Close()
		}
	}
}

func (h *Hub) MembersOnline(code string) []string {
	h.mu.RLock()
	defer h.mu.RUnlock()

	room := h.sockets[code]
	if room == nil {
		return nil
	}
	members := make([]string, 0, len(room))
	for mid := range room {
		members = append(members, mid)
	}
	return members
}

func (h *Hub) ActiveCodes() []string {
	h.mu.RLock()
	defer h.mu.RUnlock()

	codes := make([]string, 0, len(h.sockets))
	for c := range h.sockets {
		codes = append(codes, c)
	}
	return codes
}

// Targets copies the sockets of a party so the caller can write to them with no
// hub lock and no party lock held. Chat takes this copy under its own party lock
// and fans out after releasing it.
func (h *Hub) Targets(code string) []*SafeConn {
	h.mu.RLock()
	defer h.mu.RUnlock()

	room := h.sockets[code]
	if len(room) == 0 {
		return nil
	}
	targets := make([]*SafeConn, 0, len(room))
	for _, sc := range room {
		targets = append(targets, sc)
	}
	return targets
}

func (h *Hub) Send(code, memberId string, payload interface{}) {
	h.mu.RLock()
	room := h.sockets[code]
	var target *SafeConn
	if room != nil {
		target = room[memberId]
	}
	h.mu.RUnlock()

	if target != nil {
		_ = target.WriteJSON(payload)
	}
}

func (h *Hub) CloseMember(code, memberId string) {
	h.mu.RLock()
	room := h.sockets[code]
	var target *SafeConn
	if room != nil {
		target = room[memberId]
	}
	h.mu.RUnlock()
	if target != nil {
		_ = target.Close()
	}
}

func (h *Hub) Broadcast(code string, payload interface{}, skipMemberId string) {
	h.mu.RLock()
	room := h.sockets[code]
	if room == nil || len(room) == 0 {
		h.mu.RUnlock()
		return
	}
	targets := make([]*SafeConn, 0, len(room))
	for mid, sc := range room {
		if mid != skipMemberId {
			targets = append(targets, sc)
		}
	}
	h.mu.RUnlock()

	// Concurrently write to all targets so one slow mobile network does not delay others
	var wg sync.WaitGroup
	for _, sc := range targets {
		wg.Add(1)
		go func(conn *SafeConn) {
			defer wg.Done()
			_ = conn.WriteJSON(payload)
		}(sc)
	}
	wg.Wait()
}
