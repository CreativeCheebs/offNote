package handler

import (
	"crypto/sha256"
	"database/sql"
	"encoding/hex"
	"log"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"time"

	"offnote-web/internal/auth"
	"offnote-web/internal/notes"
)

// exportGate limits full-database exports per account; each one copies the
// database and reads every attachment.
var exportGate = &loginGate{hits: map[string][]time.Time{}, limit: 5}

// exportSQLite streams one self-contained SQLite file: a consistent copy of
// the account's notes database (without account_config, which holds API
// keys and tokens), a files table with every referenced recording and
// drawing, and export_info. Nothing from auth.db is included.
func (s *Server) exportSQLite(w http.ResponseWriter, r *http.Request, u auth.User, udb *sql.DB) {
	setNoStore(w)
	if rateLimitedUser(w, u, exportGate) {
		return
	}
	tmpRoot := filepath.Join(s.DataDir, "tmp")
	if err := os.MkdirAll(tmpRoot, 0o700); err != nil {
		http.Error(w, "Could not build the export.", http.StatusInternalServerError)
		return
	}
	dir, err := os.MkdirTemp(tmpRoot, "export-*")
	if err != nil {
		http.Error(w, "Could not build the export.", http.StatusInternalServerError)
		return
	}
	defer os.RemoveAll(dir)
	out := filepath.Join(dir, "export.sqlite")
	if err := s.buildExport(udb, u.ID, out); err != nil {
		log.Printf("export for user %d: %v", u.ID, err)
		http.Error(w, "Could not build the export.", http.StatusInternalServerError)
		return
	}
	f, err := os.Open(out)
	if err != nil {
		http.Error(w, "Could not build the export.", http.StatusInternalServerError)
		return
	}
	defer f.Close()
	fi, err := f.Stat()
	if err != nil {
		http.Error(w, "Could not build the export.", http.StatusInternalServerError)
		return
	}
	h := w.Header()
	h.Set("Content-Type", "application/vnd.sqlite3")
	h.Set("Content-Disposition", `attachment; filename="offnote-export-`+time.Now().UTC().Format("2006-01-02")+`.sqlite"`)
	h.Set("X-Content-Type-Options", "nosniff")
	h.Set("Content-Length", strconv.FormatInt(fi.Size(), 10))
	if r.Method == http.MethodHead {
		return
	}
	http.ServeContent(w, r, "", time.Time{}, f)
}

// buildExport writes the export database to out (which must not exist).
func (s *Server) buildExport(udb *sql.DB, userID int64, out string) error {
	// VACUUM INTO writes a transactionally consistent copy, WAL included.
	if _, err := udb.Exec(`VACUUM INTO ?`, out); err != nil {
		return err
	}
	cp, err := sql.Open("sqlite", out)
	if err != nil {
		return err
	}
	defer cp.Close()
	cp.SetMaxOpenConns(1)
	// Secrets: drop the table, then VACUUM so freed pages are rewritten and
	// no fragment of the old rows stays in the file.
	if _, err := cp.Exec(`PRAGMA secure_delete=ON`); err != nil {
		return err
	}
	if _, err := cp.Exec(`DROP TABLE IF EXISTS account_config`); err != nil {
		return err
	}
	if _, err := cp.Exec(`CREATE TABLE files (sha256 TEXT PRIMARY KEY, mime TEXT, size INTEGER, data BLOB)`); err != nil {
		return err
	}
	if _, err := cp.Exec(`CREATE TABLE export_info (key TEXT PRIMARY KEY, value TEXT)`); err != nil {
		return err
	}
	rows, err := cp.Query(`SELECT attachment_sha256, MAX(COALESCE(attachment_mime, '')) FROM notes WHERE attachment_sha256 IS NOT NULL AND attachment_sha256 != '' GROUP BY attachment_sha256`)
	if err != nil {
		return err
	}
	type ref struct{ sha, mime string }
	var refs []ref
	for rows.Next() {
		var x ref
		if err := rows.Scan(&x.sha, &x.mime); err != nil {
			rows.Close()
			return err
		}
		refs = append(refs, x)
	}
	if err := rows.Close(); err != nil {
		return err
	}
	have, missing := 0, 0
	for _, x := range refs {
		data, ok := s.readAttachment(userID, x.sha)
		if !ok {
			missing++
			continue
		}
		mt := x.mime
		if m, known := notes.AttachmentMime(udb, x.sha); known {
			mt = m
		}
		if _, err := cp.Exec(`INSERT INTO files (sha256, mime, size, data) VALUES (?, ?, ?, ?)`, x.sha, mt, len(data), data); err != nil {
			return err
		}
		have++
	}
	var noteCount int
	if err := cp.QueryRow(`SELECT COUNT(*) FROM notes`).Scan(&noteCount); err != nil {
		return err
	}
	info := [][2]string{
		{"server_version", Version},
		{"exported_at", time.Now().UTC().Format(time.RFC3339)},
		{"note_count", strconv.Itoa(noteCount)},
		{"file_count", strconv.Itoa(have)},
		{"missing_count", strconv.Itoa(missing)},
	}
	for _, kv := range info {
		if _, err := cp.Exec(`INSERT INTO export_info (key, value) VALUES (?, ?)`, kv[0], kv[1]); err != nil {
			return err
		}
	}
	if _, err := cp.Exec(`VACUUM`); err != nil {
		return err
	}
	// Leave a single self-contained file: no -wal or -shm sidecars.
	_, err = cp.Exec(`PRAGMA journal_mode=DELETE`)
	return err
}

// readAttachment returns the bytes of a stored file whose content still
// hashes to its name; a missing, irregular or altered file is not returned.
func (s *Server) readAttachment(userID int64, sha string) ([]byte, bool) {
	if !notes.ValidSHA256(sha) {
		return nil, false
	}
	p := s.attachmentPath(userID, sha)
	if fi, err := os.Lstat(p); err != nil || !fi.Mode().IsRegular() {
		return nil, false
	}
	data, err := os.ReadFile(p)
	if err != nil {
		return nil, false
	}
	sum := sha256.Sum256(data)
	if hex.EncodeToString(sum[:]) != sha {
		return nil, false
	}
	return data, true
}
