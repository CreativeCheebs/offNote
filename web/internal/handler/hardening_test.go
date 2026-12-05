package handler

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestAttachmentQuota(t *testing.T) {
	s, u, _ := pairingTestServer(t)
	tok := deviceToken(t, s, u)
	s.AttachmentQuota = 30
	first := []byte("twenty-seven bytes of audio")
	put := func(body []byte, unknownLength bool) *httptest.ResponseRecorder {
		return doReq(s, "PUT", "/api/attachments/"+shaOf(body), string(body), func(r *http.Request) {
			bearer(tok)(r)
			r.Header.Set("Content-Type", "audio/mp4")
			if unknownLength {
				r.ContentLength = -1
			}
		})
	}
	if w := put(first, false); w.Code != http.StatusCreated {
		t.Fatalf("within quota = %d %s", w.Code, w.Body.String())
	}
	second := []byte("ten bytes!")
	if w := put(second, false); w.Code != http.StatusInsufficientStorage || !strings.Contains(w.Body.String(), "storage") {
		t.Fatalf("over quota (declared length) = %d %s", w.Code, w.Body.String())
	}
	if w := put(second, true); w.Code != http.StatusInsufficientStorage {
		t.Fatalf("over quota (streamed) = %d %s", w.Code, w.Body.String())
	}
	entries, _ := os.ReadDir(filepath.Join(s.DataDir, "attachments", "user_1"))
	if len(entries) != 1 {
		t.Fatalf("a refused upload left files behind: %v", entries)
	}
	// Re-sending a stored file is still fine when the quota is full.
	if w := put(first, false); w.Code != http.StatusOK {
		t.Fatalf("repeat of a stored file = %d", w.Code)
	}
}

func TestUploadConcurrencyCap(t *testing.T) {
	if !uploads.start(99) || !uploads.start(99) {
		t.Fatal("two uploads must be allowed")
	}
	if uploads.start(99) {
		t.Fatal("a third concurrent upload must be refused")
	}
	if !uploads.start(100) {
		t.Fatal("another account is not affected")
	}
	uploads.done(99)
	if !uploads.start(99) {
		t.Fatal("a slot frees when an upload ends")
	}
	uploads.done(99)
	uploads.done(99)
	uploads.done(100)
	if len(uploads.running) != 0 {
		t.Fatalf("tracker not pruned: %v", uploads.running)
	}
}

func TestClientIPIgnoresForwardedForUnlessTrusted(t *testing.T) {
	saved := trustedProxies
	defer func() { trustedProxies = saved }()
	r := httptest.NewRequest("GET", "/", nil)
	r.RemoteAddr = "192.0.2.10:4000"
	r.Header.Set("X-Forwarded-For", "203.0.113.9")

	trustedProxies = nil
	if got := clientIP(r); got != "192.0.2.10" {
		t.Fatalf("untrusted peer: clientIP = %s, want the socket address", got)
	}
	trustedProxies = parseTrustedProxies("10.0.0.1, 192.0.2.0/24")
	if got := clientIP(r); got != "203.0.113.9" {
		t.Fatalf("trusted proxy: clientIP = %s", got)
	}
	// A client-supplied first hop cannot be used to pick an address.
	r.Header.Set("X-Forwarded-For", "1.2.3.4, 198.51.100.7, 192.0.2.99")
	if got := clientIP(r); got != "198.51.100.7" {
		t.Fatalf("chain: clientIP = %s, want the last untrusted hop", got)
	}
	r.Header.Set("X-Forwarded-For", "not-an-ip")
	if got := clientIP(r); got != "192.0.2.10" {
		t.Fatalf("garbage header: clientIP = %s", got)
	}
}

func TestGatePrunesIdleKeys(t *testing.T) {
	g := &loginGate{hits: map[string][]time.Time{}, limit: 5}
	old := time.Now().Add(-2 * time.Minute)
	for i := 0; i < 2000; i++ {
		g.hits[strings.Repeat("x", i%7)+string(rune('a'+i%26))+time.Duration(i).String()] = []time.Time{old}
	}
	g.allow("fresh")
	if len(g.hits) != 1 {
		t.Fatalf("idle keys kept: %d", len(g.hits))
	}
}

func TestPerUserLimitDoesNotLockOutOthers(t *testing.T) {
	g := &loginGate{hits: map[string][]time.Time{}, limit: 2}
	a, b := userKey(1), userKey(2)
	g.allow(a)
	g.allow(a)
	if g.allow(a) {
		t.Fatal("user 1 should be limited")
	}
	if !g.allow(b) {
		t.Fatal("user 2 shares the address but must not be limited")
	}
}

func userKey(id int) string { return "user:" + string(rune('0'+id)) }

func TestCookieReadersDoNotSeeSecrets(t *testing.T) {
	s, u, session := pairingTestServer(t)
	tok := deviceToken(t, s, u)
	seed := "connections:\n  - name: work\n    type: affine\n    sidecar_url: https://sidecar.example\n    sidecar_token: secret-sidecar-token\ntranscription:\n  base_url: https://stt.example/v1\n  api_key: sk-secret\n  model: whisper-1\n"
	body, _ := json.Marshal(map[string]interface{}{"base_revision": 0, "yaml": seed})
	if w := doReq(s, "PUT", "/api/account/config", string(body), bearer(tok)); w.Code != 200 {
		t.Fatalf("seed = %d %s", w.Code, w.Body.String())
	}
	var got accountDoc
	var hidden struct {
		SecretsHidden bool `json:"secrets_hidden"`
	}
	w := doReq(s, "GET", "/api/account/config", "", sameOriginCookie(session))
	json.Unmarshal(w.Body.Bytes(), &got)
	json.Unmarshal(w.Body.Bytes(), &hidden)
	if strings.Contains(got.YAML, "secret-sidecar-token") || strings.Contains(got.YAML, "sk-secret") || !strings.Contains(got.YAML, "whisper-1") || !strings.Contains(got.YAML, "name: work") || !hidden.SecretsHidden {
		t.Fatalf("cookie copy:\n%s\nhidden=%v", got.YAML, hidden.SecretsHidden)
	}
	// The 409 copy a browser receives is redacted too.
	w = doReq(s, "PUT", "/api/account/config", string(body), sameOriginCookie(session))
	if w.Code != http.StatusConflict || strings.Contains(w.Body.String(), "secret-sidecar-token") || strings.Contains(w.Body.String(), "sk-secret") {
		t.Fatalf("cookie 409 = %d %s", w.Code, w.Body.String())
	}
	w = doReq(s, "GET", "/api/account/config", "", bearer(tok))
	json.Unmarshal(w.Body.Bytes(), &got)
	if got.YAML != seed || strings.Contains(w.Body.String(), "secrets_hidden") {
		t.Fatalf("device copy must be complete: %s", w.Body.String())
	}
}

func TestVoiceKeyClearedWhenAddressHostChanges(t *testing.T) {
	s, u, session := pairingTestServer(t)
	tok := deviceToken(t, s, u)
	seed := "transcription:\n  base_url: https://stt.example/v1\n  api_key: sk-old\n"
	body, _ := json.Marshal(map[string]interface{}{"base_revision": 0, "yaml": seed})
	doReq(s, "PUT", "/api/account/config", string(body), bearer(tok))
	post := func(v url.Values) *httptest.ResponseRecorder {
		return doReq(s, "POST", "/settings/transcription", v.Encode(), func(r *http.Request) {
			sameOriginCookie(session)(r)
			r.Header.Set("Content-Type", "application/x-www-form-urlencoded")
		})
	}
	// Same host, new path: the key stays.
	post(url.Values{"base_revision": {"1"}, "base_url": {"https://stt.example/v2"}})
	var got accountDoc
	json.Unmarshal(doReq(s, "GET", "/api/account/config", "", bearer(tok)).Body.Bytes(), &got)
	if !strings.Contains(got.YAML, "sk-old") {
		t.Fatalf("same host must keep the key:\n%s", got.YAML)
	}
	w := post(url.Values{"base_revision": {"2"}, "base_url": {"https://other.example/v1"}})
	if loc := w.Header().Get("Location"); !strings.Contains(loc, "voice=newkey") {
		t.Fatalf("redirect = %q", loc)
	}
	json.Unmarshal(doReq(s, "GET", "/api/account/config", "", bearer(tok)).Body.Bytes(), &got)
	if strings.Contains(got.YAML, "sk-old") || !strings.Contains(got.YAML, "other.example") {
		t.Fatalf("new host must drop the old key:\n%s", got.YAML)
	}
	page := doReq(s, "GET", "/settings?voice=newkey", "", sameOriginCookie(session)).Body.String()
	if !strings.Contains(page, "Enter the API key for the new address.") {
		t.Fatal("settings must ask for the new key")
	}
}

func TestSweepStaleUploads(t *testing.T) {
	root := t.TempDir()
	dir := filepath.Join(root, "user_3")
	os.MkdirAll(dir, 0o700)
	stale := filepath.Join(dir, ".upload-old")
	fresh := filepath.Join(dir, ".upload-new")
	kept := filepath.Join(dir, strings.Repeat("a", 64))
	for _, p := range []string{stale, fresh, kept} {
		os.WriteFile(p, []byte("x"), 0o600)
	}
	hour := time.Now().Add(-2 * time.Hour)
	os.Chtimes(stale, hour, hour)
	os.Chtimes(kept, hour, hour)
	sweepStaleUploads(root)
	if _, err := os.Stat(stale); !os.IsNotExist(err) {
		t.Fatal("stale temp file kept")
	}
	for _, p := range []string{fresh, kept} {
		if _, err := os.Stat(p); err != nil {
			t.Fatalf("%s removed", filepath.Base(p))
		}
	}
}

func TestAboutAndSettingsCopy(t *testing.T) {
	s, _, session := pairingTestServer(t)
	about := doReq(s, "GET", "/about", "", sameOriginCookie(session)).Body.String()
	for _, want := range []string{"Version " + Version, "Decisions we're still making", "Keep the name Offnote? Another app already uses it.", "What's new in 1.4", "Download a full copy any time from Settings &gt; Your data."} {
		if !strings.Contains(about, want) {
			t.Errorf("about missing %q", want)
		}
	}
	for _, gone := range []string{"Debate record", "SQLite", "semantic versioning", "Open questions for the owner"} {
		if strings.Contains(about, gone) {
			t.Errorf("about still has %q", gone)
		}
	}
	settings := doReq(s, "GET", "/settings", "", sameOriginCookie(session)).Body.String()
	for _, want := range []string{"Can't scan? On the phone, sign in with your username and password instead.", "Devices that are signed in to your account appear here.", "Smarter search (optional)"} {
		if !strings.Contains(settings, want) {
			t.Errorf("settings missing %q", want)
		}
	}
	if strings.Contains(settings, "pair-code") {
		t.Error("the typed-code fallback must be gone")
	}
}
