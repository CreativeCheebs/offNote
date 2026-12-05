package handler

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"
	"time"

	"offnote-web/internal/auth"
)

func deviceToken(t *testing.T, s *Server, u *auth.User) string {
	t.Helper()
	tok, err := auth.MintDevice(s.AuthDB, u.ID, "phone", 365)
	if err != nil {
		t.Fatal(err)
	}
	return tok
}

func doReq(s *Server, method, target, body string, set func(*http.Request)) *httptest.ResponseRecorder {
	r := httptest.NewRequest(method, "http://web.example"+target, strings.NewReader(body))
	r.RemoteAddr = "192.0.2.50:5000"
	if set != nil {
		set(r)
	}
	w := httptest.NewRecorder()
	s.Mux.ServeHTTP(w, r)
	return w
}

func bearer(tok string) func(*http.Request) {
	return func(r *http.Request) { r.Header.Set("Authorization", "Bearer "+tok) }
}

func sameOriginCookie(session string) func(*http.Request) {
	return func(r *http.Request) {
		r.Header.Set("Origin", "http://web.example")
		r.Header.Set("Sec-Fetch-Site", "same-origin")
		r.AddCookie(&http.Cookie{Name: cookieName, Value: session})
	}
}

type accountDoc struct {
	Revision  int64  `json:"revision"`
	UpdatedAt string `json:"updated_at"`
	YAML      string `json:"yaml"`
}

func TestAccountConfigRevisionFlow(t *testing.T) {
	s, u, session := pairingTestServer(t)
	tok := deviceToken(t, s, u)

	w := doReq(s, "GET", "/api/account/config", "", bearer(tok))
	if w.Code != 200 || !strings.Contains(w.Header().Get("Cache-Control"), "no-store") {
		t.Fatalf("empty GET = %d %q", w.Code, w.Header().Get("Cache-Control"))
	}
	var got accountDoc
	json.Unmarshal(w.Body.Bytes(), &got)
	if got.Revision != 0 || got.YAML != "" {
		t.Fatalf("empty account = %+v", got)
	}

	seed := "connections:\n  - name: personal\n    type: markdown\n    path: notes\nrouting:\n  tags: {work: personal}\n  default: personal\n"
	body, _ := json.Marshal(map[string]interface{}{"base_revision": 0, "yaml": seed})
	w = doReq(s, "PUT", "/api/account/config", string(body), bearer(tok))
	if w.Code != 200 || !strings.Contains(w.Body.String(), `"revision":1`) {
		t.Fatalf("seed PUT = %d %s", w.Code, w.Body.String())
	}

	// A second device that also thinks it is first loses and gets the copy.
	w = doReq(s, "PUT", "/api/account/config", string(body), bearer(tok))
	if w.Code != http.StatusConflict {
		t.Fatalf("stale PUT = %d, want 409", w.Code)
	}
	json.Unmarshal(w.Body.Bytes(), &got)
	if got.Revision != 1 || got.YAML != seed {
		t.Fatalf("409 body = %+v", got)
	}

	w = doReq(s, "GET", "/api/account/config?known=1", "", bearer(tok))
	if w.Code != http.StatusNoContent {
		t.Fatalf("known=current GET = %d, want 204", w.Code)
	}
	w = doReq(s, "GET", "/api/account/config?known=0", "", sameOriginCookie(session))
	if w.Code != 200 {
		t.Fatalf("cookie GET = %d", w.Code)
	}

	// Browser PUT with the cookie works only same-origin.
	body, _ = json.Marshal(map[string]interface{}{"base_revision": 1, "yaml": "transcription:\n  model: whisper-1\n"})
	w = doReq(s, "PUT", "/api/account/config", string(body), func(r *http.Request) {
		r.Header.Set("Origin", "https://attacker.example")
		r.Header.Set("Sec-Fetch-Site", "cross-site")
		r.AddCookie(&http.Cookie{Name: cookieName, Value: session})
	})
	if w.Code != http.StatusForbidden {
		t.Fatalf("cross-site PUT = %d, want 403", w.Code)
	}
	w = doReq(s, "PUT", "/api/account/config", string(body), sameOriginCookie(session))
	if w.Code != 200 || !strings.Contains(w.Body.String(), `"revision":2`) {
		t.Fatalf("same-origin PUT = %d %s", w.Code, w.Body.String())
	}

	w = doReq(s, "GET", "/api/account/config", "", nil)
	if w.Code != http.StatusUnauthorized {
		t.Fatalf("anonymous GET = %d, want 401", w.Code)
	}
}

func TestAccountConfigRejectsBadInput(t *testing.T) {
	s, u, _ := pairingTestServer(t)
	tok := deviceToken(t, s, u)
	for name, c := range map[string]struct {
		body string
		code int
	}{
		"unknown section":  {`{"base_revision":0,"yaml":"shortcuts:\n  save_note: Alt+Enter\n"}`, 400},
		"not a mapping":    {`{"base_revision":0,"yaml":"- a\n- b\n"}`, 400},
		"bad yaml":         {`{"base_revision":0,"yaml":"routing: [unclosed"}`, 400},
		"two documents":    {`{"base_revision":0,"yaml":"routing: {}\n---\nrouting: {}\n"}`, 400},
		"alias":            {`{"base_revision":0,"yaml":"routing: &a {}\ntranscription: *a\n"}`, 400},
		"wrong shape":      {`{"base_revision":0,"yaml":"connections: {name: x}\n"}`, 400},
		"missing revision": {`{"yaml":"routing: {}\n"}`, 400},
		"missing yaml":     {`{"base_revision":0}`, 400},
		"not json":         {`yaml`, 400},
	} {
		w := doReq(s, "PUT", "/api/account/config", c.body, bearer(tok))
		if w.Code != c.code {
			t.Errorf("%s: status %d, want %d (%s)", name, w.Code, c.code, w.Body.String())
		}
		if strings.Contains(w.Body.String(), "unclosed") || strings.Contains(w.Body.String(), "Alt+Enter") {
			t.Errorf("%s: error echoes the YAML: %s", name, w.Body.String())
		}
	}
	big := `{"base_revision":0,"yaml":"routing:\n  default: ` + strings.Repeat("x", 300<<10) + `\n"}`
	if w := doReq(s, "PUT", "/api/account/config", big, bearer(tok)); w.Code != http.StatusRequestEntityTooLarge {
		t.Fatalf("oversized PUT = %d, want 413", w.Code)
	}
	if w := doReq(s, "GET", "/api/account/config", "", bearer(tok)); !strings.Contains(w.Body.String(), `"revision":0`) {
		t.Fatalf("rejected PUTs must not store anything: %s", w.Body.String())
	}
}

func TestSettingsVoiceToTextKeepsOtherSections(t *testing.T) {
	s, u, session := pairingTestServer(t)
	tok := deviceToken(t, s, u)
	form := func(v url.Values) *httptest.ResponseRecorder {
		return doReq(s, "POST", "/settings/transcription", v.Encode(), func(r *http.Request) {
			sameOriginCookie(session)(r)
			r.Header.Set("Content-Type", "application/x-www-form-urlencoded")
		})
	}

	// Before any device seeds the account the web refuses, calmly.
	w := form(url.Values{"base_revision": {"0"}, "base_url": {"https://stt.example/v1"}})
	if w.Code != 200 || !strings.Contains(w.Body.String(), "after your first desktop or phone signs in") {
		t.Fatalf("unseeded save = %d", w.Code)
	}

	seed := "connections:\n  - name: work\n    type: affine\n    sidecar_url: https://sidecar.example\n    sidecar_token: secret-sidecar-token\nrouting:\n  tags:\n    job: work\n  default: work\n"
	body, _ := json.Marshal(map[string]interface{}{"base_revision": 0, "yaml": seed})
	if w := doReq(s, "PUT", "/api/account/config", string(body), bearer(tok)); w.Code != 200 {
		t.Fatalf("seed = %d", w.Code)
	}

	if w := form(url.Values{"base_revision": {"1"}, "base_url": {"http://stt.example/v1"}}); !strings.Contains(w.Body.String(), "https://") {
		t.Fatal("plain http address must be refused")
	}
	if w := form(url.Values{"base_revision": {"0"}, "base_url": {"https://stt.example/v1"}}); !strings.Contains(w.Body.String(), "changed on another device") {
		t.Fatal("stale form must be refused")
	}
	w = form(url.Values{"base_revision": {"1"}, "base_url": {"https://stt.example/v1"}, "model": {"whisper-1"}, "api_key": {"sk-test-key"}})
	if w.Code != http.StatusSeeOther {
		t.Fatalf("save = %d %s", w.Code, w.Body.String())
	}
	var got accountDoc
	json.Unmarshal(doReq(s, "GET", "/api/account/config", "", bearer(tok)).Body.Bytes(), &got)
	for _, want := range []string{"secret-sidecar-token", "job: work", "base_url: \"https://stt.example/v1\"", "api_key: \"sk-test-key\"", "model: \"whisper-1\""} {
		if !strings.Contains(got.YAML, want) {
			t.Fatalf("revision %d yaml missing %q:\n%s", got.Revision, want, got.YAML)
		}
	}

	// The page shows the key only as saved and never the sidecar token.
	page := doReq(s, "GET", "/settings", "", sameOriginCookie(session)).Body.String()
	if strings.Contains(page, "sk-test-key") || strings.Contains(page, "secret-sidecar-token") || strings.Contains(page, "sidecar.example") {
		t.Fatal("settings page leaks a secret")
	}
	for _, want := range []string{"saved ••••", "#job → work", "AFFiNE", "Sign in a phone", "Scanning this signs in the phone only."} {
		if !strings.Contains(page, want) {
			t.Fatalf("settings page missing %q", want)
		}
	}

	// Saving without typing a key keeps it; Clear removes only the key.
	form(url.Values{"base_revision": {"2"}, "base_url": {"https://stt.example/v2"}, "model": {"whisper-1"}})
	json.Unmarshal(doReq(s, "GET", "/api/account/config", "", bearer(tok)).Body.Bytes(), &got)
	if !strings.Contains(got.YAML, "sk-test-key") || !strings.Contains(got.YAML, "/v2") {
		t.Fatalf("empty key field must keep the key:\n%s", got.YAML)
	}
	form(url.Values{"base_revision": {"3"}, "clear_key": {"1"}})
	json.Unmarshal(doReq(s, "GET", "/api/account/config", "", bearer(tok)).Body.Bytes(), &got)
	if strings.Contains(got.YAML, "api_key") || !strings.Contains(got.YAML, "/v2") || got.Revision != 4 {
		t.Fatalf("clear key result rev %d:\n%s", got.Revision, got.YAML)
	}
}

// resetGates clears the package-level rate limiters. Every test server's
// first account has ID 1, so per-account limits would otherwise carry
// over between tests.
func resetGates() {
	for _, g := range []*loginGate{gate, syncGate, pairingIssueGate, pairingIssueUserGate, accountGate, attachmentPutGate, attachmentPutUserGate, attachmentGetGate, exportGate} {
		g.mu.Lock()
		g.hits = map[string][]time.Time{}
		g.mu.Unlock()
	}
}
