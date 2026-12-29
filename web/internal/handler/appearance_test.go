package handler

import (
	"net/http"
	"net/url"
	"strings"
	"testing"

	"offnote-web/internal/notes"
)

func TestReadingThemes(t *testing.T) {
	s, user, session := pairingTestServer(t)
	db, err := notes.Open(s.DataDir, user.ID)
	if err != nil {
		t.Fatal(err)
	}
	defer db.Close()
	page := func(path string) string {
		t.Helper()
		w := doReq(s, "GET", path, "", sameOriginCookie(session))
		if w.Code != http.StatusOK || !strings.Contains(w.Body.String(), "</html>") {
			t.Fatalf("incomplete page at %s (status %d)", path, w.Code)
		}
		return w.Body.String()
	}
	post := func(body string, status int) {
		t.Helper()
		w := doReq(s, "POST", "/settings", body, func(r *http.Request) {
			sameOriginCookie(session)(r)
			r.Header.Set("Content-Type", "application/x-www-form-urlencoded")
		})
		if w.Code != status {
			t.Fatalf("settings POST got %d, want %d", w.Code, status)
		}
		if status == 303 && strings.Contains(body, "theme=") && !strings.HasSuffix(w.Header().Get("Location"), "#appearance") {
			t.Error("saving the theme should return to Appearance")
		}
	}

	if !strings.Contains(page("/"), `<html lang="en">`) {
		t.Fatal("default should follow the system")
	}
	post("page_size=50&auto_tag=1&embed_model=example", 303)
	for _, id := range []string{"paper", "sage", "night"} {
		post("theme="+id, 303)
		for _, path := range []string{"/", "/archive", "/inbox", "/tag/walk", "/settings", "/map", "/about"} {
			if !strings.Contains(page(path), `data-theme="`+id+`" data-reading="`+id+`" data-size="standard" data-spacing="relaxed" data-face="sans"`) {
				t.Errorf("missing %s defaults on %s", id, path)
			}
		}
	}
	post("theme=paper&paper_size=extra-large&paper_spacing=wide&paper_face=serif&paper_strong=1&sage_size=large", 303)
	post("theme=sage&sage_size=large&sage_spacing=compact&sage_face=sans", 303)
	post("theme=paper&page_size=10&auto_tag=0", 303)
	if !strings.Contains(page("/"), `data-size="extra-large" data-spacing="wide" data-face="serif" data-contrast="strong"`) {
		t.Error("switching themes lost the stored reading choices")
	}
	if notes.GetSetting(db, "page_size", "") != "50" || notes.GetSetting(db, "auto_tag", "") != "1" || notes.GetSetting(db, "embed_model", "") != "example" {
		t.Error("saving a theme overwrote search preferences")
	}
	post("theme="+url.QueryEscape(`unknown" onclick="`), 400)
	post("theme=night&night_size=bogus", 400)
	if loadAppearance(db).ID != "paper" {
		t.Error("invalid form changed the stored theme")
	}
	post("theme=paper&reset_reading=1", 303)
	if a := loadAppearance(db); a.ID != "paper" || a.readingOptions != defaultReading() {
		t.Error("reset did not restore Paper defaults")
	}
	post("theme=sage", 303)
	post("page_size=10", 303)
	if a := loadAppearance(db); a.ID != "sage" || a.Size != "large" || a.Spacing != "compact" || a.Strong {
		t.Error("reset or search settings changed the other profile")
	}
	for _, id := range []string{"light", "dark", "system"} {
		post("theme="+id, 303)
		if a := loadAppearance(db); a.ID != id || a.Reading || strings.Contains(page("/"), "data-reading=") {
			t.Errorf("legacy theme %s changed", id)
		}
	}
	if err := notes.SetSetting(db, "reading.sage", "invalid"); err != nil {
		t.Fatal(err)
	}
	post("theme=sage", 303)
	if loadAppearance(db).readingOptions != defaultReading() {
		t.Error("invalid local preferences should fall back to usable defaults")
	}
}
