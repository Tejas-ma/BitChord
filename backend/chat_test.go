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
// (listen-hub commit 9c5bbba): 23 basic, 24 validation, 25 rate limit, 26
// disabled, 27 late joiner, 28 disconnected member, 29 encrypted basic, 30
// encrypted validation, 31 encrypted rate limit, 32 plaintext refused, 33
// encrypted disabled.
//
// One deliberate difference: the reference limits chat with a sliding window
// (chat_rate_count per chat_rate_window_ms), BitChord with a token bucket
// (JAM_CHAT_BURST, JAM_CHAT_REFILL_PER_SEC). The frames, the error codes and the
// messages are the reference ones.

// configureChat turns chat on for one test and restores every setting after it,
// so the other tests in this package keep running against the default (off).
func configureChat(t *testing.T, burst int, refill float64) {
	t.Helper()
	waitForNoSockets(t)

	prevEnabled, prevE2EE, prevPlain := config.ChatEnabled, config.ChatE2EEEnabled, config.ChatPlaintextAllowed
	prevText, prevCt := config.ChatMaxText, config.ChatMaxCiphertextBytes
	prevBurst, prevRefill := config.ChatBurst, config.ChatRefillPerSec
	prevFrame, prevControl := config.FrameRatePerSecond, config.ControlRatePerSecond

	config.ChatEnabled = true
	config.ChatE2EEEnabled = true
	config.ChatPlaintextAllowed = true
	config.ChatMaxText = 300
	config.ChatMaxCiphertextBytes = 1280
	config.ChatBurst = burst
	config.ChatRefillPerSec = refill

	t.Cleanup(func() {
		config.ChatEnabled = prevEnabled
		config.ChatE2EEEnabled = prevE2EE
		config.ChatPlaintextAllowed = prevPlain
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

// createChatParty creates a party and connects its host. It returns the code,
// the host token and the connected host.
func createChatParty(t *testing.T, ts *httptest.Server) (string, string, chatPeer, map[string]interface{}) {
	t.Helper()
	body, _ := json.Marshal(map[string]string{
		"userId": "u_alice", "deviceId": "d_alice", "displayName": "Alice",
	})
	res, err := http.Post(ts.URL+"/api/parties", "application/json", bytes.NewReader(body))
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

// expectChatFrom reads one chat frame and checks the fields every chat frame
// carries: who sent it, the sender name, the server clock, and that no sequence
// number was added.
func expectChatFrom(t *testing.T, peer chatPeer, sender chatPeer, name string) map[string]interface{} {
	t.Helper()
	frame := expectFrameType(t, peer.conn, protocol.FrameChat, 2*time.Second)
	if frame["memberId"] != sender.member {
		t.Fatalf("expected sender %q, got %v", sender.member, frame["memberId"])
	}
	if frame["displayName"] != name {
		t.Fatalf("expected the sender name %q, got %v", name, frame["displayName"])
	}
	if _, ok := frame["atMs"].(float64); !ok {
		t.Fatalf("expected a numeric atMs, got %v", frame["atMs"])
	}
	if _, present := frame["n"]; present {
		t.Fatalf("expected no sequence number, got n=%v", frame["n"])
	}
	return frame
}

func expectChat(t *testing.T, peer chatPeer, sender chatPeer) map[string]interface{} {
	t.Helper()
	return expectChatFrom(t, peer, sender, "Alice")
}

func rawCiphertext(n int) string {
	return base64.RawURLEncoding.EncodeToString(bytes.Repeat([]byte{7}, n))
}

// testChatBasicParty creates a party with a connected host and one joiner.
func testChatBasicParty(t *testing.T) (chatPeer, chatPeer, map[string]interface{}) {
	t.Helper()
	ts := setupChatServer(t)
	t.Cleanup(ts.Close)
	code, _, alice, welcome := createChatParty(t, ts)
	bob, _ := joinChatParty(t, ts, code, "d_bob", "Bob")
	t.Cleanup(func() { alice.close(); bob.close() })
	return alice, bob, welcome
}

// Vector 23: a message reaches every connected member once, with no sequence
// number and no activity frame. Encrypted chat is off, so features is ["chat"].
func TestChatVector23BasicRelay(t *testing.T) {
	configureChat(t, 5, 1)
	config.ChatE2EEEnabled = false
	alice, bob, welcome := testChatBasicParty(t)

	features, ok := welcome["features"].([]interface{})
	if !ok || len(features) != 1 || features[0] != protocol.FeatureChat {
		t.Fatalf(`expected "features":["chat"], got %v`, welcome["features"])
	}

	sendChat(t, alice, map[string]interface{}{"type": "chat", "text": "Hello everyone"})
	for _, peer := range []chatPeer{alice, bob} {
		frame := expectChat(t, peer, alice)
		if frame["text"] != "Hello everyone" {
			t.Fatalf("expected the cleaned text, got %v", frame["text"])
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

	_, _, alice, _ := createChatParty(t, ts)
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

	// Bidirectional controls are removed too.
	sendChat(t, alice, map[string]interface{}{"type": "chat", "text": "a\u202Eb\u2066c"})
	if frame := expectChat(t, alice, alice); frame["text"] != "abc" {
		t.Fatalf("expected bidirectional controls stripped, got %q", frame["text"])
	}
}

// Vector 25: a rejected message never counts, so the next one passes once the
// bucket has refilled.
func TestChatVector25RateLimit(t *testing.T) {
	configureChat(t, 2, 1)
	ts := setupChatServer(t)
	defer ts.Close()

	_, _, alice, _ := createChatParty(t, ts)
	defer alice.close()

	sendChat(t, alice, map[string]interface{}{"type": "chat", "text": "one"})
	expectChat(t, alice, alice)
	sendChat(t, alice, map[string]interface{}{"type": "chat", "text": "two"})
	expectChat(t, alice, alice)

	sendChat(t, alice, map[string]interface{}{"type": "chat", "text": "three"})
	expectChatError(t, alice, "chat_rate_limited", "Too many chat messages at once.")

	// The two rejected frames did not take tokens; one second of refill gives
	// exactly one more message.
	time.Sleep(1100 * time.Millisecond)
	sendChat(t, alice, map[string]interface{}{"type": "chat", "text": "four"})
	if frame := expectChat(t, alice, alice); frame["text"] != "four" {
		t.Fatalf("expected the refilled message to pass, got %v", frame["text"])
	}
	sendChat(t, alice, map[string]interface{}{"type": "chat", "text": "five"})
	expectChatError(t, alice, "chat_rate_limited", "Too many chat messages at once.")
}

// Vector 26: with chat disabled the welcome frame has no features key and a
// chat frame is ignored like an unknown type. A chatMode field in the create
// request is accepted and ignored.
func TestChatVector26Disabled(t *testing.T) {
	ts := setupChatServer(t)
	defer ts.Close()

	body, _ := json.Marshal(map[string]string{
		"userId": "u_alice", "deviceId": "d_alice", "displayName": "Alice", "chatMode": "e2ee",
	})
	res, err := http.Post(ts.URL+"/api/parties", "application/json", bytes.NewReader(body))
	if err != nil {
		t.Fatalf("create: %v", err)
	}
	defer res.Body.Close()
	if res.StatusCode != http.StatusCreated {
		t.Fatalf("a chatMode field must be ignored, got status %d", res.StatusCode)
	}
	var created map[string]interface{}
	_ = json.NewDecoder(res.Body).Decode(&created)
	code, _ := created["code"].(string)
	token, _ := created["token"].(string)
	if partyWire, _ := created["party"].(map[string]interface{}); partyWire != nil {
		if _, present := partyWire["chatMode"]; present {
			t.Fatalf("expected no chatMode in the create response, got %v", partyWire["chatMode"])
		}
	}

	alice, welcome := connectPeer(t, ts, code, token)
	defer alice.close()

	if _, present := welcome["features"]; present {
		t.Fatalf("expected no features key while chat is disabled, got %v", welcome["features"])
	}

	// A snapshot taken over REST has no chat fields either.
	req, _ := http.NewRequest(http.MethodGet, fmt.Sprintf("%s/api/parties/%s", ts.URL, code), nil)
	req.Header.Set("Authorization", "Bearer "+token)
	res2, err := http.DefaultClient.Do(req)
	if err != nil || res2.StatusCode != http.StatusOK {
		t.Fatalf("snapshot: %v", err)
	}
	var snapshot map[string]interface{}
	_ = json.NewDecoder(res2.Body).Decode(&snapshot)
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

	code, _, alice, _ := createChatParty(t, ts)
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
	if frame["text"] != "second message" {
		t.Fatalf("expected only the message sent after the join, got %v", frame)
	}
}

// Vector 28: a member with no socket receives nothing, and the party keeps
// relaying chat for everyone else.
func TestChatVector28DisconnectedMember(t *testing.T) {
	configureChat(t, 5, 1)
	ts := setupChatServer(t)
	defer ts.Close()

	code, _, alice, _ := createChatParty(t, ts)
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
	ct := rawCiphertext(40)

	code, token, alice, welcome := createChatParty(t, ts)
	defer alice.close()
	bob, _ := joinChatParty(t, ts, code, "d_bob", "Bob")
	defer bob.close()

	features, _ := welcome["features"].([]interface{})
	if len(features) != 2 || features[0] != protocol.FeatureChat || features[1] != protocol.FeatureChatE2EE {
		t.Fatalf(`expected "features":["chat","chat-e2ee"], got %v`, welcome["features"])
	}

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

	_, _, alice, _ := createChatParty(t, ts)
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

// Vector 31: plaintext and encrypted frames share one bucket, and a rejected
// frame is never charged.
func TestChatVector31E2EERateLimit(t *testing.T) {
	configureChat(t, 2, 1)
	ts := setupChatServer(t)
	defer ts.Close()

	_, _, alice, _ := createChatParty(t, ts)
	defer alice.close()

	const nonce = "AAECAwQFBgcICQoL"
	sendChat(t, alice, map[string]interface{}{"type": "chat", "text": "plain one"})
	expectChat(t, alice, alice)
	sendChat(t, alice, map[string]interface{}{"type": "chat", "enc": 1, "nonce": nonce, "ct": rawCiphertext(17)})
	expectChat(t, alice, alice)

	sendChat(t, alice, map[string]interface{}{"type": "chat", "text": "plain three"})
	expectChatError(t, alice, "chat_rate_limited", "Too many chat messages at once.")

	time.Sleep(1100 * time.Millisecond)
	sendChat(t, alice, map[string]interface{}{"type": "chat", "enc": 1, "nonce": nonce, "ct": rawCiphertext(17)})
	expectChat(t, alice, alice)
}

// Vector 32: with plaintext not allowed, a plaintext frame gets its own error to
// the sender only, and encrypted chat keeps working.
func TestChatVector32PlaintextRefused(t *testing.T) {
	configureChat(t, 10, 1)
	config.ChatPlaintextAllowed = false
	ts := setupChatServer(t)
	defer ts.Close()

	code, _, alice, welcome := createChatParty(t, ts)
	defer alice.close()
	bob, _ := joinChatParty(t, ts, code, "d_bob", "Bob")
	defer bob.close()

	features, _ := welcome["features"].([]interface{})
	if len(features) != 2 {
		t.Fatalf("expected both chat features, got %v", welcome["features"])
	}

	sendChat(t, bob, map[string]interface{}{"type": "chat", "text": "hello"})
	expectChatError(t, bob, "chat_plaintext_refused", "This party only accepts encrypted messages.")

	// A's next chat frame must be the encrypted one. If the refused plaintext
	// leaked, A's first frame would be that text instead.
	const nonce = "AAECAwQFBgcICQoL"
	ct := rawCiphertext(17)
	sendChat(t, bob, map[string]interface{}{"type": "chat", "enc": 1, "nonce": nonce, "ct": ct})
	for _, peer := range []chatPeer{alice, bob} {
		frame := expectChatFrom(t, peer, bob, "Bob")
		if frame["enc"] != float64(1) || frame["nonce"] != nonce || frame["ct"] != ct {
			t.Fatalf("expected the encrypted frame to pass, got %v", frame)
		}
		if _, present := frame["text"]; present {
			t.Fatalf("expected no text on the encrypted frame, got %v", frame["text"])
		}
	}
}

// Vector 33: with encrypted chat disabled, features is ["chat"], an encrypted
// frame is ignored like an unknown type and spends no budget, and plaintext
// still works.
func TestChatVector33E2EEDisabled(t *testing.T) {
	configureChat(t, 5, 1)
	config.ChatE2EEEnabled = false
	ts := setupChatServer(t)
	defer ts.Close()

	_, _, alice, welcome := createChatParty(t, ts)
	defer alice.close()

	features, _ := welcome["features"].([]interface{})
	if len(features) != 1 || features[0] != protocol.FeatureChat {
		t.Fatalf(`expected "features":["chat"], got %v`, welcome["features"])
	}

	sendChat(t, alice, map[string]interface{}{"type": "chat", "enc": 1, "nonce": "AAECAwQFBgcICQoL", "ct": rawCiphertext(17)})

	// The ignored frame spent no token: plaintext still passes, and because the
	// next frame A sees is that plaintext, the encrypted one was not relayed.
	sendChat(t, alice, map[string]interface{}{"type": "chat", "text": "plain still works"})
	frame := expectChat(t, alice, alice)
	if frame["text"] != "plain still works" {
		t.Fatalf("expected plaintext to keep working, got %v", frame)
	}
	if _, present := frame["enc"]; present {
		t.Fatalf("the disabled encrypted frame must not be relayed, got %v", frame)
	}
}

// features is computed from the three settings: chat off hides the key; chat on
// lists "chat"; "chat-e2ee" is added only when encrypted chat is enabled. The
// plaintext switch does not change the list.
func TestChatFeaturesCombinations(t *testing.T) {
	cases := []struct {
		name    string
		enabled bool
		e2ee    bool
		plain   bool
		want    []string
		absent  bool
	}{
		{"disabled", false, true, true, nil, true},
		{"disabled with e2ee off", false, false, false, nil, true},
		{"chat only", true, false, true, []string{"chat"}, false},
		{"chat and e2ee", true, true, true, []string{"chat", "chat-e2ee"}, false},
		{"plaintext refused keeps both", true, true, false, []string{"chat", "chat-e2ee"}, false},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			waitForNoSockets(t)
			prevEnabled, prevE2EE, prevPlain := config.ChatEnabled, config.ChatE2EEEnabled, config.ChatPlaintextAllowed
			config.ChatEnabled, config.ChatE2EEEnabled, config.ChatPlaintextAllowed = c.enabled, c.e2ee, c.plain
			t.Cleanup(func() {
				config.ChatEnabled, config.ChatE2EEEnabled, config.ChatPlaintextAllowed = prevEnabled, prevE2EE, prevPlain
			})

			ts := setupChatServer(t)
			defer ts.Close()
			_, _, alice, welcome := createChatParty(t, ts)
			defer alice.close()

			raw, present := welcome["features"]
			if c.absent {
				if present {
					t.Fatalf("expected no features key, got %v", raw)
				}
				return
			}
			got, ok := raw.([]interface{})
			if !ok || len(got) != len(c.want) {
				t.Fatalf("expected features %v, got %v", c.want, raw)
			}
			for i, want := range c.want {
				if got[i] != want {
					t.Fatalf("expected features %v, got %v", c.want, raw)
				}
			}
		})
	}
}

// A chatMode field is unknown now: any value is accepted and nothing stores it.
func TestCreateRequestIgnoresChatMode(t *testing.T) {
	configureChat(t, 5, 1)
	ts := setupChatServer(t)
	defer ts.Close()

	for _, mode := range []string{"e2ee", "plain", "rot13"} {
		body, _ := json.Marshal(map[string]string{
			"userId": "u_" + mode, "deviceId": "d_" + mode, "displayName": "Alice", "chatMode": mode,
		})
		res, err := http.Post(ts.URL+"/api/parties", "application/json", bytes.NewReader(body))
		if err != nil {
			t.Fatalf("create with chatMode %q: %v", mode, err)
		}
		var created map[string]interface{}
		_ = json.NewDecoder(res.Body).Decode(&created)
		res.Body.Close()
		if res.StatusCode != http.StatusCreated {
			t.Fatalf("chatMode %q must be ignored, got status %d", mode, res.StatusCode)
		}
		if partyWire, _ := created["party"].(map[string]interface{}); partyWire != nil {
			if _, present := partyWire["chatMode"]; present {
				t.Fatalf("chatMode %q was stored in the snapshot", mode)
			}
		}
	}
}

// An unknown frame type is still ignored, and does not disturb the socket.
func TestUnknownFrameStillIgnored(t *testing.T) {
	configureChat(t, 5, 1)
	ts := setupChatServer(t)
	defer ts.Close()

	_, _, alice, _ := createChatParty(t, ts)
	defer alice.close()

	if err := alice.conn.WriteJSON(map[string]interface{}{"type": "nope"}); err != nil {
		t.Fatalf("send unknown frame: %v", err)
	}
	if err := alice.conn.WriteJSON(map[string]interface{}{"type": protocol.FramePing, "clientMs": 3}); err != nil {
		t.Fatalf("ping: %v", err)
	}
	// Only membership or state frames may pass before the pong. An answer to the
	// unknown type, such as an error, fails here.
	deadline := time.Now().Add(2 * time.Second)
	for time.Now().Before(deadline) {
		frame, err := readFrame(t, alice.conn, time.Until(deadline))
		if err != nil {
			t.Fatalf("expected a pong, got error %v", err)
		}
		switch frame["type"] {
		case protocol.FramePong:
			if frame["clientMs"] != float64(3) {
				t.Fatalf("expected the echoed ping, got %v", frame)
			}
			return
		case protocol.FrameError:
			t.Fatalf("an unknown frame was answered: %v", frame)
		}
	}
	t.Fatal("expected a pong after an unknown frame")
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

	_, _, alice, _ := createChatParty(t, ts)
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

	if err := alice.conn.WriteJSON(map[string]interface{}{"type": protocol.FrameSync}); err != nil {
		t.Fatalf("sync: %v", err)
	}
	if frame := expectFrameType(t, alice.conn, protocol.FrameState, 2*time.Second); frame["type"] != protocol.FrameState {
		t.Fatalf("expected a state frame after the flood, got %v", frame)
	}
}

// The per-second frame cap counts accepted and rejected chat frames and closes
// the connection with a policy-violation code when it is crossed.
func TestChatFrameCapClosesConnection(t *testing.T) {
	configureChat(t, 1000, 0)
	ts := setupChatServer(t)
	defer ts.Close()

	_, _, alice, _ := createChatParty(t, ts)
	defer alice.close()

	// The cap is 30 per second. A burst of 40 in under a second crosses it.
	for i := 0; i < 40; i++ {
		if err := alice.conn.WriteJSON(map[string]interface{}{"type": "chat", "text": "spam"}); err != nil {
			break
		}
	}

	// The connection must close with 1008. Read until the close frame arrives.
	_ = alice.conn.SetReadDeadline(time.Now().Add(3 * time.Second))
	sawPolicy := false
	for {
		_, _, err := alice.conn.ReadMessage()
		if err != nil {
			if ce, ok := err.(*websocket.CloseError); ok && ce.Code == websocket.ClosePolicyViolation {
				sawPolicy = true
			}
			break
		}
	}
	if !sawPolicy {
		t.Fatalf("expected a policy-violation close after the chat frame cap")
	}
}

// The party lock is free while chat is being queued, which is what keeps a state
// frame from waiting behind a chat fan-out.
func TestChatNeverHoldsPartyLockWhileSending(t *testing.T) {
	configureChat(t, 1000, 0)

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
	senderSC := hub.NewSafeConn(<-serverConns)
	defer senderSC.Close()

	p := party.NewParty("CHATAA")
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

	// Never read the stalled socket, so its chat queue fills; the handler must
	// still return without holding the party lock.
	relayed := make(chan struct{})
	go func() {
		handleChatFrame(p, senderMember, senderSC, map[string]interface{}{"type": "chat", "text": "hello"})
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
