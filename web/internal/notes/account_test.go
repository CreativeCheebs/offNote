package notes

import (
	"errors"
	"fmt"
	"os"
	"strings"
	"testing"

	"offnote-web/internal/db"
)

// A database written by web 1.3.0 (user_version 3) keeps its notes and
// gains the v4 columns and tables, with a .bak-v3 copy left beside it.
func TestMigrateV3KeepsNotes(t *testing.T) {
	dir := t.TempDir()
	path := fmt.Sprintf("%s/notes/user_%d.db", dir, 7)
	old, err := db.Migrate(path, steps[:3])
	if err != nil {
		t.Fatal(err)
	}
	if _, err := old.Exec(`INSERT INTO notes (created_at, body, uuid, updated_at) VALUES ('2026-01-01T00:00:00Z', 'kept', 'u-old', '2026-01-01T00:00:00Z')`); err != nil {
		t.Fatal(err)
	}
	old.Close()

	sqldb, err := Open(dir, 7)
	if err != nil {
		t.Fatal(err)
	}
	defer sqldb.Close()
	var v int
	sqldb.QueryRow(`PRAGMA user_version`).Scan(&v)
	if v != 4 {
		t.Fatalf("user_version = %d, want 4", v)
	}
	if _, err := os.Stat(path + ".bak-v3"); err != nil {
		t.Fatalf("backup before v4 missing: %v", err)
	}
	items, _, err := PullAfter(sqldb, 0, 10)
	if err != nil || len(items) != 1 || items[0].Body != "kept" || items[0].Kind != "" || items[0].Attachment != nil {
		t.Fatalf("migrated pull = %+v, %v", items, err)
	}
}

func TestAccountConfigCompareAndSwap(t *testing.T) {
	sqldb := userDB(t)
	if c, _ := GetAccountConfig(sqldb); c.Revision != 0 || c.YAML != "" {
		t.Fatalf("fresh = %+v", c)
	}
	if c, err := PutAccountConfig(sqldb, 0, "routing: {}\n"); err != nil || c.Revision != 1 {
		t.Fatalf("seed = %+v %v", c, err)
	}
	if _, err := PutAccountConfig(sqldb, 0, "routing: {}\n"); !errors.Is(err, ErrRevisionConflict) {
		t.Fatalf("second seed err = %v", err)
	}
	if _, err := PutAccountConfig(sqldb, 5, "routing: {}\n"); !errors.Is(err, ErrRevisionConflict) {
		t.Fatalf("future base err = %v", err)
	}
	if c, err := PutAccountConfig(sqldb, 1, "transcription: {}\n"); err != nil || c.Revision != 2 {
		t.Fatalf("update = %+v %v", c, err)
	}
}

func TestValidateAccountYAML(t *testing.T) {
	for _, ok := range []string{"", "  \n", "# only a comment\n", "{}", "routing: ~\n", "connections: []\nrouting: {default: a}\ntranscription: {model: m}\n"} {
		if err := ValidateAccountYAML(ok); err != nil {
			t.Errorf("%q rejected: %v", ok, err)
		}
	}
	for _, bad := range []string{"version: 1\n", "sync: {server_url: x}\n", "[1, 2]\n", "just text\n", "routing: {}\nrouting: {}\n", "1: x\n", "routing: [a]\n"} {
		if err := ValidateAccountYAML(bad); err == nil {
			t.Errorf("%q accepted", bad)
		}
	}
}

func TestApplyTranscriptionKeepsEverythingElse(t *testing.T) {
	doc := "connections:\n  - name: personal # main\n    type: markdown\n    path: notes\nrouting:\n  tags:\n    work: personal\ntranscription:\n  default_mode: ask\n  api_key: old\n"
	key := "0123"
	out, err := ApplyTranscription(doc, TranscriptionUpdate{BaseURL: "https://stt.example/v1", Model: "yes", APIKey: &key})
	if err != nil {
		t.Fatal(err)
	}
	for _, want := range []string{"# main", "work: personal", "default_mode: ask", `api_key: "0123"`, `model: "yes"`, `base_url: "https://stt.example/v1"`} {
		if !strings.Contains(out, want) {
			t.Fatalf("missing %q in:\n%s", want, out)
		}
	}
	if s := SummarizeAccount(out); s.Transcription.Model != "yes" || !s.Transcription.KeySaved || len(s.Connections) != 1 || len(s.Rules) != 1 {
		t.Fatalf("summary = %+v", s)
	}
	empty := ""
	out, _ = ApplyTranscription(out, TranscriptionUpdate{APIKey: &empty})
	if strings.Contains(out, "api_key") || strings.Contains(out, "base_url") || !strings.Contains(out, "default_mode") {
		t.Fatalf("clearing left:\n%s", out)
	}
	if out, _ = ApplyTranscription("", TranscriptionUpdate{Model: "m"}); ValidateAccountYAML(out) != nil || !strings.Contains(out, "transcription:") {
		t.Fatalf("fresh doc = %q", out)
	}
}

func TestValidateTranscriptionAddress(t *testing.T) {
	for _, bad := range []string{
		"transcription:\n  base_url: http://stt.example/v1\n",
		"transcription:\n  base_url: https://user:pw@stt.example/v1\n",
		"transcription:\n  base_url: stt.example\n",
	} {
		if err := ValidateAccountYAML(bad); err == nil {
			t.Errorf("%q accepted", bad)
		} else if strings.Contains(err.Error(), "stt.example") {
			t.Errorf("error quotes the document: %v", err)
		}
	}
	if err := ValidateAccountYAML("transcription:\n  base_url: https://stt.example/v1\n  model: m\n"); err != nil {
		t.Fatal(err)
	}
}

func TestValidateRejectsDeepOrHugeYAML(t *testing.T) {
	nest := func(levels int) string {
		return "routing: " + strings.Repeat("{a: ", levels) + "x" + strings.Repeat("}", levels) + "\n"
	}
	// document(0) > root(1) > first {a:(2) ... nest(n) puts the scalar at n+2.
	if err := ValidateAccountYAML(nest(14)); err != nil {
		t.Fatalf("depth 16 rejected: %v", err)
	}
	if err := ValidateAccountYAML(nest(15)); err == nil {
		t.Fatal("depth 17 accepted")
	}
	huge := "connections:\n" + strings.Repeat("  - {n: x}\n", 7000)
	if err := ValidateAccountYAML(huge); err == nil {
		t.Fatal("more than 20000 nodes accepted")
	}
	if err := ValidateAccountYAML("connections:\n" + strings.Repeat("  - {n: x}\n", 6000)); err != nil {
		t.Fatalf("18000 nodes rejected: %v", err)
	}
}

func TestRedactAccountYAML(t *testing.T) {
	doc := "connections:\n  - name: a\n    sidecar_token: t1\n    Access_Token: t2\ntranscription:\n  api_key: k\n  model: m\n"
	out, err := RedactAccountYAML(doc)
	if err != nil {
		t.Fatal(err)
	}
	if strings.Contains(out, "t1") || strings.Contains(out, "t2") || strings.Contains(out, "api_key") || !strings.Contains(out, "model: m") || !strings.Contains(out, "name: a") {
		t.Fatalf("redacted:\n%s", out)
	}
}
