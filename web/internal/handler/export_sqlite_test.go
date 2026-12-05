package handler

import (
	"bytes"
	"database/sql"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"testing"

	_ "modernc.org/sqlite"

	"offnote-web/internal/notes"
)

func openExported(t *testing.T, body []byte) *sql.DB {
	t.Helper()
	p := filepath.Join(t.TempDir(), "got.sqlite")
	if err := os.WriteFile(p, body, 0o600); err != nil {
		t.Fatal(err)
	}
	d, err := sql.Open("sqlite", p)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { d.Close() })
	return d
}

func TestExportSQLite(t *testing.T) {
	s, u, session := pairingTestServer(t)
	tok := deviceToken(t, s, u)
	audio := []byte("voice bytes for the export test")
	sha := shaOf(audio)
	missing := shaOf([]byte("never uploaded"))

	if c := doReq(s, "PUT", "/api/attachments/"+sha, string(audio), func(r *http.Request) {
		r.Header.Set("Content-Type", "audio/mp4")
		bearer(tok)(r)
	}).Code; c != http.StatusCreated {
		t.Fatalf("PUT = %d", c)
	}
	push := `{"notes":[
	 {"uuid":"v1","body":"","created_at":"2026-12-05T10:00:00Z","location":"","tags":[],"kind":"voice","attachment":{"sha256":"` + sha + `","mime":"audio/mp4","size":31}},
	 {"uuid":"v2","body":"lost","created_at":"2026-12-05T10:01:00Z","location":"","tags":[],"kind":"voice","attachment":{"sha256":"` + missing + `","mime":"audio/mp4","size":10}},
	 {"uuid":"t1","body":"plain text note","created_at":"2026-12-05T10:02:00Z","location":"","tags":[]}]}`
	if w := doReq(s, "POST", "/api/sync/push", push, bearer(tok)); w.Code != 200 {
		t.Fatalf("push = %d %s", w.Code, w.Body.String())
	}

	// Secrets that must never leave the server.
	const affine = "AFFINE-TOKEN-SECRET-9f3a"
	const vtt = "VTT-API-KEY-SECRET-77c1"
	udb, err := notes.Open(s.DataDir, u.ID)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := udb.Exec(`INSERT INTO account_config (id, revision, updated_at, yaml) VALUES (1, 1, '2026-12-05T00:00:00Z', ?)`,
		"connections:\n  - token: "+affine+"\ntranscription:\n  api_key: "+vtt+"\n"); err != nil {
		t.Fatal(err)
	}
	udb.Close()

	// A second account with its own note and file.
	otherTok, otherID := registerSecond(t, s)
	otherAudio := []byte("someone else's recording")
	otherSha := shaOf(otherAudio)
	doReq(s, "PUT", "/api/attachments/"+otherSha, string(otherAudio), func(r *http.Request) {
		r.Header.Set("Content-Type", "audio/mp4")
		bearer(otherTok)(r)
	})
	doReq(s, "POST", "/api/sync/push", `{"notes":[{"uuid":"o1","body":"other user private note","created_at":"2026-12-05T10:03:00Z","location":"","tags":[],"kind":"voice","attachment":{"sha256":"`+otherSha+`","mime":"audio/mp4","size":24}}]}`, bearer(otherTok))
	_ = otherID

	if w := doReq(s, "GET", "/export.sqlite", "", nil); w.Code == http.StatusOK {
		t.Fatalf("anonymous export = %d, want refusal", w.Code)
	}

	w := doReq(s, "GET", "/export.sqlite", "", sameOriginCookie(session))
	if w.Code != 200 {
		t.Fatalf("export = %d %s", w.Code, w.Body.String())
	}
	if cd := w.Header().Get("Content-Disposition"); !strings.HasPrefix(cd, `attachment; filename="offnote-export-`) || !strings.HasSuffix(cd, `.sqlite"`) {
		t.Fatalf("Content-Disposition = %q", cd)
	}
	if !strings.Contains(w.Header().Get("Cache-Control"), "no-store") {
		t.Fatalf("Cache-Control = %q", w.Header().Get("Cache-Control"))
	}
	body := w.Body.Bytes()
	for _, secret := range []string{affine, vtt, "second-password", "pairing-password", "other user private note", "someone else's recording"} {
		if bytes.Contains(body, []byte(secret)) {
			t.Fatalf("export contains %q", secret)
		}
	}

	d := openExported(t, body)
	var n int
	if err := d.QueryRow(`SELECT COUNT(*) FROM notes`).Scan(&n); err != nil || n != 3 {
		t.Fatalf("notes = %d, %v", n, err)
	}
	if err := d.QueryRow(`SELECT COUNT(*) FROM sqlite_master WHERE name IN ('account_config','users','sessions','devices')`).Scan(&n); err != nil || n != 0 {
		t.Fatalf("secret-bearing tables present: %d, %v", n, err)
	}
	var gotMime string
	var gotSize int
	var data []byte
	if err := d.QueryRow(`SELECT mime, size, data FROM files WHERE sha256 = ?`, sha).Scan(&gotMime, &gotSize, &data); err != nil {
		t.Fatalf("files row: %v", err)
	}
	if gotMime != "audio/mp4" || gotSize != len(audio) || shaOf(data) != sha || !bytes.Equal(data, audio) {
		t.Fatalf("files row = %q %d, sha %s", gotMime, gotSize, shaOf(data))
	}
	if err := d.QueryRow(`SELECT COUNT(*) FROM files`).Scan(&n); err != nil || n != 1 {
		t.Fatalf("files rows = %d, %v", n, err)
	}
	info := map[string]string{}
	rows, err := d.Query(`SELECT key, value FROM export_info`)
	if err != nil {
		t.Fatal(err)
	}
	for rows.Next() {
		var k, v string
		rows.Scan(&k, &v)
		info[k] = v
	}
	rows.Close()
	if info["server_version"] != Version || info["note_count"] != "3" || info["file_count"] != "1" || info["missing_count"] != "1" || info["exported_at"] == "" {
		t.Fatalf("export_info = %v", info)
	}

	// The temp area is cleaned up after streaming.
	left, _ := filepath.Glob(filepath.Join(s.DataDir, "tmp", "export-*"))
	if len(left) != 0 {
		t.Fatalf("temp export left behind: %v", left)
	}
}
