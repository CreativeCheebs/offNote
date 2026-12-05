package handler

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"offnote-web/internal/auth"
)

func pairingTestServer(t *testing.T) (*Server, *auth.User, string) {
	t.Helper()
	root := t.TempDir()
	authDB, err := auth.Open(root)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { authDB.Close() })
	u, err := auth.Register(authDB, "pairing-user", "pairing-password")
	if err != nil {
		t.Fatal(err)
	}
	session, err := auth.NewSession(authDB, u.ID)
	if err != nil {
		t.Fatal(err)
	}
	resetGates()
	s, err := New(authDB, t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	return s, &u, session
}

func TestBrowserPairingCodeRedeemsAndCanRevokeItsDevice(t *testing.T) {
	s, user, session := pairingTestServer(t)

	for _, origin := range []string{"https://attacker.example", ""} {
		r := httptest.NewRequest(http.MethodPost, "http://web.example/api/pair", strings.NewReader("{}"))
		r.AddCookie(&http.Cookie{Name: cookieName, Value: session})
		if origin != "" {
			r.Header.Set("Origin", origin)
			r.Header.Set("Sec-Fetch-Site", "cross-site")
		}
		w := httptest.NewRecorder()
		s.Mux.ServeHTTP(w, r)
		if w.Code != http.StatusForbidden {
			t.Fatalf("cross-origin or origin-less browser request status = %d, want 403", w.Code)
		}
	}

	r := httptest.NewRequest(http.MethodPost, "http://web.example/api/pair", strings.NewReader("{}"))
	r.RemoteAddr = "192.0.2.121:4123"
	r.Header.Set("Origin", "http://web.example")
	r.Header.Set("Sec-Fetch-Site", "same-origin")
	r.AddCookie(&http.Cookie{Name: cookieName, Value: session})
	w := httptest.NewRecorder()
	s.Mux.ServeHTTP(w, r)
	if w.Code != http.StatusOK {
		t.Fatalf("same-origin code request status = %d, body=%s", w.Code, w.Body.String())
	}
	if got := w.Header().Get("Cache-Control"); !strings.Contains(got, "no-store") {
		t.Fatalf("pair response Cache-Control = %q, want no-store", got)
	}
	if w.Header().Get("Location") != "" {
		t.Fatal("pairing response must not put the code in a redirect URL")
	}
	var issued struct {
		Code      string `json:"code"`
		ExpiresAt string `json:"expires_at"`
	}
	if err := json.Unmarshal(w.Body.Bytes(), &issued); err != nil {
		t.Fatal(err)
	}
	if len(issued.Code) != 18 || strings.Trim(issued.Code, "0123456789abcdef") != "" {
		t.Fatalf("pairing code does not have the expected 72-bit hex form")
	}
	expires, err := time.Parse(time.RFC3339, issued.ExpiresAt)
	if err != nil || time.Until(expires) < 9*time.Minute || time.Until(expires) > 11*time.Minute {
		t.Fatalf("pairing code expiry was not about 10 minutes: %q", issued.ExpiresAt)
	}

	r = httptest.NewRequest(http.MethodPost, "http://web.example/api/pair/redeem", strings.NewReader(`{"code":"`+issued.Code+`","label":"test desktop"}`))
	r.RemoteAddr = "192.0.2.122:4123"
	w = httptest.NewRecorder()
	s.Mux.ServeHTTP(w, r)
	if w.Code != http.StatusOK {
		t.Fatalf("pairing redeem status = %d, body=%s", w.Code, w.Body.String())
	}
	if got := w.Header().Get("Cache-Control"); !strings.Contains(got, "no-store") {
		t.Fatalf("redeem response Cache-Control = %q, want no-store", got)
	}
	var redeemed struct {
		Token string `json:"token"`
	}
	if err := json.Unmarshal(w.Body.Bytes(), &redeemed); err != nil || redeemed.Token == "" {
		t.Fatal("redeem response did not return a device token")
	}
	otherToken, err := auth.MintDevice(s.AuthDB, user.ID, "other desktop", 365)
	if err != nil {
		t.Fatal(err)
	}
	r = httptest.NewRequest(http.MethodDelete, "http://web.example/api/device/self", nil)
	r.AddCookie(&http.Cookie{Name: cookieName, Value: session})
	w = httptest.NewRecorder()
	s.Mux.ServeHTTP(w, r)
	if w.Code != http.StatusUnauthorized {
		t.Fatalf("cookie session must not self-revoke a device token, status = %d", w.Code)
	}

	r = httptest.NewRequest(http.MethodDelete, "http://web.example/api/device/self", nil)
	r.Header.Set("Authorization", "Bearer "+redeemed.Token)
	w = httptest.NewRecorder()
	s.Mux.ServeHTTP(w, r)
	if w.Code != http.StatusNoContent {
		t.Fatalf("self-revoke status = %d, body=%s", w.Code, w.Body.String())
	}

	r = httptest.NewRequest(http.MethodGet, "http://web.example/api/me", nil)
	r.Header.Set("Authorization", "Bearer "+redeemed.Token)
	w = httptest.NewRecorder()
	s.Mux.ServeHTTP(w, r)
	if w.Code != http.StatusUnauthorized {
		t.Fatalf("self-revoked token /api/me status = %d, want 401", w.Code)
	}
	r = httptest.NewRequest(http.MethodGet, "http://web.example/api/me", nil)
	r.Header.Set("Authorization", "Bearer "+otherToken)
	w = httptest.NewRecorder()
	s.Mux.ServeHTTP(w, r)
	if w.Code != http.StatusOK {
		t.Fatalf("self-revoking one device should preserve another device, status = %d", w.Code)
	}

	r = httptest.NewRequest(http.MethodPost, "http://web.example/api/pair/redeem", strings.NewReader(`{"code":"`+issued.Code+`","label":"second desktop"}`))
	r.RemoteAddr = "192.0.2.123:4123"
	w = httptest.NewRecorder()
	s.Mux.ServeHTTP(w, r)
	if w.Code != http.StatusUnauthorized {
		t.Fatalf("second code redemption status = %d, want 401", w.Code)
	}
}

func TestPairingIssueIsRateLimited(t *testing.T) {
	s, _, session := pairingTestServer(t)
	for i := 0; i < 6; i++ {
		r := httptest.NewRequest(http.MethodPost, "http://web.example/api/pair", strings.NewReader("{}"))
		r.RemoteAddr = "192.0.2.211:4123"
		r.Header.Set("Origin", "http://web.example")
		r.Header.Set("Sec-Fetch-Site", "same-origin")
		r.AddCookie(&http.Cookie{Name: cookieName, Value: session})
		w := httptest.NewRecorder()
		s.Mux.ServeHTTP(w, r)
		want := http.StatusOK
		if i == 5 {
			want = http.StatusTooManyRequests
		}
		if w.Code != want {
			t.Fatalf("request %d status = %d, want %d", i+1, w.Code, want)
		}
	}
}

func TestPairingIssueSupportsNativeBearerClient(t *testing.T) {
	s, u, _ := pairingTestServer(t)
	token, err := auth.MintDevice(s.AuthDB, u.ID, "test desktop", 365)
	if err != nil {
		t.Fatal(err)
	}
	r := httptest.NewRequest(http.MethodPost, "http://web.example/api/pair", strings.NewReader("{}"))
	r.RemoteAddr = "192.0.2.221:4123"
	r.Header.Set("Authorization", "Bearer "+token)
	w := httptest.NewRecorder()
	s.Mux.ServeHTTP(w, r)
	if w.Code != http.StatusOK {
		t.Fatalf("native bearer pairing request status = %d, body=%s", w.Code, w.Body.String())
	}
	if !strings.Contains(w.Header().Get("Cache-Control"), "no-store") {
		t.Fatal("native pairing response must not be cached")
	}
}
