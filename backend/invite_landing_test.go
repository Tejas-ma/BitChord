package main

import (
	"bytes"
	"net/http"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
)

func getInvitePage(t *testing.T, tsURL, path string) (*http.Response, string) {
	t.Helper()
	res, err := http.Get(tsURL + path)
	if err != nil {
		t.Fatalf("GET %s failed: %v", path, err)
	}
	defer res.Body.Close()
	var buf bytes.Buffer
	_, _ = buf.ReadFrom(res.Body)
	return res, buf.String()
}

// The server-rendered deep link and intent URI must stay exactly as before;
// only the page script adds the key from the fragment in the browser.
func TestInviteLandingServerLinksUnchanged(t *testing.T) {
	ts := setupTestServer()
	defer ts.Close()

	p, err := store.Create()
	if err != nil {
		t.Fatalf("Party creation failed: %v", err)
	}
	code := p.Code

	_, body := getInvitePage(t, ts.URL, "/invite/"+code)
	serverPart := body
	if i := strings.Index(body, "<script>"); i >= 0 {
		serverPart = body[:i]
	}
	if strings.Contains(serverPart, "#k=") {
		t.Errorf("Server-rendered HTML must not contain a key fragment")
	}
	server := url.QueryEscape(ts.URL)
	wantDeepLink := "bitchord://party/" + code + "?server=" + server
	wantIntentURI := "intent://party/" + code + "?server=" + server + "#Intent;scheme=bitchord;end"
	if !strings.Contains(body, wantDeepLink) {
		t.Errorf("Missing unchanged deep link %q", wantDeepLink)
	}
	if !strings.Contains(body, wantIntentURI) {
		t.Errorf("Missing unchanged intent URI %q", wantIntentURI)
	}
	if !strings.Contains(body, `id="joinBtn" href="`+wantIntentURI+`"`) {
		t.Errorf("Join button href must stay the unchanged intent URI")
	}
}

func TestInviteLandingIgnoresQueryKey(t *testing.T) {
	ts := setupTestServer()
	defer ts.Close()

	p, err := store.Create()
	if err != nil {
		t.Fatalf("Party creation failed: %v", err)
	}
	key := strings.Repeat("A", 42) + "B"
	_, body := getInvitePage(t, ts.URL, "/invite/"+p.Code+"?k="+key)
	if strings.Contains(body, key) {
		t.Errorf("Query key must never be rendered into the page")
	}
}

func TestInviteLandingHeaders(t *testing.T) {
	ts := setupTestServer()
	defer ts.Close()

	p, err := store.Create()
	if err != nil {
		t.Fatalf("Party creation failed: %v", err)
	}
	res, _ := getInvitePage(t, ts.URL, "/invite/"+p.Code)
	if got := res.Header.Get("Cache-Control"); got != "no-store" {
		t.Errorf("Cache-Control = %q, want no-store", got)
	}
	if got := res.Header.Get("Referrer-Policy"); got != "no-referrer" {
		t.Errorf("Referrer-Policy = %q, want no-referrer", got)
	}
}

// extractInviteScript returns the page's inline script from the rendered HTML.
func extractInviteScript(t *testing.T, body string) string {
	t.Helper()
	start := strings.Index(body, "<script>")
	end := strings.Index(body, "</script>")
	if start < 0 || end < 0 || end <= start {
		t.Fatalf("Could not find inline script in invite page")
	}
	return body[start+len("<script>") : end]
}

func TestInviteLandingBuildLinksWithNode(t *testing.T) {
	node, err := exec.LookPath("node")
	if err != nil {
		t.Skip("node not on PATH; skipping script behaviour test")
	}

	ts := setupTestServer()
	defer ts.Close()
	p, err := store.Create()
	if err != nil {
		t.Fatalf("Party creation failed: %v", err)
	}
	_, body := getInvitePage(t, ts.URL, "/invite/"+p.Code)
	script := extractInviteScript(t, body)

	key := strings.Repeat("A", 42) + "B"
	server := url.QueryEscape(ts.URL)
	deepLink := "bitchord://party/" + p.Code + "?server=" + server
	intentURI := "intent://party/" + p.Code + "?server=" + server + "#Intent;scheme=bitchord;end"

	var js strings.Builder
	js.WriteString(script)
	js.WriteString("\n")
	js.WriteString("(function() {\n")
	js.WriteString("  var KEY = " + jsString(key) + ";\n")
	js.WriteString("  var DEEP = " + jsString(deepLink) + ";\n")
	js.WriteString("  var INTENT = " + jsString(intentURI) + ";\n")
	js.WriteString("  var INTENT_WITH = " + jsString("intent://party/"+p.Code+"?server="+server+"&k="+key+"#Intent;scheme=bitchord;end") + ";\n")
	js.WriteString("  var DEEP_WITH = DEEP + '&k=' + KEY;\n")
	js.WriteString("  var cases = [\n")
	js.WriteString("    { name: 'valid key', hash: '#k=' + KEY, withKey: true },\n")
	js.WriteString("    { name: 'key length 42', hash: '#k=' + KEY.slice(0, 42), withKey: false },\n")
	js.WriteString("    { name: 'key length 44', hash: '#k=' + KEY + 'A', withKey: false },\n")
	js.WriteString("    { name: 'invalid characters', hash: '#k=' + KEY.slice(0, 42) + '+', withKey: false },\n")
	js.WriteString("    { name: 'padding equals', hash: '#k=' + KEY.slice(0, 42) + '=', withKey: false },\n")
	js.WriteString("    { name: 'extra fragment content', hash: '#k=' + KEY + '&x=1', withKey: false },\n")
	js.WriteString("    { name: 'empty hash', hash: '', withKey: false },\n")
	js.WriteString("    { name: 'hash without k', hash: '#foo=bar', withKey: false }\n")
	js.WriteString("  ];\n")
	js.WriteString("  var failed = false;\n")
	js.WriteString("  cases.forEach(function(c) {\n")
	js.WriteString("    var got = buildLinks(c.hash, DEEP, INTENT);\n")
	js.WriteString("    var wantDeep = c.withKey ? DEEP_WITH : DEEP;\n")
	js.WriteString("    var wantIntent = c.withKey ? INTENT_WITH : INTENT;\n")
	js.WriteString("    if (got.deepLink !== wantDeep || got.intentUri !== wantIntent) {\n")
	js.WriteString("      failed = true;\n")
	js.WriteString("      console.log('FAIL ' + c.name);\n")
	js.WriteString("    } else {\n")
	js.WriteString("      console.log('ok ' + c.name);\n")
	js.WriteString("    }\n")
	js.WriteString("  });\n")
	js.WriteString("  if (failed) process.exit(1);\n")
	js.WriteString("})();\n")

	path := filepath.Join(t.TempDir(), "invite_script_test.js")
	if err := os.WriteFile(path, []byte(js.String()), 0o600); err != nil {
		t.Fatalf("write node test: %v", err)
	}
	out, err := exec.Command(node, path).CombinedOutput()
	if err != nil {
		t.Fatalf("node script test failed: %v\n%s", err, out)
	}
	if strings.Contains(string(out), "FAIL") {
		t.Fatalf("node script test reported a failure:\n%s", out)
	}
	if got := strings.Count(string(out), "ok "); got != 8 {
		t.Fatalf("expected 8 passing cases, got %d:\n%s", got, out)
	}
}

func jsString(s string) string {
	return `"` + strings.NewReplacer(`\`, `\\`, `"`, `\"`).Replace(s) + `"`
}
