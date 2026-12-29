// Package handler wires HTTP routes to auth + notes. Pages are
// server-rendered Go templates; the filter form progressively enhances with
// htmx (vendored, no CDN) to swap just the notes list. JSON under /api/*
// reuses the same queries for future clients.
package handler

import (
	"database/sql"
	"embed"
	"encoding/json"
	"errors"
	"fmt"
	"html/template"
	"log"
	"math"
	"net"
	"net/http"
	"net/netip"
	"net/url"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"

	"offnote-web/internal/auth"
	webembed "offnote-web/internal/embed"
	"offnote-web/internal/notes"
)

//go:embed all:templates
var templatesFS embed.FS

type Server struct {
	AuthDB  *sql.DB
	DataDir string
	Tmpl    *template.Template
	Mux     *http.ServeMux
	// AttachmentQuota caps the bytes of stored attachments per account
	// (OFFNOTE_ATTACHMENT_QUOTA_MB, default 5 GB).
	AttachmentQuota int64
}

func New(authDB *sql.DB, dataDir string) (*Server, error) {
	tmpl, err := template.New("").Funcs(template.FuncMap{
		"isChecked": func(tags []string, name string) bool {
			for _, t := range tags {
				if t == name {
					return true
				}
			}
			return false
		},
		"add": func(a, b int) int { return a + b },
		// destType names a connection type in plain words.
		"destType": func(t string) string {
			switch t {
			case "markdown":
				return "Markdown folder"
			case "obsidian":
				return "Obsidian"
			case "logseq":
				return "Logseq"
			case "affine":
				return "AFFiNE"
			}
			return t
		},
		"dayLabel": func(createdAt string) string { return dayLabelAt(createdAt, time.Now()) },
		"clock":    clockOf,
		"urlquery": template.URLQueryEscaper,
		// Map bubbles: five per row, radius grows with the square root of
		// the note count so one busy place doesn't swallow the rest.
		"bubbleCX": func(i int) int { return 70 + (i%5)*115 },
		"bubbleCY": func(i int) int { return 80 + (i/5)*150 },
		"bubbleR": func(count int) int {
			r := 16 + int(10*math.Sqrt(float64(count-1)))
			if r < 16 {
				r = 16
			}
			if r > 60 {
				r = 60
			}
			return r
		},
		"version":   func() string { return Version },
		"parts":     notes.BodyParts,
		"queryKeep": func(f notes.Filter) string { return filterValues(f).Encode() },
		"queryDrop": func(f notes.Filter, key, value string) string {
			v := filterValues(f)
			v.Del(key)
			if key == "tag" {
				for _, tag := range f.Tags {
					if tag != value {
						v.Add("tag", tag)
					}
				}
			}
			return viewPath(f) + "?" + v.Encode()
		},
		"viewPath": viewPath,
		"filterLink": func(f notes.Filter, key string, value any) string {
			v := filterValues(f)
			v.Set(key, fmt.Sprint(value))
			return viewPath(f) + "?" + v.Encode()
		},
		"savedLink": func(query string) string { return "/?" + query },
		"previous":  func(f notes.Filter) int { return max(0, f.Offset-f.Limit) },
	}).ParseFS(templatesFS, "templates/*.html")
	if err != nil {
		return nil, err
	}
	s := &Server{AuthDB: authDB, DataDir: dataDir, Tmpl: tmpl, Mux: http.NewServeMux()}
	s.AttachmentQuota = attachmentQuotaFromEnv()
	sweepStaleUploads(filepath.Join(dataDir, "attachments"))
	s.routes()
	return s, nil
}

func (s *Server) routes() {
	m := s.Mux
	m.HandleFunc("GET /health", func(w http.ResponseWriter, r *http.Request) {
		w.Write([]byte("ok"))
	})
	m.HandleFunc("GET /static/", s.static)
	m.HandleFunc("GET /login", s.loginPage)
	m.HandleFunc("POST /login", s.loginPost)
	m.HandleFunc("GET /register", s.registerPage)
	m.HandleFunc("POST /register", s.registerPost)
	m.HandleFunc("POST /logout", s.logoutPost)

	m.HandleFunc("GET /", s.requireAuth(s.index))
	m.HandleFunc("GET /tag/{name}", s.requireAuth(s.tagView))
	m.HandleFunc("GET /inbox", s.requireAuth(s.inboxView))
	m.HandleFunc("GET /archive", s.requireAuth(s.archiveView))
	m.HandleFunc("GET /partials/notes", s.requireAuth(s.partialNotes))
	m.HandleFunc("POST /notes", s.requireAuth(s.createNote))
	m.HandleFunc("POST /notes/{id}/pin", s.requireAuth(s.pinNote))
	m.HandleFunc("POST /notes/{id}/unpin", s.requireAuth(s.unpinNote))
	m.HandleFunc("POST /notes/{id}/archive", s.requireAuth(s.archiveNote))
	m.HandleFunc("POST /notes/{id}/unarchive", s.requireAuth(s.unarchiveNote))
	m.HandleFunc("POST /searches", s.requireAuth(s.saveSearch))
	m.HandleFunc("POST /searches/{id}/delete", s.requireAuth(s.deleteSearch))
	m.HandleFunc("POST /prefs", s.requireAuth(s.prefsView))
	m.HandleFunc("GET /export", s.requireAuth(s.exportNotes))
	m.HandleFunc("GET /export.sqlite", s.requireAuth(s.exportSQLite))
	m.HandleFunc("GET /map", s.requireAuth(s.mapPage))
	m.HandleFunc("GET /about", s.requireAuth(s.aboutPage))
	m.HandleFunc("GET /settings", s.requireAuth(s.settingsPage))
	m.HandleFunc("POST /settings", s.requireAuth(s.settingsPost))
	m.HandleFunc("POST /settings/reindex", s.requireAuth(s.settingsReindex))
	m.HandleFunc("POST /logout-all", s.requireAuth(s.logoutAllPost))
	m.HandleFunc("GET /api/version", s.apiVersion)

	m.HandleFunc("POST /api/register", s.apiRegister)
	m.HandleFunc("POST /api/login", s.apiLogin)
	m.HandleFunc("POST /api/logout", s.apiLogout)
	m.HandleFunc("GET /api/me", s.requireAuthJSON(s.apiMe))
	m.HandleFunc("GET /api/notes", s.requireAuthJSON(s.apiNotes))
	m.HandleFunc("GET /api/tags", s.requireAuthJSON(s.apiTags))
	m.HandleFunc("GET /api/locations", s.requireAuthJSON(s.apiLocations))
	m.HandleFunc("GET /api/map", s.requireAuthJSON(s.apiMap))
	m.HandleFunc("GET /api/settings", s.requireAuthJSON(s.apiGetSettings))
	m.HandleFunc("PUT /api/settings", s.requireAuthJSON(s.apiPutSettings))
	m.HandleFunc("POST /api/sync/push", s.requireAuthJSON(s.apiSyncPush))
	m.HandleFunc("GET /api/sync/pull", s.requireAuthJSON(s.apiSyncPull))
	// A signed-in browser or authorized native client can mint a one-time
	// code; the native client redeems it without relying on the browser session.
	m.HandleFunc("POST /api/pair", s.requirePairingAuth(s.apiNewPairing))
	m.HandleFunc("POST /api/pair/redeem", s.apiRedeemPairing)
	m.HandleFunc("GET /api/devices", s.requireAuthJSON(s.apiDevices))
	m.HandleFunc("POST /api/devices", s.requireAuthJSON(s.apiMintDevice))
	m.HandleFunc("PUT /api/devices/{id}", s.requireBrowserMutationAuth(s.apiRenameDevice))
	m.HandleFunc("DELETE /api/devices/{id}", s.requirePairingAuth(s.apiRevokeDevice))
	m.HandleFunc("DELETE /api/device/self", s.apiRevokeSelf)

	// Account settings shared by every device (docs/ACCOUNT-SYNC-V2.md).
	m.HandleFunc("GET /api/account/config", s.requireAuthJSON(s.apiGetAccountConfig))
	m.HandleFunc("PUT /api/account/config", s.requireDeviceOrSameOrigin(accountGate, s.apiPutAccountConfig))
	m.HandleFunc("POST /settings/transcription", s.requireAuth(s.settingsTranscription))
	m.HandleFunc("POST /settings/transcription/test", s.requireAuth(s.settingsTranscriptionTest))
	// Voice recordings and drawings. GET also answers HEAD.
	m.HandleFunc("PUT /api/attachments/{sha256}", s.apiPutAttachment)
	m.HandleFunc("GET /api/attachments/{sha256}", s.requireAuthJSON(s.apiGetAttachment))
}

//go:embed all:static
var staticFS embed.FS

func (s *Server) static(w http.ResponseWriter, r *http.Request) {
	path := strings.TrimPrefix(r.URL.Path, "/static/")
	if strings.Contains(path, "..") || path == "" {
		http.NotFound(w, r)
		return
	}
	data, err := staticFS.ReadFile("static/" + path)
	if err != nil {
		http.NotFound(w, r)
		return
	}
	switch {
	case strings.HasSuffix(path, ".svg"):
		w.Header().Set("Content-Type", "image/svg+xml")
	case strings.HasSuffix(path, ".css"):
		w.Header().Set("Content-Type", "text/css; charset=utf-8")
	case strings.HasSuffix(path, ".js"):
		w.Header().Set("Content-Type", "text/javascript; charset=utf-8")
	}
	w.Header().Set("Cache-Control", "public, max-age=3600")
	w.Write(data)
}

// ------------------------------------------------------------------ sessions

const cookieName = "sid"

func (s *Server) currentUser(r *http.Request) (auth.User, *sql.DB, error) {
	// Native clients send their per-device token; browsers send the cookie.
	// Both resolve to the same user.
	var u auth.User
	var err error
	if h := r.Header.Get("Authorization"); strings.HasPrefix(h, "Bearer ") {
		u, err = auth.DeviceFromToken(s.AuthDB, strings.TrimPrefix(h, "Bearer "))
	} else if c, cerr := r.Cookie(cookieName); cerr == nil {
		u, err = auth.FromSession(s.AuthDB, c.Value)
	} else {
		err = cerr
	}
	if err != nil {
		return auth.User{}, nil, err
	}
	udb, err := notes.Open(s.DataDir, u.ID)
	if err != nil {
		return auth.User{}, nil, err
	}
	return u, udb, nil
}

func (s *Server) requireAuth(next func(http.ResponseWriter, *http.Request, auth.User, *sql.DB)) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		u, udb, err := s.currentUser(r)
		if err != nil {
			http.Redirect(w, r, "/login", http.StatusSeeOther)
			return
		}
		defer udb.Close()
		next(w, r, u, udb)
	}
}

func (s *Server) requireAuthJSON(next func(http.ResponseWriter, *http.Request, auth.User, *sql.DB)) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		u, udb, err := s.currentUser(r)
		if err != nil {
			writeJSON(w, http.StatusUnauthorized, map[string]string{"error": "unauthorized"})
			return
		}
		defer udb.Close()
		next(w, r, u, udb)
	}
}

// requirePairingAuth protects browser cookie requests with same-origin checks
// while preserving bearer-token access for native clients. CORS is not enabled.
func (s *Server) requirePairingAuth(next func(http.ResponseWriter, *http.Request, auth.User, *sql.DB)) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		setNoStore(w)
		if !strings.HasPrefix(r.Header.Get("Authorization"), "Bearer ") && !sameOriginRequest(r) {
			writeJSON(w, http.StatusForbidden, map[string]string{"error": "same-origin request required"})
			return
		}
		// Per account, not per address: clients behind one proxy or Docker
		// bridge address must not lock each other out.
		s.requireAuthJSON(func(w http.ResponseWriter, r *http.Request, u auth.User, udb *sql.DB) {
			if rateLimitedUser(w, u, pairingIssueGate) {
				return
			}
			next(w, r, u, udb)
		})(w, r)
	}
}

func (s *Server) requireBrowserMutationAuth(next func(http.ResponseWriter, *http.Request, auth.User, *sql.DB)) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		setNoStore(w)
		if r.Header.Get("Authorization") != "" || !sameOriginRequest(r) {
			writeJSON(w, http.StatusForbidden, map[string]string{"error": "same-origin browser session required"})
			return
		}
		s.requireAuthJSON(next)(w, r)
	}
}

func sameOriginRequest(r *http.Request) bool {
	if site := strings.ToLower(strings.TrimSpace(r.Header.Get("Sec-Fetch-Site"))); site != "" && site != "same-origin" {
		return false
	}
	origin := strings.TrimSpace(r.Header.Get("Origin"))
	if origin == "" {
		origin = strings.TrimSpace(r.Referer())
	}
	if origin == "" || r.Host == "" {
		return false
	}
	u, err := url.Parse(origin)
	if err != nil || (u.Scheme != "http" && u.Scheme != "https") || u.User != nil || u.Host == "" {
		return false
	}
	expectedScheme := "http"
	if r.TLS != nil || strings.EqualFold(strings.TrimSpace(strings.Split(r.Header.Get("X-Forwarded-Proto"), ",")[0]), "https") {
		expectedScheme = "https"
	}
	if !strings.EqualFold(u.Scheme, expectedScheme) || !strings.EqualFold(u.Host, r.Host) {
		return false
	}
	if r.Header.Get("Origin") != "" && (u.Path != "" || u.RawQuery != "" || u.Fragment != "") {
		return false
	}
	return true
}

func setNoStore(w http.ResponseWriter) {
	w.Header().Set("Cache-Control", "no-store, private")
	w.Header().Set("Pragma", "no-cache")
	w.Header().Set("X-Content-Type-Options", "nosniff")
}

func writeJSON(w http.ResponseWriter, code int, v interface{}) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(code)
	json.NewEncoder(w).Encode(v)
}

func setSession(w http.ResponseWriter, token string) {
	http.SetCookie(w, &http.Cookie{
		Name:     cookieName,
		Value:    token,
		Path:     "/",
		HttpOnly: true,
		SameSite: http.SameSiteLaxMode,
		Expires:  time.Now().UTC().Add(30 * 24 * time.Hour),
		// LAN box over plain HTTP: Secure would stop the cookie working.
		// Terminate TLS in front (tailscale serve, reverse proxy) if exposed.
	})
}

// ------------------------------------------------------------------ auth pages

func (s *Server) loginPage(w http.ResponseWriter, r *http.Request) {
	if _, _, err := s.currentUser(r); err == nil {
		http.Redirect(w, r, "/", http.StatusSeeOther)
		return
	}
	s.render(w, "login.html", map[string]interface{}{"Title": "Sign in", "Mode": "login"})
}

func (s *Server) registerPage(w http.ResponseWriter, r *http.Request) {
	if _, _, err := s.currentUser(r); err == nil {
		http.Redirect(w, r, "/", http.StatusSeeOther)
		return
	}
	var count int
	s.AuthDB.QueryRow(`SELECT COUNT(*) FROM users`).Scan(&count)
	s.render(w, "login.html", map[string]interface{}{"Title": "Create account", "Mode": "register", "First": count == 0})
}

func (s *Server) loginPost(w http.ResponseWriter, r *http.Request) {
	if rateLimited(w, r) {
		return
	}
	u, err := auth.Login(s.AuthDB, r.FormValue("username"), r.FormValue("password"))
	if err != nil {
		s.render(w, "login.html", map[string]interface{}{"Title": "Sign in", "Mode": "login", "Error": err.Error()})
		return
	}
	token, err := auth.NewSession(s.AuthDB, u.ID)
	if err != nil {
		s.render(w, "login.html", map[string]interface{}{"Title": "Sign in", "Mode": "login", "Error": "could not start a session"})
		return
	}
	setSession(w, token)
	http.Redirect(w, r, "/", http.StatusSeeOther)
}

func (s *Server) registerPost(w http.ResponseWriter, r *http.Request) {
	if rateLimited(w, r) {
		return
	}
	u, err := auth.Register(s.AuthDB, r.FormValue("username"), r.FormValue("password"))
	if err != nil {
		var count int
		s.AuthDB.QueryRow(`SELECT COUNT(*) FROM users`).Scan(&count)
		s.render(w, "login.html", map[string]interface{}{"Title": "Create account", "Mode": "register", "First": count == 0, "Error": err.Error()})
		return
	}
	token, err := auth.NewSession(s.AuthDB, u.ID)
	if err != nil {
		http.Redirect(w, r, "/login", http.StatusSeeOther)
		return
	}
	setSession(w, token)
	http.Redirect(w, r, "/", http.StatusSeeOther)
}

func (s *Server) logoutAllPost(w http.ResponseWriter, r *http.Request, u auth.User, _ *sql.DB) {
	if err := auth.EndAllSessions(s.AuthDB, u.ID); err != nil {
		http.Error(w, "Could not sign out everywhere.", http.StatusInternalServerError)
		return
	}
	http.SetCookie(w, &http.Cookie{Name: cookieName, Path: "/", MaxAge: -1})
	http.Redirect(w, r, "/login", http.StatusSeeOther)
}

func (s *Server) apiVersion(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, 200, map[string]string{"version": Version})
}

func (s *Server) logoutPost(w http.ResponseWriter, r *http.Request) {
	if c, err := r.Cookie(cookieName); err == nil {
		auth.EndSession(s.AuthDB, c.Value)
	}
	http.SetCookie(w, &http.Cookie{Name: cookieName, Path: "/", MaxAge: -1})
	http.Redirect(w, r, "/login", http.StatusSeeOther)
}

// ------------------------------------------------------------------ pages

type pageData struct {
	Title         string
	Appearance    appearance
	User          auth.User
	Tags          []notes.TagCount
	Pinned        []notes.Note
	Searches      []notes.SavedSearch
	Surprise      *notes.Note
	ViewName      string // "inbox" | "archive" | "" — context chip on those pages
	Cal           *Calendar
	Columns       int
	Order         string
	Filter        notes.Filter
	Notes         []notes.Note
	Total         int
	PageCount     int
	HasMore       bool
	Single        string
	Error         string
	Draft         string // composer text kept after a failed save
	DraftLocation string
	Saved         bool  // ?saved=1: show the "Saved" toast once
	UndoID        int64 // ?archived=ID: show the "Archived. Undo" toast
	Extra         map[string]interface{}
}

// Calendar is the sidebar mini month: blanks pad the first week
// (Monday-start), days carry note counts and keep-the-filter links.
type Calendar struct {
	Open   bool // keep the sidebar <details> open while a month or day is picked
	Title  string
	Prev   string // YYYY-MM
	Next   string // YYYY-MM
	Blanks []int
	Days   []CalDay
}

type CalDay struct {
	Day      int
	Date     string // YYYY-MM-DD
	Count    int
	Selected bool
	Today    bool
	URL      string
}

func buildCalendar(udb *sql.DB, f notes.Filter, calParam string) *Calendar {
	now := time.Now().UTC()
	year, month := now.Year(), now.Month()
	if len(calParam) == 7 {
		if y, err := strconv.Atoi(calParam[:4]); err == nil {
			if m, err := strconv.Atoi(calParam[5:]); err == nil && m >= 1 && m <= 12 {
				year, month = y, time.Month(m)
			}
		}
	}
	first := time.Date(year, month, 1, 0, 0, 0, 0, time.UTC)
	offset := (int(first.Weekday()) + 6) % 7 // Monday-start
	daysIn := time.Date(year, month+1, 0, 0, 0, 0, 0, time.UTC).Day()
	prefix := fmt.Sprintf("%04d-%02d", year, int(month))
	counts := map[string]int{}
	rows, err := udb.Query(`SELECT substr(created_at, 1, 10), COUNT(*) FROM notes WHERE created_at LIKE ? GROUP BY 1`, prefix+"%")
	if err == nil {
		defer rows.Close()
		for rows.Next() {
			var day string
			var n int
			if rows.Scan(&day, &n) == nil {
				counts[day] = n
			}
		}
	}
	today := now.Format("2006-01-02")
	cal := &Calendar{
		Title:  first.Format("January 2006"),
		Prev:   first.AddDate(0, -1, 0).Format("2006-01"),
		Next:   first.AddDate(0, 1, 0).Format("2006-01"),
		Blanks: make([]int, offset),
		Open:   calParam != "" || f.Date != "",
	}
	for d := 1; d <= daysIn; d++ {
		date := fmt.Sprintf("%s-%02d", prefix, d)
		cal.Days = append(cal.Days, CalDay{
			Day: d, Date: date, Count: counts[date],
			Selected: f.Date == date, Today: date == today,
			URL: dayURL(f, date),
		})
	}
	return cal
}

// Build complete local URLs. Inserting an encoded query after a literal
// '?' in html/template would escape its separators a second time.
func viewPath(f notes.Filter) string {
	if f.ArchivedOnly {
		return "/archive"
	}
	if f.Untagged {
		return "/inbox"
	}
	return "/"
}

func filterValues(f notes.Filter) url.Values {
	v := url.Values{}
	for _, t := range f.Tags {
		v.Add("tag", t)
	}
	if f.Query != "" {
		v.Set("q", f.Query)
	}
	if f.Near != "" {
		v.Set("near", f.Near)
	}
	if f.Date != "" {
		v.Set("date", f.Date)
	}
	if f.Mode == "semantic" {
		v.Set("mode", f.Mode)
	}
	if f.Untagged {
		v.Set("untagged", "1")
	}
	return v
}

func dayURL(f notes.Filter, date string) string {
	f.Date = date
	return viewPath(f) + "?" + filterValues(f).Encode()
}

func (s *Server) filterFrom(r *http.Request, singleTag string) notes.Filter {
	q := r.URL.Query()
	tags := q["tag"]
	if singleTag != "" {
		tags = []string{singleTag}
	}
	mode := q.Get("mode")
	if mode != "semantic" {
		mode = "keyword"
	}
	return notes.Filter{
		Tags:         tags,
		Date:         q.Get("date"),
		Query:        q.Get("q"),
		Near:         q.Get("near"),
		Mode:         mode,
		Limit:        intQuery(q.Get("limit"), 20),
		Offset:       intQuery(q.Get("offset"), 0),
		Untagged:     q.Get("untagged") == "1",
		Surprise:     q.Get("surprise") == "1",
		WithArchived: q.Get("q") != "",
	}
}

// Version is shown on the About page and /api/version. Semantic versioning:
// new features bump MINOR, fixes PATCH, breaking format changes MAJOR.
// Change notes live in web/CHANGELOG.md.
const Version = "1.7.0"

// loginGate is a per-IP fixed window for login and other sensitive actions.
// bcrypt is deliberately slow, so unbounded guessing is also a CPU-DoS.
type loginGate struct {
	mu    sync.Mutex
	hits  map[string][]time.Time
	limit int
}

var gate = &loginGate{hits: map[string][]time.Time{}, limit: 10}
var syncGate = &loginGate{hits: map[string][]time.Time{}, limit: 60}
var pairingIssueGate = &loginGate{hits: map[string][]time.Time{}, limit: 5}
var pairingIssueUserGate = &loginGate{hits: map[string][]time.Time{}, limit: 10}

// allow records one hit for key (an IP or "user:<id>") and reports whether
// it is under the per-minute limit. Keys with no recent hits are dropped,
// and a large map is swept so one-off addresses cannot grow it forever.
func (g *loginGate) allow(key string) bool {
	g.mu.Lock()
	defer g.mu.Unlock()
	now := time.Now()
	if len(g.hits) > 1024 {
		for k, times := range g.hits {
			if len(times) == 0 || now.Sub(times[len(times)-1]) >= time.Minute {
				delete(g.hits, k)
			}
		}
	}
	keep := g.hits[key][:0]
	for _, t := range g.hits[key] {
		if now.Sub(t) < time.Minute {
			keep = append(keep, t)
		}
	}
	if len(keep) >= g.limit {
		g.hits[key] = keep
		return false
	}
	g.hits[key] = append(keep, now)
	return true
}

// trustedProxies lists the reverse proxies (OFFNOTE_TRUSTED_PROXIES, a
// comma list of IPs or CIDRs) whose X-Forwarded-For header is believed.
// Empty means the header is ignored and the socket address is the client.
var trustedProxies = parseTrustedProxies(os.Getenv("OFFNOTE_TRUSTED_PROXIES"))

func parseTrustedProxies(raw string) []netip.Prefix {
	var out []netip.Prefix
	for _, part := range strings.Split(raw, ",") {
		part = strings.TrimSpace(part)
		if part == "" {
			continue
		}
		if p, err := netip.ParsePrefix(part); err == nil {
			out = append(out, p.Masked())
		} else if a, err := netip.ParseAddr(part); err == nil {
			out = append(out, netip.PrefixFrom(a.Unmap(), a.Unmap().BitLen()))
		} else {
			log.Printf("OFFNOTE_TRUSTED_PROXIES: ignoring an entry that is not an IP or CIDR")
		}
	}
	return out
}

func isTrustedProxy(ip string) bool {
	a, err := netip.ParseAddr(ip)
	if err != nil {
		return false
	}
	a = a.Unmap()
	for _, p := range trustedProxies {
		if p.Contains(a) {
			return true
		}
	}
	return false
}

// clientIP is the socket peer, unless that peer is a trusted proxy: then
// X-Forwarded-For is read right to left and the first address that is not
// itself a trusted proxy is the client.
func clientIP(r *http.Request) string {
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		host = r.RemoteAddr
	}
	if !isTrustedProxy(host) {
		return host
	}
	hops := strings.Split(strings.Join(r.Header.Values("X-Forwarded-For"), ","), ",")
	for i := len(hops) - 1; i >= 0; i-- {
		hop := strings.TrimSpace(hops[i])
		if hop == "" {
			continue
		}
		if !isTrustedProxy(hop) {
			if _, err := netip.ParseAddr(hop); err == nil {
				return hop
			}
			return host
		}
	}
	return host
}

func rateLimited(w http.ResponseWriter, r *http.Request) bool {
	return rateLimitedBy(w, r, gate)
}

func rateLimitedBy(w http.ResponseWriter, r *http.Request, g *loginGate) bool {
	if g.allow(clientIP(r)) {
		return false
	}
	w.Header().Set("Retry-After", "60")
	http.Error(w, "Too many attempts - wait a minute and try again.", http.StatusTooManyRequests)
	return true
}

// rateLimitedUser limits a signed-in account, not an address: behind a
// Docker bridge or proxy every client can share one address, and one busy
// account must not lock the others out.
func rateLimitedUser(w http.ResponseWriter, u auth.User, g *loginGate) bool {
	if g.allow("user:" + strconv.FormatInt(u.ID, 10)) {
		return false
	}
	w.Header().Set("Retry-After", "60")
	writeJSON(w, http.StatusTooManyRequests, map[string]string{"error": "Too many requests - wait a minute and try again."})
	return true
}

// embedSettings returns the configured endpoint, or "" when semantic
// search is off.
func embedSettings(udb *sql.DB) (baseURL, model string) {
	return notes.GetSetting(udb, "embed_url", ""), notes.GetSetting(udb, "embed_model", "")
}

// checkEmbedURL keeps the server-side fetch honest: http(s) only, no
// credentials in the URL, and never the cloud metadata address. LAN hosts
// stay allowed — that is where self-hosted embedding servers live.
func checkEmbedURL(raw string) error {
	if raw == "" {
		return nil
	}
	u, err := url.Parse(raw)
	if err != nil || (u.Scheme != "http" && u.Scheme != "https") || u.Host == "" {
		return fmt.Errorf("the embeddings URL must start with http:// or https://")
	}
	if u.User != nil {
		return fmt.Errorf("the embeddings URL must not contain a username or password")
	}
	host := u.Hostname()
	if host == "169.254.169.254" || host == "0.0.0.0" {
		return fmt.Errorf("that embeddings host is not allowed")
	}
	return nil
}

func intQuery(v string, def int) int {
	n, err := strconv.Atoi(v)
	if err != nil || n < 0 {
		return def
	}
	return n
}

func (s *Server) index(w http.ResponseWriter, r *http.Request, u auth.User, udb *sql.DB) {
	s.listPage(w, r, u, udb, "index.html", notes.Filter{}, "")
}

func (s *Server) tagView(w http.ResponseWriter, r *http.Request, u auth.User, udb *sql.DB) {
	name := r.PathValue("name")
	s.listPage(w, r, u, udb, "tag.html", notes.Filter{}, name)
}

// inboxView is the uncategorized triage list: notes with no tags at all.
func (s *Server) inboxView(w http.ResponseWriter, r *http.Request, u auth.User, udb *sql.DB) {
	f := s.filterFrom(r, "")
	f.Untagged = true
	s.listPageWith(w, r, u, udb, "index.html", f, "", "Inbox - untagged notes", "inbox")
}

// archiveView lists only archived notes; they stay out of every other list.
func (s *Server) archiveView(w http.ResponseWriter, r *http.Request, u auth.User, udb *sql.DB) {
	f := s.filterFrom(r, "")
	f.ArchivedOnly = true
	s.listPageWith(w, r, u, udb, "index.html", f, "", "Archive", "archive")
}

// prefsView stores timeline density + order from the sidebar controls.
func (s *Server) prefsView(w http.ResponseWriter, r *http.Request, _ auth.User, udb *sql.DB) {
	columns := intQuery(r.FormValue("columns"), 1)
	if columns < 1 || columns > 3 {
		columns = 1
	}
	order := r.FormValue("order")
	if order != "asc" {
		order = "desc"
	}
	notes.SetSetting(udb, "view_columns", strconv.Itoa(columns))
	notes.SetSetting(udb, "view_order", order)
	http.Redirect(w, r, backTo(r), http.StatusSeeOther)
}

func idParam(r *http.Request) (int64, bool) {
	id, err := strconv.ParseInt(r.PathValue("id"), 10, 64)
	return id, err == nil && id > 0
}

// backTo returns the Referer as a local path+query. A Referer naming
// another host (or unparseable) falls back to "/", so it cannot be used as
// an open redirect.
func backTo(r *http.Request) string {
	u, err := url.Parse(r.Header.Get("Referer"))
	if err != nil || r.Header.Get("Referer") == "" || (u.Host != "" && u.Host != r.Host) {
		return "/"
	}
	if u.Scheme != "" && u.Scheme != "http" && u.Scheme != "https" {
		return "/"
	}
	if uri := u.RequestURI(); strings.HasPrefix(uri, "/") && !strings.HasPrefix(uri, "//") {
		return uri
	}
	return "/"
}

// backToWithout is backTo minus the named query keys, so one-shot toast
// params (?saved, ?archived) do not survive the next redirect.
func backToWithout(r *http.Request, keys ...string) string {
	u, err := url.Parse(backTo(r))
	if err != nil {
		return "/"
	}
	q := u.Query()
	for _, k := range keys {
		q.Del(k)
	}
	u.RawQuery = q.Encode()
	return u.String()
}

// parseNoteTime reads the stored created_at formats. Zone-less values are
// UTC (SQLite's default). The result is in loc.
func parseNoteTime(s string, loc *time.Location) (time.Time, bool) {
	s = strings.TrimSpace(s)
	if t, err := time.Parse(time.RFC3339, s); err == nil {
		return t.In(loc), true
	}
	for _, layout := range []string{"2006-01-02 15:04:05", "2006-01-02T15:04:05"} {
		if t, err := time.ParseInLocation(layout, s, time.UTC); err == nil {
			return t.In(loc), true
		}
	}
	return time.Time{}, false
}

// dayLabelAt names the day a note was taken relative to now: "Today",
// "Yesterday", or "Mon 2 Jan" (plus the year when it is not this one).
// Unparseable input gives "".
func dayLabelAt(createdAt string, now time.Time) string {
	t, ok := parseNoteTime(createdAt, now.Location())
	if !ok {
		return ""
	}
	ty, tm, td := t.Date()
	ny, nm, nd := now.Date()
	day := time.Date(ty, tm, td, 0, 0, 0, 0, now.Location())
	today := time.Date(ny, nm, nd, 0, 0, 0, 0, now.Location())
	switch {
	case day.Equal(today):
		return "Today"
	case day.Equal(today.AddDate(0, 0, -1)):
		return "Yesterday"
	case ty != ny:
		return t.Format("Mon 2 Jan 2006")
	}
	return t.Format("Mon 2 Jan")
}

// clockOf is the HH:MM of a note in server local time, or the raw string
// when it cannot be parsed.
func clockOf(createdAt string) string {
	t, ok := parseNoteTime(createdAt, time.Local)
	if !ok {
		return createdAt
	}
	return t.Format("15:04")
}

func (s *Server) pinNote(w http.ResponseWriter, r *http.Request, _ auth.User, udb *sql.DB) {
	if id, ok := idParam(r); ok {
		notes.Pin(udb, id)
	}
	http.Redirect(w, r, backToWithout(r, "saved", "archived"), http.StatusSeeOther)
}

func (s *Server) unpinNote(w http.ResponseWriter, r *http.Request, _ auth.User, udb *sql.DB) {
	if id, ok := idParam(r); ok {
		notes.Unpin(udb, id)
	}
	http.Redirect(w, r, backToWithout(r, "saved", "archived"), http.StatusSeeOther)
}

func (s *Server) archiveNote(w http.ResponseWriter, r *http.Request, _ auth.User, udb *sql.DB) {
	dest := backToWithout(r, "saved")
	if id, ok := idParam(r); ok {
		notes.Archive(udb, id)
		if u, err := url.Parse(dest); err == nil {
			q := u.Query()
			q.Set("archived", strconv.FormatInt(id, 10))
			u.RawQuery = q.Encode()
			dest = u.String()
		}
	}
	http.Redirect(w, r, dest, http.StatusSeeOther)
}

func (s *Server) unarchiveNote(w http.ResponseWriter, r *http.Request, _ auth.User, udb *sql.DB) {
	if id, ok := idParam(r); ok {
		notes.Unarchive(udb, id)
	}
	http.Redirect(w, r, backToWithout(r, "saved", "archived"), http.StatusSeeOther)
}

func (s *Server) aboutPage(w http.ResponseWriter, r *http.Request, u auth.User, udb *sql.DB) {
	s.render(w, "about.html", map[string]interface{}{
		"Title": "About", "Appearance": loadAppearance(udb), "User": u, "Version": Version,
	})
}

func (s *Server) saveSearch(w http.ResponseWriter, r *http.Request, _ auth.User, udb *sql.DB) {
	if err := r.ParseForm(); err != nil {
		http.Error(w, "Could not read the form.", http.StatusBadRequest)
		return
	}
	// The client sends the current filter as one query string (it reads it
	// off the address bar, which htmx keeps in sync). Only known filter keys
	// are kept, and paging is stripped so reruns start at page one.
	raw := strings.TrimPrefix(strings.TrimSpace(r.FormValue("query")), "?")
	parsed, err := url.ParseQuery(raw)
	if err != nil {
		http.Error(w, "That filter could not be saved.", http.StatusBadRequest)
		return
	}
	keep := url.Values{}
	for _, t := range parsed["tag"] {
		if t != "" {
			keep.Add("tag", t)
		}
	}
	for _, k := range []string{"q", "date", "near", "mode", "untagged"} {
		if val := parsed.Get(k); val != "" && val != "keyword" {
			keep.Set(k, val)
		}
	}
	if err := notes.SaveSearch(udb, r.FormValue("name"), keep.Encode()); err != nil {
		http.Error(w, err.Error(), http.StatusBadRequest)
		return
	}
	http.Redirect(w, r, backTo(r), http.StatusSeeOther)
}

func (s *Server) deleteSearch(w http.ResponseWriter, r *http.Request, _ auth.User, udb *sql.DB) {
	if id, ok := idParam(r); ok {
		notes.DeleteSearch(udb, id)
	}
	http.Redirect(w, r, backTo(r), http.StatusSeeOther)
}

// exportNotes downloads every note as one JSON file: body, tags, dates,
// places and archive flags. Attachments are a later round.
func (s *Server) exportNotes(w http.ResponseWriter, r *http.Request, u auth.User, udb *sql.DB) {
	rows, err := notes.ExportAll(udb)
	if err != nil {
		http.Error(w, "Could not build the export.", http.StatusInternalServerError)
		return
	}
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Content-Disposition", `attachment; filename="offnote-export-`+time.Now().UTC().Format("2006-01-02")+`.json"`)
	json.NewEncoder(w).Encode(map[string]interface{}{
		"exported_by": u.Username,
		"exported_at": time.Now().UTC().Format(time.RFC3339),
		"version":     1,
		"notes":       rows,
	})
}

func (s *Server) listPage(w http.ResponseWriter, r *http.Request, u auth.User, udb *sql.DB, tmpl string, _ notes.Filter, single string) {
	f := s.filterFrom(r, single)
	title := "Notes"
	if single != "" {
		title = "#" + single
	}
	s.listPageWith(w, r, u, udb, tmpl, f, single, title, "")
}

func (s *Server) listPageWith(w http.ResponseWriter, r *http.Request, u auth.User, udb *sql.DB, tmpl string, f notes.Filter, single, title, view string) {
	s.render(w, tmpl, s.listData(r, u, udb, f, single, title, view))
}

// listData builds the page model shared by every timeline view.
func (s *Server) listData(r *http.Request, u auth.User, udb *sql.DB, f notes.Filter, single, title, view string) pageData {
	if r.URL.Query().Get("limit") == "" {
		f.Limit = intQuery(notes.GetSetting(udb, "page_size", "20"), 20)
	}
	tags, _ := notes.TagCounts(udb)
	var pinned []notes.Note
	if view == "" && len(f.Tags) == 0 && !f.Untagged && f.Date == "" && f.Query == "" && f.Near == "" && f.Offset == 0 {
		pinned, _ = notes.PinnedSection(udb, 8)
		s.markListed(u.ID, pinned)
	}
	searches, _ := notes.SavedSearches(udb)
	columns := intQuery(notes.GetSetting(udb, "view_columns", "1"), 1)
	if columns < 1 || columns > 3 {
		columns = 1
	}
	order := notes.GetSetting(udb, "view_order", "desc")
	if order != "asc" {
		order = "desc"
	}
	f.Order = order
	data := pageData{Title: title, Appearance: loadAppearance(udb),
		User: u, Tags: tags, Pinned: pinned, Searches: searches, Cal: buildCalendar(udb, f, r.URL.Query().Get("cal")),
		Columns: columns, Order: order, Single: single, ViewName: view}
	data.Saved = r.URL.Query().Get("saved") == "1"
	if id, err := strconv.ParseInt(r.URL.Query().Get("archived"), 10, 64); err == nil && id > 0 {
		data.UndoID = id
	}
	// Surprise box: one random match above the normal list, which keeps
	// the same filters underneath.
	if f.Surprise {
		sf := f
		if items, _, err := notes.List(udb, sf); err == nil && len(items) > 0 {
			s.markListed(u.ID, items)
			data.Surprise = &items[0]
		}
		f.Surprise = false
	}
	items, total, err := s.searchNotes(udb, &f, &data)
	s.markListed(u.ID, items)
	data.PageCount = len(items)
	// Pinned cards already shown at the top still count toward the page.
	if len(pinned) > 0 {
		shown := make(map[int64]bool, len(pinned))
		for _, n := range pinned {
			shown[n.ID] = true
		}
		rest := items[:0]
		for _, n := range items {
			if !shown[n.ID] {
				rest = append(rest, n)
			}
		}
		items = rest
	}
	data.Filter, data.Notes, data.Total = f, items, total
	data.HasMore = f.Offset+f.Limit < total
	if err != nil {
		data.Error = "Could not load notes."
	}
	return data
}

// searchNotes runs one box over words and meanings: keyword (FTS) matches
// come first, then semantic neighbours the words missed. Without an
// embeddings endpoint it is keyword-only; when the endpoint fails it says
// so and still shows the keyword results.
func (s *Server) searchNotes(udb *sql.DB, f *notes.Filter, data *pageData) ([]notes.Note, int, error) {
	if f.Query == "" {
		return notes.List(udb, *f)
	}
	baseURL, model := embedSettings(udb)
	if baseURL == "" || model == "" {
		return notes.List(udb, *f)
	}
	vecs, err := webembed.Fetch(baseURL, model, []string{f.Query})
	if err != nil || len(vecs) == 0 {
		data.Error = "Meaning search did not answer (" + errMessage(err) + ") - showing word matches."
		return notes.List(udb, *f)
	}
	kf := *f
	kf.Limit = 500
	kf.Offset = 0
	kwItems, _, err := notes.List(udb, kf)
	if err != nil {
		return nil, 0, err
	}
	qf := *f
	ranked, err := notes.SemanticCandidates(udb, qf, vecs[0])
	if err != nil {
		return nil, 0, err
	}
	merged := notes.MergeRanked(kwItems, ranked)
	total := len(merged)
	start := f.Offset
	if start > total {
		start = total
	}
	end := start + f.Limit
	if end > total {
		end = total
	}
	return merged[start:end], total, nil
}

func errMessage(err error) string {
	if err == nil {
		return "empty reply"
	}
	return err.Error()
}

func (s *Server) partialNotes(w http.ResponseWriter, r *http.Request, u auth.User, udb *sql.DB) {
	f := s.filterFrom(r, "")
	data := pageData{}
	items, total, err := s.searchNotes(udb, &f, &data)
	if err != nil {
		http.Error(w, "Could not load notes.", http.StatusInternalServerError)
		return
	}
	s.markListed(u.ID, items)
	data.Filter = f
	if data.Error != "" {
		// The htmx fragment has no error slot: log it server-side and serve
		// the (fallback) results.
		log.Printf("search notice for %s: %s", u.Username, data.Error)
	}
	// The fragment file defines "noteslist"; its own file template is empty.
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	if err := s.Tmpl.ExecuteTemplate(w, "noteslist", map[string]interface{}{
		"Notes": items, "Total": total, "PageCount": len(items), "HasMore": f.Offset+f.Limit < total, "Filter": f,
	}); err != nil {
		http.Error(w, "Could not load notes.", http.StatusInternalServerError)
	}
}

func (s *Server) createNote(w http.ResponseWriter, r *http.Request, u auth.User, udb *sql.DB) {
	body := r.FormValue("body")
	loc := r.FormValue("location")
	var lat, lon *float64
	if v, err := strconv.ParseFloat(r.FormValue("lat"), 64); err == nil && r.FormValue("lat") != "" {
		lat = &v
	}
	if v, err := strconv.ParseFloat(r.FormValue("lon"), 64); err == nil && r.FormValue("lon") != "" {
		lon = &v
	}
	id, err := notes.Ingest(udb, body, loc, lat, lon, "web")
	if err != nil {
		data := s.listData(r, u, udb, s.filterFrom(r, ""), "", "Notes", "")
		data.Error, data.Draft, data.DraftLocation = err.Error(), body, loc
		s.render(w, "index.html", data)
		return
	}
	// Best effort: embed the fresh note now so semantic search sees it.
	// A failure just leaves the note for the backfill. Its own handle:
	// this request's database closes on return.
	if baseURL, model := embedSettings(udb); baseURL != "" && model != "" {
		go func() {
			db2, err := notes.Open(s.DataDir, u.ID)
			if err != nil {
				return
			}
			defer db2.Close()
			notes.IndexOne(db2, id, body, baseURL, model)
		}()
	}
	http.Redirect(w, r, "/?saved=1", http.StatusSeeOther)
}

func (s *Server) settingsReindex(w http.ResponseWriter, r *http.Request, u auth.User, udb *sql.DB) {
	baseURL, model := embedSettings(udb)
	if baseURL == "" || model == "" {
		http.Redirect(w, r, "/settings", http.StatusSeeOther)
		return
	}
	go func() {
		db2, err := notes.Open(s.DataDir, u.ID)
		if err != nil {
			return
		}
		defer db2.Close()
		if _, err := notes.IndexAll(db2, baseURL, model); err != nil {
			log.Printf("backfill for %s: %v", u.Username, err)
		}
	}()
	http.Redirect(w, r, "/settings?indexing=1", http.StatusSeeOther)
}

func (s *Server) mapPage(w http.ResponseWriter, r *http.Request, u auth.User, udb *sql.DB) {
	locs, _ := notes.LocationCounts(udb)
	s.render(w, "map.html", map[string]interface{}{"Title": "Map", "Appearance": loadAppearance(udb), "User": u, "Locations": locs})
}

func (s *Server) settingsPage(w http.ResponseWriter, r *http.Request, u auth.User, udb *sql.DB) {
	s.renderSettings(w, r, u, udb, nil)
}

// renderSettings draws the Settings page from stored values; extra
// overrides or adds keys (errors, values the user just typed).
func (s *Server) renderSettings(w http.ResponseWriter, r *http.Request, u auth.User, udb *sql.DB, extra map[string]interface{}) {
	setNoStore(w)
	tags, _ := notes.TagCounts(udb)
	baseURL, model := embedSettings(udb)
	account, err := notes.GetAccountConfig(udb)
	if err != nil {
		account = notes.AccountConfig{}
	}
	data := map[string]interface{}{
		"Title":           "Settings",
		"Appearance":      loadAppearance(udb),
		"Themes":          themeChoices(udb),
		"AppearanceSaved": r.URL.Query().Get("appearance") == "saved",
		"User":            u, "Tags": tags,
		"PageSize":     notes.GetSetting(udb, "page_size", "20"),
		"AutoTag":      notes.GetSetting(udb, "auto_tag", "1"),
		"EmbedURL":     baseURL,
		"EmbedModel":   model,
		"Missing":      notes.MissingCount(udb),
		"Saved":        r.URL.Query().Get("saved") == "1",
		"Indexing":     r.URL.Query().Get("indexing") == "1",
		"VoiceSaved":   r.URL.Query().Get("voice") == "1" || r.URL.Query().Get("voice") == "newkey",
		"VoiceNeedKey": r.URL.Query().Get("voice") == "newkey",
		"Account":      account,
		"Destinations": notes.SummarizeAccount(account.YAML),
	}
	for k, v := range extra {
		data[k] = v
	}
	s.render(w, "settings.html", data)
}

func (s *Server) settingsPost(w http.ResponseWriter, r *http.Request, u auth.User, udb *sql.DB) {
	if err := r.ParseForm(); err != nil {
		http.Error(w, "Could not read the form.", http.StatusBadRequest)
		return
	}
	// An older Appearance form also posts a snapshot of the search setup.
	// Ignore it so changing the theme never overwrites a newer search edit.
	if r.PostForm.Has("theme") || r.PostForm.Get("section") == "appearance" {
		s.saveAppearance(w, r, u, udb)
		return
	}
	size := intQuery(r.FormValue("page_size"), 20)
	if size != 10 && size != 20 && size != 50 {
		size = 20
	}
	auto := "0"
	if r.FormValue("auto_tag") == "1" {
		auto = "1"
	}
	notes.SetSetting(udb, "page_size", strconv.Itoa(size))
	notes.SetSetting(udb, "auto_tag", auto)
	embedURL := strings.TrimSpace(r.FormValue("embed_url"))
	embedModel := strings.TrimSpace(r.FormValue("embed_model"))
	if err := checkEmbedURL(embedURL); err != nil {
		s.renderSettings(w, r, u, udb, map[string]interface{}{
			"EmbedURL": embedURL, "EmbedModel": embedModel, "Error": err.Error(),
		})
		return
	}
	wasOff := notes.GetSetting(udb, "embed_url", "") == ""
	notes.SetSetting(udb, "embed_url", embedURL)
	notes.SetSetting(udb, "embed_model", embedModel)
	// A newly added service starts indexing past notes on its own.
	if wasOff && embedURL != "" && embedModel != "" {
		go func() {
			db2, err := notes.Open(s.DataDir, u.ID)
			if err != nil {
				return
			}
			defer db2.Close()
			if _, err := notes.IndexAll(db2, embedURL, embedModel); err != nil {
				log.Printf("backfill for %s: %v", u.Username, err)
			}
		}()
		http.Redirect(w, r, "/settings?saved=1&indexing=1", http.StatusSeeOther)
		return
	}
	http.Redirect(w, r, "/settings?saved=1", http.StatusSeeOther)
}

func (s *Server) render(w http.ResponseWriter, name string, data interface{}) {
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	if err := s.Tmpl.ExecuteTemplate(w, name, data); err != nil {
		http.Error(w, "Could not render the page.", http.StatusInternalServerError)
	}
}

// ------------------------------------------------------------------ JSON API

func (s *Server) apiRegister(w http.ResponseWriter, r *http.Request) {
	if rateLimited(w, r) {
		return
	}
	var in struct {
		Username string `json:"username"`
		Password string `json:"password"`
	}
	if json.NewDecoder(r.Body).Decode(&in) != nil {
		writeJSON(w, 400, map[string]string{"error": "bad request"})
		return
	}
	u, err := auth.Register(s.AuthDB, in.Username, in.Password)
	if err != nil {
		writeJSON(w, 400, map[string]string{"error": err.Error()})
		return
	}
	token, err := auth.NewSession(s.AuthDB, u.ID)
	if err != nil {
		writeJSON(w, 500, map[string]string{"error": "could not start a session"})
		return
	}
	setSession(w, token)
	writeJSON(w, 200, map[string]interface{}{"username": u.Username, "admin": u.IsAdmin})
}

func (s *Server) apiLogin(w http.ResponseWriter, r *http.Request) {
	if rateLimited(w, r) {
		return
	}
	var in struct {
		Username string `json:"username"`
		Password string `json:"password"`
	}
	if json.NewDecoder(r.Body).Decode(&in) != nil {
		writeJSON(w, 400, map[string]string{"error": "bad request"})
		return
	}
	u, err := auth.Login(s.AuthDB, in.Username, in.Password)
	if err != nil {
		writeJSON(w, 401, map[string]string{"error": err.Error()})
		return
	}
	token, err := auth.NewSession(s.AuthDB, u.ID)
	if err != nil {
		writeJSON(w, 500, map[string]string{"error": "could not start a session"})
		return
	}
	setSession(w, token)
	writeJSON(w, 200, map[string]interface{}{"username": u.Username, "admin": u.IsAdmin})
}

func (s *Server) apiLogout(w http.ResponseWriter, r *http.Request) {
	if c, err := r.Cookie(cookieName); err == nil {
		auth.EndSession(s.AuthDB, c.Value)
	}
	writeJSON(w, 200, map[string]bool{"ok": true})
}

// Sync hub: devices push their outbox rows (deduped by client UUID) and
// pull everything newer than their watermark. Bodies are immutable, so
// first-write-wins is conflict-free; archive/pin/searches stay local.
func (s *Server) apiSyncPush(w http.ResponseWriter, r *http.Request, u auth.User, udb *sql.DB) {
	if rateLimitedUser(w, u, syncGate) {
		return
	}
	var in struct {
		Notes []notes.SyncNote `json:"notes"`
	}
	if json.NewDecoder(r.Body).Decode(&in) != nil || len(in.Notes) > 500 {
		writeJSON(w, 400, map[string]string{"error": "send up to 500 notes as {notes: [...]}"})
		return
	}
	// Validate the whole batch first so a bad note is reported, never
	// silently skipped, and nothing is stored from a rejected batch.
	for i := range in.Notes {
		if err := notes.ValidateSyncNote(&in.Notes[i]); err != nil {
			writeJSON(w, 400, map[string]string{"error": err.Error(), "uuid": in.Notes[i].UUID})
			return
		}
	}
	inserted, dups, err := notes.Push(udb, in.Notes)
	if err != nil {
		writeJSON(w, 500, map[string]string{"error": "could not store notes"})
		return
	}
	writeJSON(w, 200, map[string]interface{}{"inserted": inserted, "duplicates": dups})
}

func (s *Server) apiSyncPull(w http.ResponseWriter, r *http.Request, u auth.User, udb *sql.DB) {
	if rateLimitedUser(w, u, syncGate) {
		return
	}
	limit := intQuery(r.URL.Query().Get("limit"), 500)
	if r.URL.Query().Has("cursor") {
		cursor, err := strconv.ParseInt(r.URL.Query().Get("cursor"), 10, 64)
		if err != nil || cursor < 0 {
			writeJSON(w, 400, map[string]string{"error": "invalid cursor"})
			return
		}
		items, next, err := notes.PullAfter(udb, cursor, limit)
		if err != nil {
			writeJSON(w, 500, map[string]string{"error": "could not load notes"})
			return
		}
		if items == nil {
			items = []notes.SyncNote{}
		}
		s.markPulled(u.ID, items)
		writeJSON(w, 200, map[string]interface{}{"notes": items, "next_cursor": strconv.FormatInt(next, 10)})
		return
	}
	items, err := notes.Pull(udb, r.URL.Query().Get("since"), limit)
	if err != nil {
		writeJSON(w, 500, map[string]string{"error": "could not load notes"})
		return
	}
	if items == nil {
		items = []notes.SyncNote{}
	}
	s.markPulled(u.ID, items)
	writeJSON(w, 200, map[string]interface{}{"notes": items})
}

// apiNewPairing mints a short-lived single-use code from an authenticated
// browser session or native device token. Codes are returned only in a
// no-store response body, never in a URL.
func (s *Server) apiNewPairing(w http.ResponseWriter, r *http.Request, u auth.User, _ *sql.DB) {
	if !pairingIssueUserGate.allow("user:" + strconv.FormatInt(u.ID, 10)) {
		w.Header().Set("Retry-After", "60")
		writeJSON(w, http.StatusTooManyRequests, map[string]string{"error": "Too many codes requested - wait a minute and try again."})
		return
	}
	code, exp, err := auth.NewPairingCode(s.AuthDB, u.ID, 10)
	if err != nil {
		writeJSON(w, 500, map[string]string{"error": "could not create a pairing code"})
		return
	}
	writeJSON(w, 200, map[string]string{"code": code, "expires_at": exp})
}

// apiRedeemPairing trades a code for a per-device token. The code is the
// only credential; used, expired, and wrong codes fail alike.
func (s *Server) apiRedeemPairing(w http.ResponseWriter, r *http.Request) {
	setNoStore(w)
	if rateLimited(w, r) {
		return
	}
	var in struct {
		Code  string `json:"code"`
		Label string `json:"label"`
	}
	if json.NewDecoder(r.Body).Decode(&in) != nil || strings.TrimSpace(in.Code) == "" {
		writeJSON(w, 400, map[string]string{"error": "send {code, label}"})
		return
	}
	u, raw, err := auth.RedeemPairing(s.AuthDB, in.Code, in.Label, 365)
	if err != nil {
		writeJSON(w, 401, map[string]string{"error": err.Error()})
		return
	}
	writeJSON(w, 200, map[string]interface{}{"username": u.Username, "token": raw})
}

func (s *Server) apiDevices(w http.ResponseWriter, r *http.Request, u auth.User, _ *sql.DB) {
	setNoStore(w)
	devs, err := auth.Devices(s.AuthDB, u.ID)
	if err != nil {
		writeJSON(w, 500, map[string]string{"error": "could not load devices"})
		return
	}
	if devs == nil {
		devs = []auth.Device{}
	}
	writeJSON(w, 200, map[string]interface{}{"devices": devs})
}

// apiMintDevice mints a token for a label (desktop login flow: sign in
// with the password once, mint a device token, forget the password).
func (s *Server) apiMintDevice(w http.ResponseWriter, r *http.Request, u auth.User, _ *sql.DB) {
	setNoStore(w)
	var in struct {
		Label string `json:"label"`
	}
	if json.NewDecoder(r.Body).Decode(&in) != nil {
		writeJSON(w, 400, map[string]string{"error": "send {label}"})
		return
	}
	raw, err := auth.MintDevice(s.AuthDB, u.ID, in.Label, 365)
	if err != nil {
		writeJSON(w, 500, map[string]string{"error": "could not mint a device token"})
		return
	}
	writeJSON(w, 200, map[string]string{"token": raw})
}

func (s *Server) apiRevokeDevice(w http.ResponseWriter, r *http.Request, u auth.User, _ *sql.DB) {
	setNoStore(w)
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	auth.RevokeDevice(s.AuthDB, u.ID, id)
	writeJSON(w, 200, map[string]bool{"ok": true})
}

func (s *Server) apiRenameDevice(w http.ResponseWriter, r *http.Request, u auth.User, _ *sql.DB) {
	id, err := strconv.ParseInt(r.PathValue("id"), 10, 64)
	if err != nil || id < 1 {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "invalid device ID"})
		return
	}
	var in struct {
		Label string `json:"label"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 1024)).Decode(&in); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "send {label}"})
		return
	}
	label, err := auth.ValidateDeviceLabel(in.Label)
	if err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": err.Error()})
		return
	}
	if err := auth.RenameDevice(s.AuthDB, u.ID, id, label); err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			writeJSON(w, http.StatusNotFound, map[string]string{"error": "device not found"})
			return
		}
		writeJSON(w, http.StatusInternalServerError, map[string]string{"error": "could not rename device"})
		return
	}
	writeJSON(w, http.StatusOK, map[string]string{"label": label})
}

// apiRevokeSelf lets a native client revoke only the device represented by
// its bearer token. Cookie sessions are deliberately not accepted.
func (s *Server) apiRevokeSelf(w http.ResponseWriter, r *http.Request) {
	setNoStore(w)
	header := r.Header.Get("Authorization")
	if !strings.HasPrefix(header, "Bearer ") {
		writeJSON(w, http.StatusUnauthorized, map[string]string{"error": "device bearer token required"})
		return
	}
	if err := auth.RevokeDeviceToken(s.AuthDB, strings.TrimPrefix(header, "Bearer ")); err != nil {
		writeJSON(w, http.StatusUnauthorized, map[string]string{"error": "unknown or revoked device"})
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) apiMe(w http.ResponseWriter, r *http.Request, u auth.User, _ *sql.DB) {
	writeJSON(w, 200, map[string]interface{}{"username": u.Username, "admin": u.IsAdmin})
}

func (s *Server) apiNotes(w http.ResponseWriter, r *http.Request, u auth.User, udb *sql.DB) {
	f := s.filterFrom(r, "")
	data := pageData{}
	items, total, err := s.searchNotes(udb, &f, &data)
	if err != nil {
		writeJSON(w, 500, map[string]string{"error": "could not load notes"})
		return
	}
	s.markListed(u.ID, items)
	out := map[string]interface{}{"items": items, "total": total, "mode": f.Mode}
	if data.Error != "" {
		log.Printf("search notice for %s: %s", u.Username, data.Error)
		out["notice"] = data.Error
	}
	writeJSON(w, 200, out)
}

func (s *Server) apiTags(w http.ResponseWriter, r *http.Request, _ auth.User, udb *sql.DB) {
	tags, err := notes.TagCounts(udb)
	if err != nil {
		writeJSON(w, 500, map[string]string{"error": "could not load tags"})
		return
	}
	writeJSON(w, 200, map[string]interface{}{"items": tags})
}

func (s *Server) apiLocations(w http.ResponseWriter, r *http.Request, _ auth.User, udb *sql.DB) {
	locs, err := notes.LocationCounts(udb)
	if err != nil {
		writeJSON(w, 500, map[string]string{"error": "could not load locations"})
		return
	}
	writeJSON(w, 200, map[string]interface{}{"items": locs})
}

func (s *Server) apiMap(w http.ResponseWriter, r *http.Request, u auth.User, udb *sql.DB) {
	s.apiLocations(w, r, u, udb)
}

func (s *Server) apiGetSettings(w http.ResponseWriter, r *http.Request, _ auth.User, udb *sql.DB) {
	baseURL, model := embedSettings(udb)
	missing := notes.MissingCount(udb)
	writeJSON(w, 200, map[string]interface{}{
		"page_size":       notes.GetSetting(udb, "page_size", "20"),
		"auto_tag":        notes.GetSetting(udb, "auto_tag", "1"),
		"embed_url":       baseURL,
		"embed_model":     model,
		"missing_vectors": missing,
	})
}

func (s *Server) apiPutSettings(w http.ResponseWriter, r *http.Request, u auth.User, udb *sql.DB) {
	var in struct {
		PageSize   string `json:"page_size"`
		AutoTag    string `json:"auto_tag"`
		EmbedURL   string `json:"embed_url"`
		EmbedModel string `json:"embed_model"`
	}
	if json.NewDecoder(r.Body).Decode(&in) != nil {
		writeJSON(w, 400, map[string]string{"error": "bad request"})
		return
	}
	size, err := strconv.Atoi(in.PageSize)
	if err != nil || (size != 10 && size != 20 && size != 50) {
		writeJSON(w, 400, map[string]string{"error": "page_size must be 10, 20 or 50"})
		return
	}
	if in.AutoTag != "0" && in.AutoTag != "1" {
		writeJSON(w, 400, map[string]string{"error": "auto_tag must be 0 or 1"})
		return
	}
	notes.SetSetting(udb, "page_size", in.PageSize)
	notes.SetSetting(udb, "auto_tag", in.AutoTag)
	notes.SetSetting(udb, "embed_url", strings.TrimSpace(in.EmbedURL))
	notes.SetSetting(udb, "embed_model", strings.TrimSpace(in.EmbedModel))
	writeJSON(w, 200, map[string]bool{"ok": true})
	_ = u
}
