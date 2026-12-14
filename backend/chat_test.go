package main

import (
	"bytes"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"
	"time"

	"github.com/gorilla/websocket"

	"github.com/KabirSinghBhatia/BitChord/backend/config"
	"github.com/KabirSinghBhatia/BitChord/backend/hub"
	"github.com/KabirSinghBhatia/BitChord/backend/party"
	"github.com/KabirSinghBhatia/BitChord/backend/protocol"
)

// The chat scenarios follow docs/protocol-vectors of the reference engine
// (listen-hub commit 9c5bbba): 23 basic, 24 validation, 26 disabled, 27 late
// joiner, 28 disconnected member, 29 encrypted basic, 30 encrypted validation.
// One deliberate difference: the reference limits chat with a sliding window
// (chat_rate_count per chat_rate_window_ms), BitChord with the token bucket this
// task specifies (JAM_CHAT_BURST, JAM_CHAT_REFILL_PER_SEC). The frames, the
// error codes and the messages are the reference ones.

// configureChat turns chat on for one test and restores every setting after it,
// so the other tests in this package keep running against the default (off).
func configureChat(t *testing.T, burst, refill int) {
	t.Helper()
	// A previous test's socket handler may still be reading these settings, so
	// wait until every socket it opened has detached before changing them.
	waitForNoSockets(t)

	prevEnabled, prevText, prevCt := config.ChatEnabled, config.ChatMaxText, config.ChatMaxCiphertextBytes
	prevBurst, prevRefill := config.ChatBurst, config.ChatRefillPerSec
	prevFrame, prevControl := config.FrameRatePerSecond, config.ControlRatePerSecond

	config.ChatEnabled = true
	config.ChatMaxText = 500
	config.ChatMaxCiphertextBytes = 2048
	config.ChatBurst = burst
	config.ChatRefillPerSec = refill

	t.Cleanup(func() {
		config.ChatEnabled = prevEnabled
		config.ChatMaxText = prevText
		config.ChatMaxCiphertextBytes = prevCt
		config.ChatBurst = prevBurst
		config.ChatRefillPerSec = prevRefill
		config.FrameRatePerSecond = prevFrame
		config.ControlRatePerSecond = prevControl
	})
}

// waitForNoSockets waits until no party holds a socket, which is when no socket
// handler from an earlier test can still read the settings configureChat sets.
func waitForNoSockets(t *testing.T) {
	t.Helper()
	deadline := time.Now().Add(3 * time.Second)
	for time.Now().Before(deadline) {
		if len(hubInst.ActiveCodes()) == 0 {
			return
		}
		time.Sleep(5 * time.Millisecond)
	}
}

// setupChatServer is setupTestServer with the party-creation allowance raised,
// because one chat test needs several parties from the same address.
func setupChatServer(t *testing.T) *httptest.Server {
	t.Helper()
	ts := setupTestServer()
	createLimiter = newIPRateLimiter(time.Minute, 100, config.RateLimitMaxEntries)
	return ts
}

type chatPeer struct {
	conn   *websocket.Conn
	member string
}

func (p chatPeer) close() { _ = p.conn.Close() }

// createChatParty creates a party with the given chat mode and connects its
// host. It returns the code, the host token and the connected host.
func createChatParty(t *testing.T, ts *httptest.Server, chatMode string) (string, string, chatPeer, map[string]interface{}) {
	t.Helper()
	body := map[string]interface{}{
		"userId": "u_alice", "deviceId": "d_alice", "displayName": "Alice",
	}
	if chatMode != "" {
		body["chatMode"] = chatMode
	}
	b, _ := json.Marshal(body)
	res, err := http.Post(ts.URL+"/api/parties", "application/json", bytes.NewReader(b))
	if err != nil {
		t.Fatalf("create party: %v", err)
	}
	var created map[string]interface{}
	_ = json.NewDecoder(res.Body).Decode(&created)
	if res.StatusCode != http.StatusCreated {
		t.Fatalf("create party: status %d, body %v", res.StatusCode, created)
	}
	code, _ := created["code"].(string)
	token, _ := created["token"].(string)
	peer, welcome := connectPeer(t, ts, code, token)
	return code, token, peer, welcome
}

// joinChatParty joins an existing party and connects the new device.
func joinChatParty(t *testing.T, ts *httptest.Server, code, device, name string) (chatPeer, map[string]interface{}) {
	t.Helper()
	body, _ := json.Marshal(map[string]string{"userId": "u_" + device, "deviceId": device, "displayName": name})
	res, err := http.Post(fmt.Sprintf("%s/api/parties/%s/join", ts.URL, code), "application/json", bytes.NewReader(body))
	if err != nil {
		t.Fatalf("join %s: %v", name, err)
	}
	var joined map[string]interface{}
	_ = json.NewDecoder(res.Body).Decode(&joined)
	if res.StatusCode != http.StatusOK {
		t.Fatalf("join %s: status %d, body %v", name, res.StatusCode, joined)
	}
	token, _ := joined["token"].(string)
	return connectPeer(t, ts, code, token)
}

func connectPeer(t *testing.T, ts *httptest.Server, code, token string) (chatPeer, map[string]interface{}) {
	t.Helper()
	u, _ := url.Parse(ts.URL)
	u.Scheme = "ws"
	u.Path = "/ws/parties/" + code
	headers := http.Header{}
	headers.Set("Authorization", "Bearer "+token)
	conn, _, err := websocket.DefaultDialer.Dial(u.String(), headers)
	if err != nil {
		t.Fatalf("dial party socket: %v", err)
	}
	welcome, err := readFrame(t, conn, 2*time.Second)
	if err != nil || welcome["type"] != protocol.FrameWelcome {
		t.Fatalf("expected a welcome frame, got %v (%v)", welcome["type"], err)
	}
	you, _ := welcome["you"].(map[string]interface{})
	id, _ := you["memberId"].(string)
	return chatPeer{conn: conn, member: id}, welcome
}

func readFrame(t *testing.T, conn *websocket.Conn, within time.Duration) (map[string]interface{}, error) {
	t.Helper()
	_ = conn.SetReadDeadline(time.Now().Add(within))
	var frame map[string]interface{}
	err := conn.ReadJSON(&frame)
	return frame, err
}

// expectFrameType reads until one frame of the wanted type arrives, skipping the
// membership and state frames another handler may have sent.
func expectFrameType(t *testing.T, conn *websocket.Conn, want string, within time.Duration) map[string]interface{} {
	t.Helper()
	deadline := time.Now().Add(within)
	var seen []interface{}
	for time.Now().Before(deadline) {
		frame, err := readFrame(t, conn, time.Until(deadline))
		if err != nil {
			t.Fatalf("waiting for %q: no frame (saw %v, last error %v)", want, seen, err)
		}
		if frame["type"] == want {
			return frame
		}
		seen = append(seen, frame["type"])
	}
	t.Fatalf("waiting for %q: only saw %v", want, seen)
	return nil
}

// expectNoChat reads for a while and fails if a chat or an error frame arrives.
// Membership frames still travelling from a join are fine.
func expectNoChat(t *testing.T, peer chatPeer, within time.Duration) {
	t.Helper()
	deadline := time.Now().Add(within)
	for {
		remaining := time.Until(deadline)
		if remaining <= 0 {
			return
		}
		frame, err := readFrame(t, peer.conn, remaining)
		if err != nil {
			return
		}
		switch frame["type"] {
		case protocol.FrameChat, protocol.FrameError:
			t.Fatalf("expected no chat frame, got %v", frame)
		}
	}
}

func sendChat(t *testing.T, peer chatPeer, frame map[string]interface{}) {
	t.Helper()
	if err := peer.conn.WriteJSON(frame); err != nil {
		t.Fatalf("send chat: %v", err)
	}
}

func expectChatError(t *testing.T, peer chatPeer, code, message string) {
	t.Helper()
	frame := expectFrameType(t, peer.conn, protocol.FrameError, 2*time.Second)
	if frame["error"] != code {
		t.Fatalf("expected error %q, got %v", code, frame)
	}
	if message != "" && frame["message"] != message {
		t.Fatalf("expected message %q, got %v", message, frame["message"])
	}
}

// expectChat reads one chat frame and checks the sender fields every chat frame
// carries: who sent it, the server clock and the party counter.
func expectChat(t *testing.T, peer chatPeer, want chatPeer) map[string]interface{} {
	t.Helper()
	frame := expectFrameType(t, peer.conn, protocol.FrameChat, 2*time.Second)
	if frame["memberId"] != want.member {
		t.Fatalf("expected sender %q, got %v", want.member, frame["memberId"])
	}
	if frame["displayName"] != "Alice" {
		t.Fatalf("expected the sender name, got %v", frame["displayName"])
	}
	if _, ok := frame["atMs"].(float64); !ok {
		t.Fatalf("expected a numeric atMs, got %v", frame["atMs"])
	}
	if _, ok := frame["n"].(float64); !ok {
		t.Fatalf("expected a numeric n, got %v", frame["n"])
	}
	return frame
}

func rawCiphertext(n int) string {
	return base64.RawURLEncoding.EncodeToString(bytes.Repeat([]byte{7}, n))
}

// Vector 23: a message reaches every connected member once, with no sequence
// change and no activity frame.
func TestChatVector23BasicRelay(t *testing.T) {
	configureChat(t, 5, 1)
	ts := setupChatServer(t)
	defer ts.Close()

	code, _, alice, welcome := createChatParty(t, ts, "plain")
	defer alice.close()

	features, ok := welcome["features"].([]interface{})
	if !ok || len(features) != 2 || features[0] != protocol.FeatureChat || features[1] != protocol.FeatureChatE2EE {
		t.Fatalf(`expected "features":["chat","chat-e2ee"], got %v`, welcome["features"])
	}
	partyWire, _ := welcome["party"].(map[string]interface{})
	if partyWire["chatMode"] != party.ChatModePlain {
		t.Fatalf("expected the snapshot to carry chatMode plain, got %v", partyWire["chatMode"])
	}

	bob, _ := joinChatParty(t, ts, code, "d_bob", "Bob")
	defer bob.close()

	sendChat(t, alice, map[string]interface{}{"type": "chat", "text": "Hello everyone"})

	for _, peer := range []chatPeer{alice, bob} {
		frame := expectChat(t, peer, alice)
		if frame["text"] != "Hello everyone" {
			t.Fatalf("expected the cleaned text, got %v", frame["text"])
		}
		if frame["n"] != float64(1) {
			t.Fatalf("expected the first party counter, got %v", frame["n"])
		}
	}
	expectNoChat(t, alice, 250*time.Millisecond)
	expectNoChat(t, bob, 100*time.Millisecond)
}

// Vector 24: trim, strip control characters except the newline, then the size
// cap, and every rejection is an error frame to the sender only.
func TestChatVector24Validation(t *testing.T) {
	configureChat(t, 100, 0)
	config.ChatMaxText = 5
	ts := setupChatServer(t)
	defer ts.Close()

	_, _, alice, _ := createChatParty(t, ts, "plain")
	defer alice.close()

	sendChat(t, alice, map[string]interface{}{"type": "chat", "text": "   "})
	expectChatError(t, alice, "chat_empty", "Message is empty.")

	sendChat(t, alice, map[string]interface{}{"type": "chat", "text": "\u0009 \u0009"})
	expectChatError(t, alice, "chat_empty", "Message is empty.")

	sendChat(t, alice, map[string]interface{}{"type": "chat", "text": "abcdef"})
	expectChatError(t, alice, "chat_too_long", "Message is too long.")

	sendChat(t, alice, map[string]interface{}{"type": "chat", "text": "abcde"})
	if frame := expectChat(t, alice, alice); frame["text"] != "abcde" {
		t.Fatalf("expected the 5 code point message to pass, got %v", frame["text"])
	}

	sendChat(t, alice, map[string]interface{}{"type": "chat", "text": " a\u0000b\u0007c "})
	if frame := expectChat(t, alice, alice); frame["text"] != "abc" {
		t.Fatalf("expected control characters stripped, got %q", frame["text"])
	}

	sendChat(t, alice, map[string]interface{}{"type": "chat", "text": "a\u000Ab"})
	if frame := expectChat(t, alice, alice); frame["text"] != "a\nb" {
		t.Fatalf("expected the newline kept, got %q", frame["text"])
	}
}

// Vector 26: with chat disabled the welcome frame has no features key and a
// chat frame is ignored like an unknown type.
func TestChatVector26Disabled(t *testing.T) {
	// Chat off is the default; the body still asks for a mode and it must be
	// ignored rather than refused.
	ts := setupChatServer(t)
	defer ts.Close()

	code, token, alice, welcome := createChatParty(t, ts, "e2ee")
	defer alice.close()

	if _, present := welcome["features"]; present {
		t.Fatalf("expected no features key while chat is disabled, got %v", welcome["features"])
	}
	partyWire, _ := welcome["party"].(map[string]interface{})
	if _, present := partyWire["chatMode"]; present {
		t.Fatalf("expected no chatMode in the snapshot while chat is disabled, got %v", partyWire["chatMode"])
	}

	// A snapshot taken over REST has no chat fields either.
	req, _ := http.NewRequest(http.MethodGet, fmt.Sprintf("%s/api/parties/%s", ts.URL, code), nil)
	req.Header.Set("Authorization", "Bearer "+token)
	res, err := http.DefaultClient.Do(req)
	if err != nil || res.StatusCode != http.StatusOK {
		t.Fatalf("snapshot: %v", err)
	}
	var snapshot map[string]interface{}
	_ = json.NewDecoder(res.Body).Decode(&snapshot)
	if _, present := snapshot["chatMode"]; present {
		t.Fatalf("expected no chatMode in a REST snapshot, got %v", snapshot["chatMode"])
	}

	// The socket is untouched: a ping still answers.
	if err := alice.conn.WriteJSON(map[string]interface{}{"type": protocol.FramePing, "clientMs": 7}); err != nil {
		t.Fatalf("ping: %v", err)
	}
	if frame := expectFrameType(t, alice.conn, protocol.FramePong, 2*time.Second); frame["clientMs"] != float64(7) {
		t.Fatalf("expected the echoed ping, got %v", frame)
	}

	// And a chat frame is ignored like an unknown type: no reply, no message.
	sendChat(t, alice, map[string]interface{}{"type": "chat", "text": "hello"})
	expectNoChat(t, alice, 300*time.Millisecond)
}

// Vector 27: chat is not stored, so a late joiner receives only what comes after
// its socket connected.
func TestChatVector27LateJoiner(t *testing.T) {
	configureChat(t, 5, 1)
	ts := setupChatServer(t)
	defer ts.Close()

	code, _, alice, _ := createChatParty(t, ts, "plain")
	defer alice.close()
	bob, _ := joinChatParty(t, ts, code, "d_bob", "Bob")
	defer bob.close()

	sendChat(t, alice, map[string]interface{}{"type": "chat", "text": "first message"})
	expectChat(t, alice, alice)
	expectChat(t, bob, alice)

	carol, _ := joinChatParty(t, ts, code, "d_carol", "Carol")
	defer carol.close()

	// Carol's first chat frame must be the one sent after her socket connected:
	// there is no history to replay.
	sendChat(t, alice, map[string]interface{}{"type": "chat", "text": "second message"})
	frame := expectChat(t, carol, alice)
	if frame["text"] != "second message" || frame["n"] != float64(2) {
		t.Fatalf("expected only the message sent after the join, got %v", frame)
	}
}

// Vector 28: a member with no socket receives nothing, and the party keeps
// relaying chat for everyone else.
func TestChatVector28DisconnectedMember(t *testing.T) {
	configureChat(t, 5, 1)
	ts := setupChatServer(t)
	defer ts.Close()

	code, _, alice, _ := createChatParty(t, ts, "plain")
	defer alice.close()
	bob, _ := joinChatParty(t, ts, code, "d_bob", "Bob")
	bob.close()
	time.Sleep(100 * time.Millisecond)

	sendChat(t, alice, map[string]interface{}{"type": "chat", "text": "Still here"})
	if frame := expectChat(t, alice, alice); frame["text"] != "Still here" {
		t.Fatalf("expected the message back for the sender, got %v", frame)
	}
	expectNoChat(t, alice, 250*time.Millisecond)
}

// Vector 29: encrypted chat reaches every member unchanged, and the snapshot
// holds neither the nonce nor the ciphertext.
func TestChatVector29EncryptedRelay(t *testing.T) {
	configureChat(t, 5, 1)
	ts := setupChatServer(t)
	defer ts.Close()

	const nonce = "AAECAwQFBgcICQoL"
	ct := rawCiphertext(64)

	code, token, alice, _ := createChatParty(t, ts, "e2ee")
	defer alice.close()
	bob, _ := joinChatParty(t, ts, code, "d_bob", "Bob")
	defer bob.close()

	sendChat(t, alice, map[string]interface{}{"type": "chat", "enc": 1, "nonce": nonce, "ct": ct})

	for _, peer := range []chatPeer{alice, bob} {
		frame := expectChat(t, peer, alice)
		if frame["enc"] != float64(1) || frame["nonce"] != nonce || frame["ct"] != ct {
			t.Fatalf("expected the ciphertext relayed unchanged, got %v", frame)
		}
		if _, present := frame["text"]; present {
			t.Fatalf("expected no text field on an encrypted frame, got %v", frame["text"])
		}
	}

	req, _ := http.NewRequest(http.MethodGet, fmt.Sprintf("%s/api/parties/%s", ts.URL, code), nil)
	req.Header.Set("Authorization", "Bearer "+token)
	res, err := http.DefaultClient.Do(req)
	if err != nil || res.StatusCode != http.StatusOK {
		t.Fatalf("snapshot: %v", err)
	}
	var body bytes.Buffer
	_, _ = body.ReadFrom(res.Body)
	if strings.Contains(body.String(), ct) || strings.Contains(body.String(), nonce) {
		t.Fatalf("the snapshot must not hold chat ciphertext")
	}
}

// Vector 30: strict base64url, a 12-byte nonce, more than 16 bytes of
// ciphertext and no more than the configured maximum.
func TestChatVector30EncryptedValidation(t *testing.T) {
	configureChat(t, 100, 0)
	config.ChatMaxCiphertextBytes = 64
	ts := setupChatServer(t)
	defer ts.Close()

	_, _, alice, _ := createChatParty(t, ts, "e2ee")
	defer alice.close()

	const nonce = "AAECAwQFBgcICQoL"
	cases := []struct {
		name    string
		frame   map[string]interface{}
		errCode string
		message string
	}{
		{"outside base64url", map[string]interface{}{"enc": 1, "nonce": nonce, "ct": "not+base64/url"}, "chat_invalid", "Encrypted chat frame is invalid."},
		{"padded nonce", map[string]interface{}{"enc": 1, "nonce": "AAECAwQFBgcICQoLDA==", "ct": rawCiphertext(17)}, "chat_invalid", "Encrypted chat frame is invalid."},
		{"short nonce", map[string]interface{}{"enc": 1, "nonce": "AAECAwQFBgcICQo", "ct": rawCiphertext(17)}, "chat_invalid", "Encrypted chat frame is invalid."},
		{"long nonce", map[string]interface{}{"enc": 1, "nonce": "AAECAwQFBgcICQoLDA", "ct": rawCiphertext(17)}, "chat_invalid", "Encrypted chat frame is invalid."},
		{"wrong enc version", map[string]interface{}{"enc": 2, "nonce": nonce, "ct": rawCiphertext(17)}, "chat_invalid", "Encrypted chat frame is invalid."},
		{"enc as a string", map[string]interface{}{"enc": "1", "nonce": nonce, "ct": rawCiphertext(17)}, "chat_invalid", "Encrypted chat frame is invalid."},
		{"tag only", map[string]interface{}{"enc": 1, "nonce": nonce, "ct": rawCiphertext(16)}, "chat_empty", "Message is empty."},
		{"over the cap", map[string]interface{}{"enc": 1, "nonce": nonce, "ct": rawCiphertext(65)}, "chat_too_long", "Message is too long."},
	}
	for _, c := range cases {
		frame := map[string]interface{}{"type": "chat"}
		for k, v := range c.frame {
			frame[k] = v
		}
		sendChat(t, alice, frame)
		expectChatError(t, alice, c.errCode, c.message)
	}

	// Exactly the cap is accepted.
	sendChat(t, alice, map[string]interface{}{"type": "chat", "enc": 1, "nonce": nonce, "ct": rawCiphertext(64)})
	if frame := expectChat(t, alice, alice); frame["ct"] != rawCiphertext(64) {
		t.Fatalf("expected the frame at the cap to pass, got %v", frame["ct"])
	}
}

// The party's chat kind is fixed at creation, so the other kind is refused
// (chat_mode_mismatch) instead of being treated as a plain or encrypted message.
func TestChatModeMismatch(t *testing.T) {
	configureChat(t, 10, 1)
	ts := setupChatServer(t)
	defer ts.Close()

	plainCode, _, plainHost, _ := createChatParty(t, ts, "plain")
	defer plainHost.close()

	sendChat(t, plainHost, map[string]interface{}{"type": "chat", "enc": 1, "nonce": "AAECAwQFBgcICQoL", "ct": rawCiphertext(32)})
	expectChatError(t, plainHost, "chat_mode_mismatch", "This party uses plain chat.")

	// A party created without a mode gets plain chat, not "none".
	defaultCode, _, defaultHost, welcome := createChatParty(t, ts, "")
	defer defaultHost.close()
	if defaultCode == plainCode {
		t.Fatalf("expected two parties")
	}
	partyWire, _ := welcome["party"].(map[string]interface{})
	if partyWire["chatMode"] != party.ChatModePlain {
		t.Fatalf("expected plain chat by default, got %v", partyWire["chatMode"])
	}

	e2eeCode, _, e2eeHost, _ := createChatParty(t, ts, "e2ee")
	defer e2eeHost.close()
	if e2eeCode == "" || e2eeCode == plainCode {
		t.Fatalf("expected a third party")
	}
	sendChat(t, e2eeHost, map[string]interface{}{"type": "chat", "text": "plain text in an encrypted party"})
	expectChatError(t, e2eeHost, "chat_mode_mismatch", "This party uses encrypted chat.")

	// A mode the server does not know is refused at creation.
	body, _ := json.Marshal(map[string]string{"userId": "u1", "deviceId": "d1", "displayName": "Alice", "chatMode": "rot13"})
	res, err := http.Post(ts.URL+"/api/parties", "application/json", bytes.NewReader(body))
	if err != nil {
		t.Fatalf("create with a bad chat mode: %v", err)
	}
	if res.StatusCode != http.StatusUnprocessableEntity {
		t.Fatalf("expected 422 for an unknown chat mode, got %d", res.StatusCode)
	}
}

// The chat bucket refills, and a rejected message is never charged.
func TestChatLimiterRefills(t *testing.T) {
	configureChat(t, 2, 1)
	ts := setupChatServer(t)
	defer ts.Close()

	_, _, alice, _ := createChatParty(t, ts, "plain")
	defer alice.close()

	sendChat(t, alice, map[string]interface{}{"type": "chat", "text": "one"})
	expectChat(t, alice, alice)
	sendChat(t, alice, map[string]interface{}{"type": "chat", "text": "two"})
	expectChat(t, alice, alice)

	sendChat(t, alice, map[string]interface{}{"type": "chat", "text": "three"})
	expectChatError(t, alice, "chat_rate_limited", "Too many chat messages at once.")

	// One second of refill at one per second is one more message; the two
	// rejections above were never counted.
	time.Sleep(1100 * time.Millisecond)
	sendChat(t, alice, map[string]interface{}{"type": "chat", "text": "four"})
	if frame := expectChat(t, alice, alice); frame["n"] != float64(3) {
		t.Fatalf("expected the third accepted message, got %v", frame["n"])
	}
	sendChat(t, alice, map[string]interface{}{"type": "chat", "text": "five"})
	expectChatError(t, alice, "chat_rate_limited", "Too many chat messages at once.")
}

// A chat flood spends only the chat bucket: the per-member frame budget and the
// control budget still answer a ping and a control.
func TestChatFloodDoesNotSpendSyncBudgets(t *testing.T) {
	configureChat(t, 1000, 0)
	// Deliberately tiny sync budgets: if a chat frame spent one, the next ping
	// or control would come back rate_limited.
	config.FrameRatePerSecond = 3
	config.ControlRatePerSecond = 3
	ts := setupChatServer(t)
	defer ts.Close()

	_, _, alice, _ := createChatParty(t, ts, "plain")
	defer alice.close()

	for i := 0; i < 20; i++ {
		sendChat(t, alice, map[string]interface{}{"type": "chat", "text": "flood"})
		frame := expectFrameType(t, alice.conn, protocol.FrameChat, 2*time.Second)
		if frame["type"] == protocol.FrameError {
			t.Fatalf("a chat frame was answered with %v", frame)
		}
	}

	if err := alice.conn.WriteJSON(map[string]interface{}{"type": protocol.FramePing, "clientMs": 42}); err != nil {
		t.Fatalf("ping: %v", err)
	}
	frame := expectFrameType(t, alice.conn, protocol.FramePong, 2*time.Second)
	if frame["clientMs"] != float64(42) {
		t.Fatalf("expected the pong, got %v", frame)
	}

	sendSync := map[string]interface{}{"type": protocol.FrameSync}
	if err := alice.conn.WriteJSON(sendSync); err != nil {
		t.Fatalf("sync: %v", err)
	}
	if frame := expectFrameType(t, alice.conn, protocol.FrameState, 2*time.Second); frame["type"] != protocol.FrameState {
		t.Fatalf("expected a state frame after the flood, got %v", frame)
	}
}

// A socket that is already busy loses the chat frame at once: chat never queues
// behind a write it cannot have.
func TestChatFanOutDropsBusySocket(t *testing.T) {
	serverConns := make(chan *websocket.Conn, 2)
	upgrader := websocket.Upgrader{CheckOrigin: func(*http.Request) bool { return true }}
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		conn, err := upgrader.Upgrade(w, r, nil)
		if err != nil {
			return
		}
		serverConns <- conn
		<-r.Context().Done()
	}))
	defer srv.Close()

	url := "ws" + strings.TrimPrefix(srv.URL, "http")
	client, _, err := websocket.DefaultDialer.Dial(url, nil)
	if err != nil {
		t.Fatalf("dial: %v", err)
	}
	defer client.Close()
	sc := hub.NewSafeConn(<-serverConns)

	// A write that stalls holds the connection's mutex: the socket is busy.
	go func() { _ = sc.WriteJSON(strings.Repeat("x", 8<<20)) }()
	time.Sleep(150 * time.Millisecond)

	start := time.Now()
	chatFanOut([]*hub.SafeConn{sc}, chatFrameFor("m1", "Alice", chatPayload{text: "hi"}, 1, 0))
	took := time.Since(start)

	if took > 100*time.Millisecond {
		t.Fatalf("chat waited %v for a busy socket, want a drop", took)
	}
	if err := sc.TryWriteJSON("x", 500*time.Millisecond); err != hub.ErrWriteBusy {
		t.Fatalf("expected ErrWriteBusy from a busy socket, got %v", err)
	}
}

// The party lock is free while chat is being written, which is what keeps a
// state frame from waiting behind a chat fan-out.
func TestChatNeverHoldsPartyLockWhileSending(t *testing.T) {
	configureChat(t, 5, 1)

	upgrader := websocket.Upgrader{CheckOrigin: func(*http.Request) bool { return true }}
	serverConns := make(chan *websocket.Conn, 4)
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		conn, err := upgrader.Upgrade(w, r, nil)
		if err != nil {
			return
		}
		serverConns <- conn
		<-r.Context().Done()
	}))
	defer srv.Close()

	url := "ws" + strings.TrimPrefix(srv.URL, "http")
	stalledClient, _, err := websocket.DefaultDialer.Dial(url, nil)
	if err != nil {
		t.Fatalf("dial stalled member: %v", err)
	}
	defer stalledClient.Close()
	stalledServerConn := <-serverConns

	senderClient, _, err := websocket.DefaultDialer.Dial(url, nil)
	if err != nil {
		t.Fatalf("dial sender: %v", err)
	}
	defer senderClient.Close()
	sender := hub.NewSafeConn(<-serverConns)

	p := party.NewPartyWithChatMode("CHATAA", 5, party.ChatModePlain)
	senderMember, err := p.Join("u_alice", "d_alice", "Alice", nil, "")
	if err != nil {
		t.Fatalf("join: %v", err)
	}
	stalledMember, err := p.Join("u_bob", "d_bob", "Bob", nil, "")
	if err != nil {
		t.Fatalf("join: %v", err)
	}
	hubInst.Attach(p.Code, stalledMember.MemberId, stalledServerConn)
	defer hubInst.DropParty(p.Code)

	// Make the other member's socket busy, then relay one chat frame through the
	// real handler. The hub's own SafeConn holds the write lock.
	targets := hubInst.Targets(p.Code)
	if len(targets) != 1 {
		t.Fatalf("expected one attached socket, got %d", len(targets))
	}
	go func() { _ = targets[0].WriteJSON(strings.Repeat("x", 8<<20)) }()
	time.Sleep(150 * time.Millisecond)

	relayed := make(chan struct{})
	go func() {
		handleChatFrame(p, senderMember, sender, map[string]interface{}{"type": "chat", "text": "hello"})
		close(relayed)
	}()

	time.Sleep(50 * time.Millisecond)
	start := time.Now()
	p.Lock()
	wait := time.Since(start)
	p.Unlock()
	if wait > 100*time.Millisecond {
		t.Fatalf("the party lock was held for %v by a chat fan-out", wait)
	}

	select {
	case <-relayed:
	case <-time.After(2 * time.Second):
		t.Fatal("the chat handler did not return")
	}
}
