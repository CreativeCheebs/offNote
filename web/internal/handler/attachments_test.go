package handler

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"offnote-web/internal/auth"
)

func shaOf(b []byte) string {
	sum := sha256.Sum256(b)
	return hex.EncodeToString(sum[:])
}

func TestAttachmentUploadServeAndPull(t *testing.T) {
	s, u, session := pairingTestServer(t)
	tok := deviceToken(t, s, u)
	audio := []byte("fake m4a bytes for the test")
	sha := shaOf(audio)
	put := func(name, ctype string, body []byte, set func(*http.Request)) int {
		return doReq(s, "PUT", "/api/attachments/"+name, string(body), func(r *http.Request) {
			r.Header.Set("Content-Type", ctype)
			if set != nil {
				set(r)
			}
		}).Code
	}

	if c := put(sha, "audio/mp4", audio, sameOriginCookie(session)); c != http.StatusUnauthorized {
		t.Fatalf("cookie PUT = %d, want 401 (Bearer only)", c)
	}
	if c := put(sha, "text/html", audio, bearer(tok)); c != http.StatusUnsupportedMediaType {
		t.Fatalf("html PUT = %d, want 415", c)
	}
	if c := put("..%2f..%2fauth.db", "audio/mp4", audio, bearer(tok)); c == http.StatusCreated || c == http.StatusOK {
		t.Fatalf("traversal name PUT = %d", c)
	}
	if c := put(shaOf([]byte("other")), "audio/mp4", audio, bearer(tok)); c != http.StatusBadRequest {
		t.Fatalf("mismatched hash PUT = %d, want 400", c)
	}
	if c := put(sha, "audio/mp4; codecs=mp4a.40.2", audio, bearer(tok)); c != http.StatusCreated {
		t.Fatalf("first PUT = %d, want 201", c)
	}
	if c := put(sha, "audio/mp4", audio, bearer(tok)); c != http.StatusOK {
		t.Fatalf("repeat PUT = %d, want 200", c)
	}
	if c := put(strings.ToUpper(sha), "audio/x-m4a", audio, bearer(tok)); c != http.StatusOK {
		t.Fatalf("uppercase name, alias type PUT = %d, want 200", c)
	}
	if c := put(sha, "audio/mp4", []byte("different bytes"), bearer(tok)); c != http.StatusBadRequest {
		t.Fatalf("repeat PUT with wrong bytes = %d, want 400", c)
	}
	dir := filepath.Join(s.DataDir, "attachments", "user_1")
	entries, _ := os.ReadDir(dir)
	if len(entries) != 1 || entries[0].Name() != sha {
		t.Fatalf("attachment dir holds %v, want only the final file", entries)
	}

	w := doReq(s, "GET", "/api/attachments/"+sha, "", sameOriginCookie(session))
	if w.Code != 200 || w.Body.String() != string(audio) {
		t.Fatalf("cookie GET = %d", w.Code)
	}
	h := w.Header()
	if h.Get("Content-Type") != "audio/mp4" || h.Get("X-Content-Type-Options") != "nosniff" || h.Get("Content-Disposition") != "inline" {
		t.Fatalf("GET headers = %v", h)
	}
	w = doReq(s, "GET", "/api/attachments/"+sha, "", func(r *http.Request) { bearer(tok)(r); r.Header.Set("Range", "bytes=0-3") })
	if w.Code != http.StatusPartialContent || w.Body.String() != "fake" {
		t.Fatalf("range GET = %d %q", w.Code, w.Body.String())
	}
	if w := doReq(s, "HEAD", "/api/attachments/"+sha, "", bearer(tok)); w.Code != 200 || w.Body.Len() != 0 {
		t.Fatalf("HEAD present = %d", w.Code)
	}
	missing := shaOf([]byte("never uploaded"))
	if w := doReq(s, "HEAD", "/api/attachments/"+missing, "", bearer(tok)); w.Code != http.StatusNotFound {
		t.Fatalf("HEAD absent = %d", w.Code)
	}
	if w := doReq(s, "GET", "/api/attachments/"+sha, "", nil); w.Code != http.StatusUnauthorized {
		t.Fatalf("anonymous GET = %d", w.Code)
	}

	// Another account never sees this user's files.
	other, _ := registerSecond(t, s)
	if w := doReq(s, "GET", "/api/attachments/"+sha, "", bearer(other)); w.Code != http.StatusNotFound {
		t.Fatalf("other user GET = %d, want 404", w.Code)
	}

	push := `{"notes":[
	 {"uuid":"v1","body":"","created_at":"2026-12-05T10:00:00Z","location":"","tags":[],"kind":"voice","attachment":{"sha256":"` + sha + `","mime":"audio/mp4","size":27}},
	 {"uuid":"v2","body":"hello","created_at":"2026-12-05T10:01:00Z","location":"","tags":[],"kind":"voice","attachment":{"sha256":"` + missing + `","mime":"audio/webm;codecs=opus","size":10}},
	 {"uuid":"t1","body":"plain","created_at":"2026-12-05T10:02:00Z","location":"","tags":[]}]}`
	if w := doReq(s, "POST", "/api/sync/push", push, bearer(tok)); w.Code != 200 || !strings.Contains(w.Body.String(), `"inserted":3`) {
		t.Fatalf("push = %d %s", w.Code, w.Body.String())
	}
	w = doReq(s, "GET", "/api/sync/pull?cursor=0", "", bearer(tok))
	var pulled struct {
		Notes []map[string]interface{} `json:"notes"`
	}
	if err := json.Unmarshal(w.Body.Bytes(), &pulled); err != nil || len(pulled.Notes) != 3 {
		t.Fatalf("pull = %s", w.Body.String())
	}
	byUUID := map[string]map[string]interface{}{}
	for _, n := range pulled.Notes {
		byUUID[n["uuid"].(string)] = n
	}
	if byUUID["v1"]["kind"] != "voice" || byUUID["v1"]["attachment_available"] != true {
		t.Fatalf("v1 = %v", byUUID["v1"])
	}
	if a := byUUID["v2"]["attachment"].(map[string]interface{}); a["mime"] != "audio/webm" || byUUID["v2"]["attachment_available"] != false {
		t.Fatalf("v2 = %v", byUUID["v2"])
	}
	if _, has := byUUID["t1"]["kind"]; has {
		t.Fatalf("text notes keep the v1 shape: %v", byUUID["t1"])
	}
	if _, has := byUUID["t1"]["attachment_available"]; has {
		t.Fatalf("text notes keep the v1 shape: %v", byUUID["t1"])
	}

	page := doReq(s, "GET", "/", "", sameOriginCookie(session)).Body.String()
	if !strings.Contains(page, `<audio controls preload="none" src="/api/attachments/`+sha+`"`) || !strings.Contains(page, "Audio not uploaded yet") {
		t.Fatal("timeline must show the player and the not-uploaded line")
	}
}

func TestPushRejectsBadAttachments(t *testing.T) {
	s, u, _ := pairingTestServer(t)
	tok := deviceToken(t, s, u)
	good := strings.Repeat("a", 64)
	for name, note := range map[string]string{
		"unknown kind":   `{"uuid":"x","body":"b","kind":"video"}`,
		"voice no file":  `{"uuid":"x","body":"b","kind":"voice"}`,
		"short sha":      `{"uuid":"x","body":"b","kind":"voice","attachment":{"sha256":"abc","mime":"audio/mp4","size":1}}`,
		"bad mime":       `{"uuid":"x","body":"b","kind":"voice","attachment":{"sha256":"` + good + `","mime":"video/mp4","size":1}}`,
		"ink not png":    `{"uuid":"x","body":"b","kind":"ink","attachment":{"sha256":"` + good + `","mime":"audio/mp4","size":1}}`,
		"voice png":      `{"uuid":"x","body":"b","kind":"voice","attachment":{"sha256":"` + good + `","mime":"image/png","size":1}}`,
		"too big":        `{"uuid":"x","body":"b","kind":"ink","attachment":{"sha256":"` + good + `","mime":"image/png","size":52428801}}`,
		"text with file": `{"uuid":"x","body":"b","attachment":{"sha256":"` + good + `","mime":"image/png","size":1}}`,
	} {
		w := doReq(s, "POST", "/api/sync/push", `{"notes":[{"uuid":"ok","body":"fine"},`+note+`]}`, bearer(tok))
		if w.Code != 400 || !strings.Contains(w.Body.String(), `"uuid":"x"`) {
			t.Errorf("%s: %d %s", name, w.Code, w.Body.String())
		}
	}
	if w := doReq(s, "GET", "/api/sync/pull?cursor=0", "", bearer(tok)); !strings.Contains(w.Body.String(), `"notes":[]`) {
		t.Fatalf("a rejected batch must store nothing: %s", w.Body.String())
	}
	ink := `{"notes":[{"uuid":"i1","body":"","kind":"ink","attachment":{"sha256":"` + good + `","mime":"image/png","size":2048}}]}`
	if w := doReq(s, "POST", "/api/sync/push", ink, bearer(tok)); !strings.Contains(w.Body.String(), `"inserted":1`) {
		t.Fatalf("ink note with no text = %s", w.Body.String())
	}
}

func registerSecond(t *testing.T, s *Server) (string, int64) {
	t.Helper()
	u, err := auth.Register(s.AuthDB, "second-user", "second-password")
	if err != nil {
		t.Fatal(err)
	}
	return deviceToken(t, s, &u), u.ID
}
