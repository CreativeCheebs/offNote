package handler

import (
	"database/sql"
	"encoding/json"
	"errors"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"

	"offnote-web/internal/auth"
	"offnote-web/internal/notes"
)

var accountGate = &loginGate{hits: map[string][]time.Time{}, limit: 60}

// requireDeviceOrSameOrigin accepts a native client's Bearer token, or a
// browser cookie only on a same-origin request. Responses are never cached.
func (s *Server) requireDeviceOrSameOrigin(g *loginGate, next func(http.ResponseWriter, *http.Request, auth.User, *sql.DB)) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		setNoStore(w)
		if !strings.HasPrefix(r.Header.Get("Authorization"), "Bearer ") && !sameOriginRequest(r) {
			writeJSON(w, http.StatusForbidden, map[string]string{"error": "same-origin request required"})
			return
		}
		s.requireAuthJSON(func(w http.ResponseWriter, r *http.Request, u auth.User, udb *sql.DB) {
			if rateLimitedUser(w, u, g) {
				return
			}
			next(w, r, u, udb)
		})(w, r)
	}
}

// apiGetAccountConfig returns the shared settings document. ?known=N
// answers 204 when the client already has revision N.
func (s *Server) apiGetAccountConfig(w http.ResponseWriter, r *http.Request, _ auth.User, udb *sql.DB) {
	setNoStore(w)
	cfg, err := notes.GetAccountConfig(udb)
	if err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]string{"error": "could not load account settings"})
		return
	}
	if k := r.URL.Query().Get("known"); k != "" {
		if n, err := strconv.ParseInt(k, 10, 64); err == nil && n == cfg.Revision {
			w.WriteHeader(http.StatusNoContent)
			return
		}
	}
	writeJSON(w, http.StatusOK, forReader(r, cfg))
}

// apiPutAccountConfig replaces the shared settings when base_revision is
// current; otherwise it answers 409 with the server's copy. The YAML is
// never logged.
func (s *Server) apiPutAccountConfig(w http.ResponseWriter, r *http.Request, _ auth.User, udb *sql.DB) {
	var in struct {
		BaseRevision *int64  `json:"base_revision"`
		YAML         *string `json:"yaml"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, notes.MaxAccountConfigBody)).Decode(&in); err != nil {
		var tooBig *http.MaxBytesError
		if errors.As(err, &tooBig) {
			writeJSON(w, http.StatusRequestEntityTooLarge, map[string]string{"error": "settings are larger than 256 KB"})
			return
		}
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "send {base_revision, yaml}"})
		return
	}
	if in.BaseRevision == nil || in.YAML == nil || *in.BaseRevision < 0 {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "send {base_revision, yaml}"})
		return
	}
	if err := notes.ValidateAccountYAML(*in.YAML); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": err.Error()})
		return
	}
	saved, err := notes.PutAccountConfig(udb, *in.BaseRevision, *in.YAML)
	if errors.Is(err, notes.ErrRevisionConflict) {
		cur, cerr := notes.GetAccountConfig(udb)
		if cerr != nil {
			writeJSON(w, http.StatusInternalServerError, map[string]string{"error": "could not load account settings"})
			return
		}
		writeJSON(w, http.StatusConflict, forReader(r, cur))
		return
	}
	if err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]string{"error": "could not save account settings"})
		return
	}
	writeJSON(w, http.StatusOK, map[string]interface{}{"revision": saved.Revision, "updated_at": saved.UpdatedAt})
}

// checkTranscriptionURL accepts only https base URLs without credentials:
// the key travels with every request to it.
func checkTranscriptionURL(raw string) error {
	if raw == "" {
		return nil
	}
	u, err := url.Parse(raw)
	if err != nil || u.Scheme != "https" || u.Host == "" {
		return errors.New("The voice-to-text address must start with https://.")
	}
	if u.User != nil {
		return errors.New("The voice-to-text address must not contain a username or password.")
	}
	return nil
}

// settingsTranscription saves the Voice to text form into the shared
// account settings, so every device receives it.
func (s *Server) settingsTranscription(w http.ResponseWriter, r *http.Request, u auth.User, udb *sql.DB) {
	setNoStore(w)
	if !sameOriginRequest(r) {
		http.Error(w, "Please save from the Settings page.", http.StatusForbidden)
		return
	}
	if err := r.ParseForm(); err != nil {
		http.Error(w, "Could not read the form.", http.StatusBadRequest)
		return
	}
	fail := func(msg string) {
		s.renderSettings(w, r, u, udb, map[string]interface{}{"VoiceError": msg})
	}
	cur, err := notes.GetAccountConfig(udb)
	if err != nil {
		fail("Could not load your settings. Try again in a moment.")
		return
	}
	// Saving here first would make this page's three fields the whole
	// account settings, and the first device to sign in would adopt them
	// instead of its own destinations.
	if cur.Revision == 0 {
		fail("Voice to text can be set here after your first desktop or phone signs in.")
		return
	}
	base, err := strconv.ParseInt(r.FormValue("base_revision"), 10, 64)
	if err != nil || base != cur.Revision {
		fail("Settings were changed on another device, so this page now shows those. Check them and save again.")
		return
	}
	baseURL := strings.TrimSpace(r.FormValue("base_url"))
	model := strings.TrimSpace(r.FormValue("model"))
	if err := checkTranscriptionURL(baseURL); err != nil {
		fail(err.Error())
		return
	}
	up := notes.TranscriptionUpdate{BaseURL: baseURL, Model: model}
	saved := notes.SummarizeAccount(cur.YAML).Transcription
	needKey := false
	if r.FormValue("clear_key") == "1" {
		// The Clear button's own form: keep the saved address and model.
		empty := ""
		up = notes.TranscriptionUpdate{BaseURL: saved.BaseURL, Model: saved.Model, APIKey: &empty}
	} else if key := strings.TrimSpace(r.FormValue("api_key")); key != "" {
		up.APIKey = &key
	} else if saved.KeySaved && urlHost(saved.BaseURL) != urlHost(baseURL) {
		// Never send a saved key to a different service than it was for.
		empty := ""
		up.APIKey = &empty
		needKey = true
	}
	doc, err := notes.ApplyTranscription(cur.YAML, up)
	if err == nil {
		err = notes.ValidateAccountYAML(doc)
	}
	if err != nil {
		fail("Could not update the saved settings.")
		return
	}
	if len(doc) > notes.MaxAccountConfigBody {
		fail("Settings are too large to save.")
		return
	}
	if _, err := notes.PutAccountConfig(udb, base, doc); err != nil {
		if errors.Is(err, notes.ErrRevisionConflict) {
			fail("Settings were changed on another device, so this page now shows those. Check them and save again.")
			return
		}
		fail("Could not save. Try again in a moment.")
		return
	}
	if needKey {
		http.Redirect(w, r, "/settings?voice=newkey#voice", http.StatusSeeOther)
		return
	}
	http.Redirect(w, r, "/settings?voice=1#voice", http.StatusSeeOther)
}

// urlHost is the lowercase host:port of raw, or "" when it has none.
func urlHost(raw string) string {
	u, err := url.Parse(raw)
	if err != nil {
		return ""
	}
	return strings.ToLower(u.Host)
}

// forReader hides tokens and API keys from browser sessions: only a device
// (Bearer) needs them to deliver notes and transcribe. A browser that
// writes the whole document back must re-enter them, so the web UI edits
// only the transcription fields through its own form.
func forReader(r *http.Request, cfg notes.AccountConfig) notes.AccountConfig {
	if strings.HasPrefix(r.Header.Get("Authorization"), "Bearer ") {
		return cfg
	}
	red, err := notes.RedactAccountYAML(cfg.YAML)
	if err != nil {
		red = ""
	}
	cfg.YAML = red
	cfg.SecretsHidden = true
	return cfg
}
