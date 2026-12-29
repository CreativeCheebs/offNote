package handler

import (
	"database/sql"
	"encoding/json"
	"net/http"
	"slices"

	"offnote-web/internal/auth"
	"offnote-web/internal/notes"
)

// These settings belong only to this user's web view. Keep the existing
// theme key and remember each reading theme's adjustments separately.
type theme struct {
	ID, Label, BrowserColor string
	Reading                 bool
}

var themes = []theme{
	{"system", "System", "", false},
	{"light", "Light", "#f8f7f4", false},
	{"dark", "Dark", "#1b1b21", false},
	{"paper", "Paper", "#e9e2d4", true},
	{"sage", "Sage", "#cdd3c7", true},
	{"night", "Night", "#1a1b1b", true},
}

type readingOptions struct {
	Size, Spacing, Face string
	Strong              bool
}

func defaultReading() readingOptions {
	return readingOptions{Size: "standard", Spacing: "relaxed", Face: "sans"}
}

func (o readingOptions) valid() bool {
	return slices.Contains([]string{"standard", "large", "extra-large"}, o.Size) &&
		slices.Contains([]string{"compact", "relaxed", "wide"}, o.Spacing) &&
		(o.Face == "sans" || o.Face == "serif")
}

type appearance struct {
	theme
	readingOptions
}

func (t theme) load(db *sql.DB) appearance {
	a := appearance{theme: t}
	if t.Reading {
		raw := notes.GetSetting(db, "reading."+t.ID, "")
		if json.Unmarshal([]byte(raw), &a.readingOptions) != nil || !a.valid() {
			a.readingOptions = defaultReading()
		}
	}
	return a
}

func loadAppearance(db *sql.DB) appearance {
	id := notes.GetSetting(db, "theme", "system")
	for _, t := range themes {
		if t.ID == id {
			return t.load(db)
		}
	}
	return themes[0].load(db)
}

func themeChoices(db *sql.DB) []appearance {
	choices := make([]appearance, 0, len(themes))
	for _, t := range themes {
		choices = append(choices, t.load(db))
	}
	return choices
}

func (s *Server) saveAppearance(w http.ResponseWriter, r *http.Request, u auth.User, db *sql.DB) {
	form := r.PostForm
	i := slices.IndexFunc(themes, func(t theme) bool { return t.ID == form.Get("theme") })
	if i < 0 {
		http.Error(w, "Choose a listed theme.", http.StatusBadRequest)
		return
	}
	t := themes[i]
	// Only the selected theme's controls count. A theme-only POST (including
	// a page loaded before an upgrade) keeps the saved reading options.
	var options []byte
	reset := form.Get("reset_reading") == "1"
	if t.Reading && (form.Has(t.ID+"_size") || reset) {
		o := defaultReading()
		if !reset {
			o = readingOptions{
				Size: form.Get(t.ID + "_size"), Spacing: form.Get(t.ID + "_spacing"),
				Face: form.Get(t.ID + "_face"), Strong: form.Get(t.ID+"_strong") == "1",
			}
			if !o.valid() {
				http.Error(w, "Choose one of the listed reading options.", http.StatusBadRequest)
				return
			}
		}
		options, _ = json.Marshal(o)
	}
	tx, err := db.Begin()
	if err == nil {
		err = notes.SetSetting(tx, "theme", t.ID)
		if err == nil && options != nil {
			err = notes.SetSetting(tx, "reading."+t.ID, string(options))
		}
		if err == nil {
			err = tx.Commit()
		} else {
			tx.Rollback()
		}
	}
	if err != nil {
		s.renderSettings(w, r, u, db, map[string]any{"Error": "Could not save appearance. Please try again."})
		return
	}
	http.Redirect(w, r, "/settings?appearance=saved#appearance", http.StatusSeeOther)
}
