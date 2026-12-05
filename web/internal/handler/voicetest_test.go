package handler

import (
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"
)

func TestSilentWAVHeader(t *testing.T) {
	b := silentWAV()
	if len(b) != 44+32000 || string(b[:4]) != "RIFF" || string(b[8:12]) != "WAVE" || string(b[36:40]) != "data" {
		t.Fatalf("bad WAV: len %d", len(b))
	}
}

func TestSettingsVoiceTest(t *testing.T) {
	s, _, session := pairingTestServer(t)
	var gotAuth, gotModel string
	status := 200
	body := `{"text":""}`
	ts := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		gotAuth = r.Header.Get("Authorization")
		r.ParseMultipartForm(1 << 20)
		gotModel = r.FormValue("model")
		if _, _, err := r.FormFile("file"); err != nil || r.URL.Path != "/v1/audio/transcriptions" {
			t.Errorf("bad request: %v %s", err, r.URL.Path)
		}
		w.WriteHeader(status)
		w.Write([]byte(body))
	}))
	defer ts.Close()
	voiceTestTransport = ts.Client().Transport
	defer func() { voiceTestTransport = nil }()

	post := func(v url.Values) string {
		w := doReq(s, "POST", "/settings/transcription/test", v.Encode(), func(r *http.Request) {
			sameOriginCookie(session)(r)
			r.Header.Set("Content-Type", "application/x-www-form-urlencoded")
		})
		return w.Body.String()
	}
	form := url.Values{"base_url": {ts.URL + "/v1"}, "model": {"whisper-x"}, "api_key": {"sk-test"}}

	if got := post(form); !strings.HasPrefix(got, "Works.") || gotAuth != "Bearer sk-test" || gotModel != "whisper-x" {
		t.Fatalf("200: %q auth=%q model=%q", got, gotAuth, gotModel)
	}
	status = 401
	body = `{"error":"secret detail sk-test"}`
	got := post(form)
	if got != "The key was not accepted." || strings.Contains(got, "sk-test") {
		t.Fatalf("401: %q", got)
	}
	status, body = 404, ""
	if got := post(form); got != "The model name was not found." {
		t.Fatalf("404: %q", got)
	}
	status, body = 500, "boom"
	if got := post(form); got != "The service said: HTTP 500." {
		t.Fatalf("500: %q", got)
	}
	ts.Close()
	if got := post(form); got != "Could not reach that address." {
		t.Fatalf("unreachable: %q", got)
	}
	if got := post(url.Values{"base_url": {"http://x.example/v1"}}); !strings.Contains(got, "https://") {
		t.Fatalf("http must be refused: %q", got)
	}
	if got := post(url.Values{"base_url": {"https://u:p@x.example/v1"}}); !strings.Contains(got, "username") {
		t.Fatalf("credentials must be refused: %q", got)
	}
	w := doReq(s, "POST", "/settings/transcription/test", form.Encode(), func(r *http.Request) {
		r.AddCookie(&http.Cookie{Name: "x", Value: "y"})
	})
	if w.Code == 200 {
		t.Fatal("unauthenticated/cross-site test must not succeed")
	}
}
