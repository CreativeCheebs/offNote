// Package notes owns one SQLite file per user: notes, tags, locations,
// full-text search and a reserved embeddings table for the future vector
// phase. Notes are read-only from here once written (the web never edits:
// synced copies live elsewhere); only ingest and curation (auto-tag
// bookkeeping, settings) write.
package notes

import (
	"crypto/rand"
	"database/sql"
	"encoding/binary"
	"encoding/hex"
	"fmt"
	"math"
	"mime"
	"regexp"
	"strings"
	"time"

	"offnote-web/internal/db"
	"offnote-web/internal/embed"
)

var steps = []db.Step{
	{Version: 1, SQL: []string{
		`CREATE TABLE IF NOT EXISTS notes (id INTEGER PRIMARY KEY AUTOINCREMENT, created_at TEXT NOT NULL, body TEXT NOT NULL, location TEXT NOT NULL DEFAULT '', lat REAL, lon REAL, created_via TEXT NOT NULL DEFAULT 'web')`,
		`CREATE TABLE IF NOT EXISTS tags (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT UNIQUE NOT NULL)`,
		`CREATE TABLE IF NOT EXISTS note_tags (note_id INTEGER NOT NULL REFERENCES notes(id), tag_id INTEGER NOT NULL REFERENCES tags(id), auto INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (note_id, tag_id))`,
		`CREATE VIRTUAL TABLE IF NOT EXISTS notes_fts USING fts5(body, location)`,
		`CREATE TRIGGER IF NOT EXISTS notes_ai AFTER INSERT ON notes BEGIN INSERT INTO notes_fts (rowid, body, location) VALUES (new.id, new.body, new.location); END`,
		// Reserved for the vector/semantic phase: empty until an embedding
		// service exists. Keeping the table now avoids a migration later.
		`CREATE TABLE IF NOT EXISTS embeddings_reserved (note_id INTEGER PRIMARY KEY REFERENCES notes(id), model TEXT, dim INTEGER, vec BLOB)`,
		`CREATE TABLE IF NOT EXISTS settings (key TEXT PRIMARY KEY, value TEXT NOT NULL)`,
	}},
	{Version: 2, SQL: []string{
		// Pins are a capped resurfacing shelf, not organization.
		`ALTER TABLE notes ADD COLUMN pinned_at TEXT`,
		// Archive leaves the main list but stays searchable from the same box.
		`ALTER TABLE notes ADD COLUMN archived INTEGER NOT NULL DEFAULT 0`,
		`CREATE TABLE IF NOT EXISTS saved_searches (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT UNIQUE NOT NULL, query TEXT NOT NULL DEFAULT '')`,
	}},
	{Version: 3, SQL: []string{
		// Sync identity: every note carries a client-stable UUID so pushes
		// from phones and desktops deduplicate instead of duplicating.
		// updated_at tracks sync freshness (bodies are immutable).
		`ALTER TABLE notes ADD COLUMN uuid TEXT`,
		`ALTER TABLE notes ADD COLUMN updated_at TEXT`,
		`CREATE UNIQUE INDEX IF NOT EXISTS idx_notes_uuid ON notes(uuid)`,
	}},
	{Version: 4, SQL: []string{
		// Account settings shared by every device (connections, routing,
		// transcription as YAML). One row; revision is a compare-and-swap
		// counter so two devices cannot silently overwrite each other.
		`CREATE TABLE IF NOT EXISTS account_config (id INTEGER PRIMARY KEY CHECK (id = 1), revision INTEGER NOT NULL, updated_at TEXT NOT NULL, yaml TEXT NOT NULL)`,
		// Voice notes and drawings: the note row names its attachment; the
		// file itself lives on the data volume under attachments/user_<id>/.
		`ALTER TABLE notes ADD COLUMN kind TEXT NOT NULL DEFAULT 'text'`,
		`ALTER TABLE notes ADD COLUMN attachment_sha256 TEXT`,
		`ALTER TABLE notes ADD COLUMN attachment_mime TEXT`,
		`ALTER TABLE notes ADD COLUMN attachment_size INTEGER`,
		// Uploaded files may arrive before the note that names them, so the
		// stored type is kept per file.
		`CREATE TABLE IF NOT EXISTS attachments (sha256 TEXT PRIMARY KEY, mime TEXT NOT NULL, size INTEGER NOT NULL, created_at TEXT NOT NULL)`,
	}},
}

// Open migrates dataDir/notes/user_<id>.db and returns it. Rows that
// predate the sync identity columns get a fresh UUID and an updated_at
// equal to their creation time, so every note is pushable exactly once.
func Open(dataDir string, userID int64) (*sql.DB, error) {
	sqldb, err := db.Migrate(fmt.Sprintf("%s/notes/user_%d.db", dataDir, userID), steps)
	if err != nil {
		return nil, err
	}
	rows, err := sqldb.Query(`SELECT id, created_at FROM notes WHERE uuid IS NULL`)
	if err != nil {
		sqldb.Close()
		return nil, err
	}
	defer rows.Close()
	type stale struct {
		id      int64
		created string
	}
	var missing []stale
	for rows.Next() {
		var s stale
		if rows.Scan(&s.id, &s.created) == nil {
			missing = append(missing, s)
		}
	}
	rows.Close()
	for _, s := range missing {
		if _, err := sqldb.Exec(`UPDATE notes SET uuid = ?, updated_at = ? WHERE id = ?`, NewUUID(), s.created, s.id); err != nil {
			sqldb.Close()
			return nil, err
		}
	}
	return sqldb, nil
}

// NewUUID is 16 random bytes as hex: collision-proof enough for clients to
// mint ids offline without coordinating.
func NewUUID() string {
	var b [16]byte
	rand.Read(b[:])
	return hex.EncodeToString(b[:])
}

var tagRe = regexp.MustCompile(`(?:^|\s)#([A-Za-z0-9_/-]+)`)

// ExtractTags mirrors the Android/Desktop router: #tag at start or after
// whitespace, trailing punctuation trimmed.
func ExtractTags(text string) []string {
	var out []string
	seen := map[string]bool{}
	for _, m := range tagRe.FindAllStringSubmatch(text, -1) {
		t := strings.TrimRight(m[1], ".,;:!?")
		if t == "" || seen[t] {
			continue
		}
		seen[t] = true
		out = append(out, t)
	}
	return out
}

// BodyPart keeps literal text separate from clickable tags. The template
// escapes both as ordinary strings, preserving line breaks and punctuation.
type BodyPart struct{ Text, Tag string }

func BodyParts(body string) []BodyPart {
	var parts []BodyPart
	start := 0
	for _, m := range tagRe.FindAllStringSubmatchIndex(body, -1) {
		hash := m[2] - 1
		if start < hash {
			parts = append(parts, BodyPart{Text: body[start:hash]})
		}
		parts = append(parts, BodyPart{Text: body[hash:m[3]], Tag: body[m[2]:m[3]]})
		start = m[3]
	}
	if start < len(body) {
		parts = append(parts, BodyPart{Text: body[start:]})
	}
	return parts
}

type Note struct {
	ID        int64
	CreatedAt string
	Body      string
	Location  string
	Tags      []string
	AutoTags  []string
	Pinned    bool
	Archived  bool
	UUID      string
	// Kind is "text", "voice" or "ink". Voice and ink notes name an
	// attachment; AttachmentAvailable is filled by the handler (file present).
	Kind                string
	AttachmentSHA       string
	AttachmentMime      string
	AttachmentAvailable bool
}

// Attachment names a voice recording or drawing by content hash.
type Attachment struct {
	SHA256 string `json:"sha256"`
	Mime   string `json:"mime"`
	Size   int64  `json:"size"`
}

// SyncNote is one note crossing the wire, keyed by a client-stable UUID
// the sender mints offline. Bodies are immutable; resyncs deduplicate.
// Kind and Attachment are optional (absent = text note, as in v1).
type SyncNote struct {
	UUID      string   `json:"uuid"`
	Body      string   `json:"body"`
	CreatedAt string   `json:"created_at"`
	Location  string   `json:"location"`
	Tags      []string `json:"tags"`
	// UpdatedAt is the pull watermark (server clock). Push ignores it.
	UpdatedAt  string      `json:"updated_at,omitempty"`
	Kind       string      `json:"kind,omitempty"`
	Attachment *Attachment `json:"attachment,omitempty"`
	// AttachmentAvailable is set on pull when the note has an attachment:
	// true when the file is stored on the server. Push ignores it.
	AttachmentAvailable *bool `json:"attachment_available,omitempty"`
}

// MaxAttachmentSize caps one uploaded file (50 MB).
const MaxAttachmentSize = 50 << 20

var allowedAttachmentMimes = map[string]bool{
	"audio/mp4": true, "audio/mpeg": true, "audio/aac": true, "audio/ogg": true,
	"audio/webm": true, "audio/wav": true, "image/png": true,
}

var sha256Hex = regexp.MustCompile(`^[0-9a-f]{64}$`)

// ValidSHA256 accepts exactly 64 lowercase hex characters, so the value is
// safe to use as a file name.
func ValidSHA256(s string) bool { return sha256Hex.MatchString(s) }

// mimeAliases maps common non-standard names (the desktop's audio table
// uses several) to the allowlisted type for the same format.
var mimeAliases = map[string]string{
	"audio/m4a": "audio/mp4", "audio/x-m4a": "audio/mp4",
	"audio/mp3":  "audio/mpeg",
	"audio/wave": "audio/wav", "audio/x-wav": "audio/wav",
}

// NormalizeMime lowercases a media type, drops parameters such as
// codecs=opus and maps known aliases. It returns "" for a type outside the
// attachment allowlist.
func NormalizeMime(raw string) string {
	mt, _, err := mime.ParseMediaType(raw)
	if alias, ok := mimeAliases[mt]; ok {
		mt = alias
	}
	if err != nil || !allowedAttachmentMimes[mt] {
		return ""
	}
	return mt
}

// ValidateSyncNote checks the optional kind/attachment fields of a pushed
// note and normalizes them in place. Voice notes carry audio, ink notes a
// PNG; text notes carry no attachment.
func ValidateSyncNote(n *SyncNote) error {
	n.Kind = strings.TrimSpace(n.Kind)
	if n.Kind == "" {
		n.Kind = "text"
	}
	switch n.Kind {
	case "text":
		if n.Attachment != nil {
			return fmt.Errorf("a text note cannot have an attachment")
		}
		return nil
	case "voice", "ink":
	default:
		return fmt.Errorf("kind must be text, voice or ink")
	}
	a := n.Attachment
	if a == nil {
		return fmt.Errorf("a %s note needs an attachment", n.Kind)
	}
	a.SHA256 = strings.ToLower(strings.TrimSpace(a.SHA256))
	if !ValidSHA256(a.SHA256) {
		return fmt.Errorf("attachment sha256 must be 64 hex characters")
	}
	a.Mime = NormalizeMime(a.Mime)
	if a.Mime == "" {
		return fmt.Errorf("attachment type is not allowed")
	}
	if n.Kind == "voice" && !strings.HasPrefix(a.Mime, "audio/") {
		return fmt.Errorf("a voice note needs an audio attachment")
	}
	if n.Kind == "ink" && a.Mime != "image/png" {
		return fmt.Errorf("an ink note needs a PNG attachment")
	}
	if a.Size <= 0 || a.Size > MaxAttachmentSize {
		return fmt.Errorf("attachment size must be 1 byte to 50 MB")
	}
	return nil
}

// RecordAttachment remembers an uploaded file's type and size.
func RecordAttachment(sqldb *sql.DB, sha, mimeType string, size int64) error {
	_, err := sqldb.Exec(`INSERT OR IGNORE INTO attachments (sha256, mime, size, created_at) VALUES (?, ?, ?, ?)`,
		sha, mimeType, size, time.Now().UTC().Format(time.RFC3339))
	return err
}

// AttachmentBytes is the total size of this account's stored files.
func AttachmentBytes(sqldb *sql.DB) (int64, error) {
	var n int64
	err := sqldb.QueryRow(`SELECT COALESCE(SUM(size), 0) FROM attachments`).Scan(&n)
	return n, err
}

// AttachmentMime returns the stored type of an uploaded file, falling back
// to the type a note declared for it. ok is false when neither is known.
func AttachmentMime(sqldb *sql.DB, sha string) (string, bool) {
	var mt string
	if sqldb.QueryRow(`SELECT mime FROM attachments WHERE sha256 = ?`, sha).Scan(&mt) == nil {
		return mt, true
	}
	if sqldb.QueryRow(`SELECT attachment_mime FROM notes WHERE attachment_sha256 = ? AND attachment_mime IS NOT NULL LIMIT 1`, sha).Scan(&mt) == nil {
		return mt, true
	}
	return "", false
}

// Push stores pushed notes, skipping UUIDs already present (first write
// wins). Returns inserted and duplicate counts. Callers validate kind and
// attachment with ValidateSyncNote first.
func Push(sqldb *sql.DB, items []SyncNote) (inserted, dups int, err error) {
	for _, in := range items {
		in.UUID = strings.TrimSpace(in.UUID)
		in.Body = strings.TrimSpace(in.Body)
		if in.Kind == "" {
			in.Kind = "text"
		}
		// Voice notes may have no transcript and drawings no text; the
		// attachment is the note then.
		if in.UUID == "" || (in.Body == "" && in.Attachment == nil) {
			continue
		}
		when := strings.TrimSpace(in.CreatedAt)
		if _, perr := time.Parse(time.RFC3339, when); perr != nil {
			when = time.Now().UTC().Format(time.RFC3339)
		}
		var sha, mt, size interface{}
		if a := in.Attachment; a != nil {
			sha, mt, size = a.SHA256, a.Mime, a.Size
		}
		res, rerr := sqldb.Exec(
			`INSERT OR IGNORE INTO notes (created_at, body, location, created_via, uuid, updated_at, kind, attachment_sha256, attachment_mime, attachment_size) VALUES (?, ?, ?, 'sync', ?, ?, ?, ?, ?, ?)`,
			when, in.Body, in.Location, in.UUID, when, in.Kind, sha, mt, size,
		)
		if rerr != nil {
			return inserted, dups, rerr
		}
		n, _ := res.RowsAffected()
		if n == 0 {
			dups++
			continue
		}
		id, _ := res.LastInsertId()
		for _, t := range in.Tags {
			t = strings.TrimSpace(t)
			if t == "" {
				continue
			}
			var tagID int64
			if serr := sqldb.QueryRow(`SELECT id FROM tags WHERE name = ?`, t).Scan(&tagID); serr != nil {
				tr, serr := sqldb.Exec(`INSERT INTO tags (name) VALUES (?)`, t)
				if serr != nil {
					return inserted, dups, serr
				}
				tagID, _ = tr.LastInsertId()
			}
			if _, serr := sqldb.Exec(`INSERT OR IGNORE INTO note_tags (note_id, tag_id, auto) VALUES (?, ?, 0)`, id, tagID); serr != nil {
				return inserted, dups, serr
			}
		}
		// Pushes may arrive after local full-text indexing; keep FTS in sync
		// even though the normal path uses the insert trigger.
		sqldb.Exec(`INSERT OR IGNORE INTO notes_fts (rowid, body, location) VALUES (?, ?, ?)`, id, in.Body, in.Location)
		inserted++
	}
	return inserted, dups, nil
}

// Pull returns notes changed after since (RFC3339), oldest first, capped.
// Clients pass the newest updated_at they have; first sync passes "".
func Pull(sqldb *sql.DB, since string, limit int) ([]SyncNote, error) {
	if limit <= 0 || limit > 500 {
		limit = 500
	}
	rows, err := sqldb.Query(
		`SELECT uuid, body, created_at, location, updated_at, kind, attachment_sha256, attachment_mime, attachment_size FROM notes WHERE (? = '' OR updated_at > ?) AND COALESCE(archived, 0) = 0 ORDER BY updated_at LIMIT ?`,
		since, since, limit,
	)
	return collectPull(sqldb, rows, err)
}

// PullAfter uses the server-assigned, monotonically increasing note ID. This
// includes archived notes because archive is a web-local display preference.
func PullAfter(sqldb *sql.DB, after int64, limit int) ([]SyncNote, int64, error) {
	if limit <= 0 || limit > 500 {
		limit = 500
	}
	rows, err := sqldb.Query(`SELECT uuid, body, created_at, location, updated_at, kind, attachment_sha256, attachment_mime, attachment_size FROM notes WHERE id > ? ORDER BY id LIMIT ?`, after, limit)
	items, err := collectPull(sqldb, rows, err)
	if err != nil || len(items) == 0 {
		return items, after, err
	}
	var last int64
	err = sqldb.QueryRow(`SELECT id FROM notes WHERE uuid = ?`, items[len(items)-1].UUID).Scan(&last)
	return items, last, err
}

func collectPull(sqldb *sql.DB, rows *sql.Rows, err error) ([]SyncNote, error) {
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []SyncNote
	var ids []string
	for rows.Next() {
		var n SyncNote
		var kind, sha, mt sql.NullString
		var size sql.NullInt64
		if rows.Scan(&n.UUID, &n.Body, &n.CreatedAt, &n.Location, &n.UpdatedAt, &kind, &sha, &mt, &size) != nil {
			continue
		}
		// Text notes keep the v1 shape: no kind, no attachment.
		if kind.String != "" && kind.String != "text" {
			n.Kind = kind.String
		}
		if sha.Valid && sha.String != "" {
			n.Attachment = &Attachment{SHA256: sha.String, Mime: mt.String, Size: size.Int64}
		}
		out = append(out, n)
		ids = append(ids, n.UUID)
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}
	// Attach manual tags (sync carries vocabulary, not auto-guesses).
	byUUID := map[string]int{}
	for i := range out {
		byUUID[ids[i]] = i
		out[i].Tags = []string{}
	}
	if len(ids) > 0 {
		ph := strings.TrimRight(strings.Repeat("?,", len(ids)), ",")
		args := make([]interface{}, len(ids))
		for i, id := range ids {
			args[i] = id
		}
		trows, err := sqldb.Query(
			`SELECT n.uuid, t.name FROM notes n JOIN note_tags nt ON nt.note_id = n.id JOIN tags t ON t.id = nt.tag_id WHERE n.uuid IN (`+ph+`) AND nt.auto = 0 ORDER BY t.name`, args...)
		if err != nil {
			return nil, err
		}
		defer trows.Close()
		for trows.Next() {
			var uuid, name string
			if trows.Scan(&uuid, &name) == nil {
				if i, ok := byUUID[uuid]; ok {
					out[i].Tags = append(out[i].Tags, name)
				}
			}
		}
		if err := trows.Err(); err != nil {
			return nil, err
		}
	}
	return out, nil
}

type Filter struct {
	Tags   []string
	Date   string // YYYY-MM-DD, matches the note's local day
	Query  string // FTS5 match over body + location (or the semantic query)
	Near   string // substring match on the location name
	Mode   string // reserved: search is always words + meanings now
	Order  string // "asc" oldest-first, anything else newest-first
	Limit  int
	Offset int
	// Archived notes leave the main list but stay searchable: the handler
	// sets this when a text query is present or the archive is opened.
	WithArchived bool
	// Uncategorized inbox: only notes with no tags at all.
	Untagged bool
	// Surprise box: exactly one random match, newest/oldest ignored.
	Surprise bool
	// Archive view only; every other list hides archived notes unless a
	// text search explicitly includes them.
	ArchivedOnly bool
}

// Ingest stores a new note, extracts #tags, and auto-tags by matching the
// text against the already-known tag list (whole words, case-insensitive).
// Unknown #tags create tag rows so nothing is silently dropped.
func Ingest(sqldb *sql.DB, body, location string, lat, lon *float64, via string) (int64, error) {
	return ingest(sqldb, body, location, lat, lon, via, true)
}

func ingest(sqldb *sql.DB, body, location string, lat, lon *float64, via string, autotag bool) (int64, error) {
	body = strings.TrimSpace(body)
	if body == "" {
		return 0, fmt.Errorf("empty note")
	}
	tx, err := sqldb.Begin()
	if err != nil {
		return 0, err
	}
	defer tx.Rollback()
	now := time.Now().UTC().Format(time.RFC3339)
	res, err := tx.Exec(
		`INSERT INTO notes (created_at, body, location, lat, lon, created_via, uuid, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)`,
		now, body, location, nullable(lat), nullable(lon), via, NewUUID(), now,
	)
	if err != nil {
		return 0, err
	}
	id, _ := res.LastInsertId()
	wanted := map[string]bool{}
	for _, t := range ExtractTags(body) {
		wanted[t] = false // explicit
	}
	if autotag && setting(tx, "auto_tag", "1") == "1" {
		for _, t := range knownTags(tx) {
			if wordHit(body, t) {
				if _, ok := wanted[t]; !ok {
					wanted[t] = true // automatic
				}
			}
		}
	}
	for name, auto := range wanted {
		var tagID int64
		err := tx.QueryRow(`SELECT id FROM tags WHERE name = ?`, name).Scan(&tagID)
		if err != nil {
			r, err := tx.Exec(`INSERT INTO tags (name) VALUES (?)`, name)
			if err != nil {
				return 0, err
			}
			tagID, _ = r.LastInsertId()
		}
		autoInt := 0
		if auto {
			autoInt = 1
		}
		if _, err := tx.Exec(`INSERT OR IGNORE INTO note_tags (note_id, tag_id, auto) VALUES (?, ?, ?)`, id, tagID, autoInt); err != nil {
			return 0, err
		}
	}
	if err := tx.Commit(); err != nil {
		return 0, err
	}
	return id, nil
}

func nullable(f *float64) interface{} {
	if f == nil {
		return nil
	}
	return *f
}

func wordHit(body, tag string) bool {
	re := regexp.MustCompile(`(?i)(?:^|[^A-Za-z0-9_/-])` + regexp.QuoteMeta(tag) + `(?:[^A-Za-z0-9_/-]|$)`)
	return re.FindString(body) != ""
}

func knownTags(q queryer) []string {
	rows, err := q.Query(`SELECT name FROM tags ORDER BY name`)
	if err != nil {
		return nil
	}
	defer rows.Close()
	var out []string
	for rows.Next() {
		var n string
		if rows.Scan(&n) == nil {
			out = append(out, n)
		}
	}
	return out
}

type queryer interface {
	Query(string, ...interface{}) (*sql.Rows, error)
}

// List returns newest-first notes matching the filter, plus the total count.
// Surprise mode returns exactly one random match and ignores paging.
func List(sqldb *sql.DB, f Filter) ([]Note, int, error) {
	where, args := buildWhere(f)
	var total int
	if err := sqldb.QueryRow(`SELECT COUNT(DISTINCT n.id) FROM notes n LEFT JOIN note_tags nt ON nt.note_id = n.id LEFT JOIN tags t ON t.id = nt.tag_id `+whereClause(where), args...).Scan(&total); err != nil {
		return nil, 0, err
	}
	limit := f.Limit
	if limit <= 0 || limit > 100 {
		limit = 20
	}
	order := `ORDER BY n.id DESC LIMIT ? OFFSET ?`
	queryArgs := append(args, limit, f.Offset)
	if f.Surprise {
		order = `ORDER BY RANDOM() LIMIT 1`
		queryArgs = args
	}
	dir := "DESC"
	if strings.ToLower(f.Order) == "asc" {
		dir = "ASC"
	}
	rows, err := sqldb.Query(
		`SELECT DISTINCT n.id, n.created_at, n.body, n.location, n.pinned_at, n.archived, n.uuid, n.kind, n.attachment_sha256, n.attachment_mime FROM notes n LEFT JOIN note_tags nt ON nt.note_id = n.id LEFT JOIN tags t ON t.id = nt.tag_id `+
			whereClause(where)+` `+strings.Replace(order, "DESC", dir, 1),
		queryArgs...,
	)
	if err != nil {
		return nil, 0, err
	}
	defer rows.Close()
	var out []Note
	var ids []int64
	for rows.Next() {
		var n Note
		var pinned, uuid, kind, sha, mt sql.NullString
		if err := rows.Scan(&n.ID, &n.CreatedAt, &n.Body, &n.Location, &pinned, &n.Archived, &uuid, &kind, &sha, &mt); err != nil {
			return nil, 0, err
		}
		n.Pinned = pinned.Valid
		n.UUID = uuid.String
		n.Kind, n.AttachmentSHA, n.AttachmentMime = kind.String, sha.String, mt.String
		out = append(out, n)
		ids = append(ids, n.ID)
	}
	if err := rows.Err(); err != nil {
		return nil, 0, err
	}
	fillTags(sqldb, out, ids)
	if f.Surprise {
		total = len(out)
	}
	return out, total, nil
}

// fillTags loads tags for a whole page in one query (no N+1).
func fillTags(sqldb *sql.DB, out []Note, ids []int64) {
	if len(ids) == 0 {
		return
	}
	ph := strings.TrimRight(strings.Repeat("?,", len(ids)), ",")
	args := make([]interface{}, len(ids))
	for i, id := range ids {
		args[i] = id
	}
	rows, err := sqldb.Query(`SELECT nt.note_id, t.name, nt.auto FROM note_tags nt JOIN tags t ON t.id = nt.tag_id WHERE nt.note_id IN (`+ph+`) ORDER BY t.name`, args...)
	if err != nil {
		return
	}
	defer rows.Close()
	byID := map[int64]int{}
	for i, n := range out {
		byID[n.ID] = i
	}
	for rows.Next() {
		var id int64
		var name string
		var autoFlag int
		if rows.Scan(&id, &name, &autoFlag) != nil {
			continue
		}
		i, ok := byID[id]
		if !ok {
			continue
		}
		if autoFlag != 0 {
			out[i].AutoTags = append(out[i].AutoTags, name)
		} else {
			out[i].Tags = append(out[i].Tags, name)
		}
	}
}

// ftsQuote quotes one search term for FTS5 so quotes, asterisks, OR and
// parentheses search literally instead of erroring the whole page.
func ftsQuote(term string) string {
	return `"` + strings.ReplaceAll(term, `"`, `""`) + `"`
}

func whereClause(where []string) string {
	if len(where) == 0 {
		return ""
	}
	return "WHERE " + strings.Join(where, " AND ")
}

func buildWhere(f Filter) ([]string, []interface{}) {
	var where []string
	var args []interface{}
	if len(f.Tags) > 0 {
		ph := strings.TrimRight(strings.Repeat("?,", len(f.Tags)), ",")
		where = append(where, `n.id IN (SELECT nt.note_id FROM note_tags nt JOIN tags t ON t.id = nt.tag_id WHERE t.name IN (`+ph+`) GROUP BY nt.note_id HAVING COUNT(DISTINCT t.name) = `+fmt.Sprint(len(f.Tags))+`)`)
		for _, t := range f.Tags {
			args = append(args, t)
		}
	}
	if f.Date != "" {
		where = append(where, `substr(n.created_at, 1, 10) = ?`)
		args = append(args, f.Date)
	}
	if f.Near != "" {
		// LIKE wildcards in the input match literally, not as wildcards.
		esc := strings.NewReplacer(`\`, `\\`, `%`, `\%`, `_`, `\_`).Replace(f.Near)
		where = append(where, `n.location LIKE ? ESCAPE '\'`)
		args = append(args, "%"+esc+"%")
	}
	if f.Query != "" {
		// Quote every word so FTS5 operators typed as text (quotes,
		// asterisks, OR, parentheses) search literally instead of
		// erroring the whole page.
		terms := strings.Fields(f.Query)
		quoted := make([]string, len(terms))
		for i, t := range terms {
			quoted[i] = ftsQuote(t)
		}
		where = append(where, `n.id IN (SELECT rowid FROM notes_fts WHERE notes_fts MATCH ?)`)
		args = append(args, strings.Join(quoted, " "))
	}
	if f.Untagged {
		where = append(where, `n.id NOT IN (SELECT note_id FROM note_tags)`)
	}
	if f.ArchivedOnly {
		where = append(where, `COALESCE(n.archived, 0) = 1`)
	} else if !f.WithArchived {
		where = append(where, `COALESCE(n.archived, 0) = 0`)
	}
	return where, args
}

// Pin / unpin: a capped resurfacing shelf, not organization.
func Pin(sqldb *sql.DB, id int64) error {
	_, err := sqldb.Exec(`UPDATE notes SET pinned_at = ? WHERE id = ?`, time.Now().UTC().Format(time.RFC3339Nano), id)
	return err
}

func Unpin(sqldb *sql.DB, id int64) error {
	_, err := sqldb.Exec(`UPDATE notes SET pinned_at = NULL WHERE id = ?`, id)
	return err
}

// Archive leaves the main list but stays searchable.
func Archive(sqldb *sql.DB, id int64) error {
	_, err := sqldb.Exec(`UPDATE notes SET archived = 1, pinned_at = NULL WHERE id = ?`, id)
	return err
}

func Unarchive(sqldb *sql.DB, id int64) error {
	_, err := sqldb.Exec(`UPDATE notes SET archived = 0 WHERE id = ?`, id)
	return err
}

// PinnedSection returns pinned, unarchived notes, newest pins first.
func PinnedSection(sqldb *sql.DB, limit int) ([]Note, error) {
	rows, err := sqldb.Query(
		`SELECT id, created_at, body, location, COALESCE(kind,''), COALESCE(attachment_sha256,'') FROM notes WHERE pinned_at IS NOT NULL AND COALESCE(archived, 0) = 0 ORDER BY pinned_at DESC, id DESC LIMIT ?`, limit)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Note
	var ids []int64
	for rows.Next() {
		var n Note
		if err := rows.Scan(&n.ID, &n.CreatedAt, &n.Body, &n.Location, &n.Kind, &n.AttachmentSHA); err != nil {
			return nil, err
		}
		n.Pinned = true
		out = append(out, n)
		ids = append(ids, n.ID)
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}
	fillTags(sqldb, out, ids)
	return out, nil
}

type SavedSearch struct {
	ID    int64
	Name  string
	Query string // raw query string, e.g. "tag=work&mode=semantic"
}

func SavedSearches(sqldb *sql.DB) ([]SavedSearch, error) {
	rows, err := sqldb.Query(`SELECT id, name, query FROM saved_searches ORDER BY name`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []SavedSearch
	for rows.Next() {
		var s SavedSearch
		if rows.Scan(&s.ID, &s.Name, &s.Query) == nil {
			out = append(out, s)
		}
	}
	return out, rows.Err()
}

func SaveSearch(sqldb *sql.DB, name, query string) error {
	name = strings.TrimSpace(name)
	if name == "" || query == "" {
		return fmt.Errorf("a name and a filter are needed")
	}
	_, err := sqldb.Exec(`INSERT INTO saved_searches (name, query) VALUES (?, ?) ON CONFLICT(name) DO UPDATE SET query = excluded.query`, name, query)
	return err
}

func DeleteSearch(sqldb *sql.DB, id int64) error {
	_, err := sqldb.Exec(`DELETE FROM saved_searches WHERE id = ?`, id)
	return err
}

// MissingCount counts unindexed notes without loading them.
func MissingCount(sqldb *sql.DB) int {
	var n int
	sqldb.QueryRow(`SELECT COUNT(*) FROM notes WHERE id NOT IN (SELECT note_id FROM embeddings_reserved)`).Scan(&n)
	return n
}

// ExportRow is one note in the portable backup: everything needed to
// rebuild it elsewhere, never internal row ids of other tables.
type ExportRow struct {
	CreatedAt string   `json:"created_at"`
	Body      string   `json:"body"`
	Location  string   `json:"location"`
	Tags      []string `json:"tags"`
	AutoTags  []string `json:"auto_tags"`
	Archived  bool     `json:"archived"`
}

// ExportAll dumps every note, newest last for stable reading order.
func ExportAll(sqldb *sql.DB) ([]ExportRow, error) {
	rows, err := sqldb.Query(`SELECT id, created_at, body, location, archived FROM notes ORDER BY id`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []ExportRow
	var ids []int64
	for rows.Next() {
		var id int64
		var r ExportRow
		var archived int
		if rows.Scan(&id, &r.CreatedAt, &r.Body, &r.Location, &archived) != nil {
			continue
		}
		r.Archived = archived != 0
		out = append(out, r)
		ids = append(ids, id)
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}
	notes := make([]Note, len(out))
	for i := range out {
		notes[i].ID = ids[i]
	}
	fillTags(sqldb, notes, ids)
	for i := range out {
		out[i].Tags = notes[i].Tags
		out[i].AutoTags = notes[i].AutoTags
	}
	return out, nil
}

// TagCounts returns every known tag with its note count, most used first.
func TagCounts(sqldb *sql.DB) ([]TagCount, error) {
	rows, err := sqldb.Query(`SELECT t.name, COUNT(nt.note_id) FROM tags t LEFT JOIN note_tags nt ON nt.tag_id = t.id GROUP BY t.id ORDER BY COUNT(nt.note_id) DESC, t.name`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []TagCount
	for rows.Next() {
		var tc TagCount
		if rows.Scan(&tc.Name, &tc.Count) == nil {
			out = append(out, tc)
		}
	}
	return out, rows.Err()
}

type TagCount struct {
	Name  string
	Count int
}

// LocationCounts returns per-place note counts, busiest first.
func LocationCounts(sqldb *sql.DB) ([]LocationCount, error) {
	rows, err := sqldb.Query(`SELECT location, COUNT(*) FROM notes WHERE location <> '' GROUP BY location ORDER BY COUNT(*) DESC, location`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []LocationCount
	for rows.Next() {
		var lc LocationCount
		if rows.Scan(&lc.Name, &lc.Count) == nil {
			out = append(out, lc)
		}
	}
	return out, rows.Err()
}

type LocationCount struct {
	Name  string
	Lat   float64
	Lon   float64
	HasXY bool
	Count int
}

func setting(q interface {
	QueryRow(string, ...interface{}) *sql.Row
}, key, def string) string {
	var v string
	if q.QueryRow(`SELECT value FROM settings WHERE key = ?`, key).Scan(&v) != nil {
		return def
	}
	return v
}

// GetSetting / SetSetting are the per-user knobs on the settings page.
func GetSetting(sqldb *sql.DB, key, def string) string { return setting(sqldb, key, def) }

// ------------------------------------------------------------------- vectors

// MissingEmbeddings returns up to limit notes with no stored vector, oldest
// first for a stable backfill order.
func MissingEmbeddings(sqldb *sql.DB, limit int) ([]Note, error) {
	rows, err := sqldb.Query(
		`SELECT id, body FROM notes WHERE id NOT IN (SELECT note_id FROM embeddings_reserved) ORDER BY id LIMIT ?`, limit)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Note
	for rows.Next() {
		var n Note
		if rows.Scan(&n.ID, &n.Body) == nil {
			out = append(out, n)
		}
	}
	return out, rows.Err()
}

func encodeVec(vec []float32) []byte {
	buf := make([]byte, 4*len(vec))
	for i, v := range vec {
		binary.LittleEndian.PutUint32(buf[4*i:], math.Float32bits(v))
	}
	return buf
}

func decodeVec(raw []byte) []float32 {
	if len(raw)%4 != 0 {
		return nil
	}
	out := make([]float32, len(raw)/4)
	for i := range out {
		out[i] = math.Float32frombits(binary.LittleEndian.Uint32(raw[4*i:]))
	}
	return out
}

// IndexBatch embeds missing notes (up to batch notes) and stores the
// vectors. It returns how many notes were indexed.
func IndexBatch(sqldb *sql.DB, baseURL, model string, batch int) (int, error) {
	missing, err := MissingEmbeddings(sqldb, batch)
	if err != nil || len(missing) == 0 {
		return 0, err
	}
	inputs := make([]string, len(missing))
	for i, n := range missing {
		inputs[i] = n.Body
	}
	vecs, err := embed.Fetch(baseURL, model, inputs)
	if err != nil {
		return 0, err
	}
	tx, err := sqldb.Begin()
	if err != nil {
		return 0, err
	}
	defer tx.Rollback()
	for i, n := range missing {
		if _, err := tx.Exec(
			`INSERT INTO embeddings_reserved (note_id, model, dim, vec) VALUES (?, ?, ?, ?)`,
			n.ID, model, len(vecs[i]), encodeVec(vecs[i]),
		); err != nil {
			return 0, err
		}
	}
	if err := tx.Commit(); err != nil {
		return 0, err
	}
	return len(missing), nil
}

// IndexOne embeds a single fresh note right after ingest. Failures are
// silent: the backfill picks the note up later.
func IndexOne(sqldb *sql.DB, noteID int64, body, baseURL, model string) {
	if baseURL == "" || model == "" {
		return
	}
	vecs, err := embed.Fetch(baseURL, model, []string{body})
	if err != nil || len(vecs) == 0 {
		return
	}
	sqldb.Exec(
		`INSERT OR IGNORE INTO embeddings_reserved (note_id, model, dim, vec) VALUES (?, ?, ?, ?)`,
		noteID, model, len(vecs[0]), encodeVec(vecs[0]),
	)
}

// IndexAll embeds everything missing, batch by batch. A failing batch stops
// the run with what was indexed so far; the error names the cause.
func IndexAll(sqldb *sql.DB, baseURL, model string) (int, error) {
	total := 0
	for {
		n, err := IndexBatch(sqldb, baseURL, model, 32)
		total += n
		if err != nil {
			return total, err
		}
		if n == 0 {
			return total, nil
		}
	}
}

// Cosine similarity; mismatched or empty vectors score lowest.
func Cosine(a, b []float32) float64 {
	if len(a) == 0 || len(b) == 0 || len(a) != len(b) {
		return -2
	}
	var dot, na, nb float64
	for i := range a {
		dot += float64(a[i]) * float64(b[i])
		na += float64(a[i]) * float64(a[i])
		nb += float64(b[i]) * float64(b[i])
	}
	if na == 0 || nb == 0 {
		return -2
	}
	return dot / (math.Sqrt(na) * math.Sqrt(nb))
}

// SemanticCandidates ranks tag/date-filtered notes by similarity without
// applying the text query. The search page merges these after keyword hits.
func SemanticCandidates(sqldb *sql.DB, f Filter, queryVec []float32) ([]Note, error) {
	qf := f
	qf.Query = ""
	qf.Limit = 500
	qf.Offset = 0
	candidates, _, err := List(sqldb, qf)
	if err != nil {
		return nil, err
	}
	return RankSemantic(sqldb, queryVec, candidates), nil
}

// MergeRanked puts keyword hits first (newest first), then semantic-only
// neighbours in score order. Either side may be empty.
func MergeRanked(keyword, ranked []Note) []Note {
	seen := make(map[int64]bool, len(keyword))
	out := make([]Note, 0, len(keyword)+len(ranked))
	for _, n := range keyword {
		if !seen[n.ID] {
			seen[n.ID] = true
			out = append(out, n)
		}
	}
	for _, n := range ranked {
		if !seen[n.ID] {
			seen[n.ID] = true
			out = append(out, n)
		}
	}
	return out
}

// RankSemantic reorders candidates by similarity to the query vector.
// Notes with no (or a mismatched) vector sink to the end in list order.
func RankSemantic(sqldb *sql.DB, query []float32, candidates []Note) []Note {
	type scored struct {
		note  Note
		score float64
		order int
	}
	vecs := loadVectors(sqldb, candidates)
	list := make([]scored, len(candidates))
	for i, n := range candidates {
		list[i] = scored{note: n, score: Cosine(query, vecs[n.ID]), order: i}
	}
	for i := 1; i < len(list); i++ {
		for j := i; j > 0 && (list[j].score > list[j-1].score ||
			(list[j].score == list[j-1].score && list[j].order < list[j-1].order)); j-- {
			list[j], list[j-1] = list[j-1], list[j]
		}
	}
	out := make([]Note, len(candidates))
	for i, s := range list {
		out[i] = s.note
	}
	return out
}

func loadVectors(sqldb *sql.DB, candidates []Note) map[int64][]float32 {
	out := map[int64][]float32{}
	if len(candidates) == 0 {
		return out
	}
	ph := strings.TrimRight(strings.Repeat("?,", len(candidates)), ",")
	args := make([]interface{}, len(candidates))
	for i, n := range candidates {
		args[i] = n.ID
	}
	rows, err := sqldb.Query(`SELECT note_id, vec FROM embeddings_reserved WHERE note_id IN (`+ph+`)`, args...)
	if err != nil {
		return out
	}
	defer rows.Close()
	for rows.Next() {
		var id int64
		var raw []byte
		if rows.Scan(&id, &raw) == nil {
			out[id] = decodeVec(raw)
		}
	}
	return out
}

func SetSetting(sqldb interface {
	Exec(string, ...any) (sql.Result, error)
}, key, value string) error {
	_, err := sqldb.Exec(`INSERT INTO settings (key, value) VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value`, key, value)
	return err
}
