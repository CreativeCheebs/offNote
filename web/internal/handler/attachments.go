package handler

import (
	"crypto/sha256"
	"database/sql"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"log"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"

	"offnote-web/internal/auth"
	"offnote-web/internal/notes"
)

// Uploads are limited per address (generous: behind a Docker bridge every
// client may share one) and per account; downloads per account.
var attachmentPutGate = &loginGate{hits: map[string][]time.Time{}, limit: 240}
var attachmentPutUserGate = &loginGate{hits: map[string][]time.Time{}, limit: 60}
var attachmentGetGate = &loginGate{hits: map[string][]time.Time{}, limit: 600}

// attachmentDir is <data>/attachments/user_<id>. File names inside it are
// only ever a validated 64-character lowercase hex SHA-256.
func (s *Server) attachmentDir(userID int64) string {
	return filepath.Join(s.DataDir, "attachments", fmt.Sprintf("user_%d", userID))
}

func (s *Server) attachmentPath(userID int64, sha string) string {
	return filepath.Join(s.attachmentDir(userID), sha)
}

func (s *Server) attachmentStored(userID int64, sha string) bool {
	if !notes.ValidSHA256(sha) {
		return false
	}
	fi, err := os.Stat(s.attachmentPath(userID, sha))
	return err == nil && fi.Mode().IsRegular()
}

// markPulled sets attachment_available on pulled notes that name a file.
func (s *Server) markPulled(userID int64, items []notes.SyncNote) {
	for i := range items {
		if a := items[i].Attachment; a != nil {
			ok := s.attachmentStored(userID, a.SHA256)
			items[i].AttachmentAvailable = &ok
		}
	}
}

// markListed sets AttachmentAvailable on timeline notes.
func (s *Server) markListed(userID int64, items []notes.Note) {
	for i := range items {
		if items[i].AttachmentSHA != "" {
			items[i].AttachmentAvailable = s.attachmentStored(userID, items[i].AttachmentSHA)
		}
	}
}

// apiPutAttachment stores one voice recording or drawing. Only native
// clients upload (Bearer). The body is streamed to a temp file in the
// user's directory while hashing, compared with the name, then renamed
// into place, so a half-written or mismatched file is never served.
func (s *Server) apiPutAttachment(w http.ResponseWriter, r *http.Request) {
	setNoStore(w)
	if !strings.HasPrefix(r.Header.Get("Authorization"), "Bearer ") {
		writeJSON(w, http.StatusUnauthorized, map[string]string{"error": "device bearer token required"})
		return
	}
	if rateLimitedBy(w, r, attachmentPutGate) {
		return
	}
	// A slow sender cannot hold the connection open forever. The recorder
	// used in tests does not support deadlines; that is fine.
	_ = http.NewResponseController(w).SetReadDeadline(time.Now().Add(uploadTimeout))
	s.requireAuthJSON(s.putAttachment)(w, r)
}

func (s *Server) putAttachment(w http.ResponseWriter, r *http.Request, u auth.User, udb *sql.DB) {
	if rateLimitedUser(w, u, attachmentPutUserGate) {
		return
	}
	if !uploads.start(u.ID) {
		w.Header().Set("Retry-After", "10")
		writeJSON(w, http.StatusTooManyRequests, map[string]string{"error": "Two uploads are already running for this account - try again when they finish."})
		return
	}
	defer uploads.done(u.ID)
	// Hex is case-insensitive; the stored name is always lowercase.
	sha := strings.ToLower(r.PathValue("sha256"))
	if !notes.ValidSHA256(sha) {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "the address must end in a 64-character hex sha256"})
		return
	}
	mt := notes.NormalizeMime(r.Header.Get("Content-Type"))
	if mt == "" {
		writeJSON(w, http.StatusUnsupportedMediaType, map[string]string{"error": "Content-Type must be audio/mp4, audio/mpeg, audio/aac, audio/ogg, audio/webm, audio/wav or image/png"})
		return
	}
	if r.ContentLength > notes.MaxAttachmentSize {
		writeJSON(w, http.StatusRequestEntityTooLarge, map[string]string{"error": "attachments can be up to 50 MB"})
		return
	}
	dir := s.attachmentDir(u.ID)
	final := s.attachmentPath(u.ID, sha)
	if fi, err := os.Stat(final); err == nil && fi.Mode().IsRegular() {
		// Idempotent, but the body is still checked so a client with wrong
		// bytes learns about it instead of believing they were stored.
		hash := sha256.New()
		if _, err := io.Copy(hash, http.MaxBytesReader(w, r.Body, notes.MaxAttachmentSize)); err != nil || hex.EncodeToString(hash.Sum(nil)) != sha {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": "the uploaded bytes do not match the sha256 in the address"})
			return
		}
		if err := notes.RecordAttachment(udb, sha, mt, fi.Size()); err != nil {
			writeJSON(w, http.StatusInternalServerError, map[string]string{"error": "could not record the attachment"})
			return
		}
		stored, _ := notes.AttachmentMime(udb, sha)
		writeJSON(w, http.StatusOK, map[string]interface{}{"sha256": sha, "mime": stored, "size": fi.Size(), "stored": "already"})
		return
	}
	used, err := notes.AttachmentBytes(udb)
	if err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]string{"error": "could not check storage"})
		return
	}
	remaining := s.AttachmentQuota - used
	if remaining <= 0 || (r.ContentLength > 0 && r.ContentLength > remaining) {
		writeJSON(w, http.StatusInsufficientStorage, map[string]string{"error": "This account's storage for recordings and drawings is full."})
		return
	}
	if !diskHasRoom(s.DataDir) {
		writeJSON(w, http.StatusInsufficientStorage, map[string]string{"error": "The server is nearly out of disk space - try again later."})
		return
	}
	limit := int64(notes.MaxAttachmentSize)
	if remaining < limit {
		limit = remaining
	}
	if err := os.MkdirAll(dir, 0o700); err != nil {
		log.Printf("attachment dir for user %d: %v", u.ID, err)
		writeJSON(w, http.StatusInternalServerError, map[string]string{"error": "could not store the attachment"})
		return
	}
	sweepStaleUploads(dir)
	tmp, err := os.CreateTemp(dir, ".upload-*")
	if err != nil {
		log.Printf("attachment temp for user %d: %v", u.ID, err)
		writeJSON(w, http.StatusInternalServerError, map[string]string{"error": "could not store the attachment"})
		return
	}
	tmpName := tmp.Name()
	defer os.Remove(tmpName) // no-op after a successful rename
	hash := sha256.New()
	size, err := io.Copy(io.MultiWriter(tmp, hash), http.MaxBytesReader(w, r.Body, limit))
	if cerr := tmp.Close(); err == nil {
		err = cerr
	}
	if err != nil {
		var tooBig *http.MaxBytesError
		if errors.As(err, &tooBig) && limit < notes.MaxAttachmentSize {
			writeJSON(w, http.StatusInsufficientStorage, map[string]string{"error": "This account's storage for recordings and drawings is full."})
			return
		}
		if errors.As(err, &tooBig) {
			writeJSON(w, http.StatusRequestEntityTooLarge, map[string]string{"error": "attachments can be up to 50 MB"})
			return
		}
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "the upload did not finish"})
		return
	}
	if size == 0 {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "the upload is empty"})
		return
	}
	if hex.EncodeToString(hash.Sum(nil)) != sha {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "the uploaded bytes do not match the sha256 in the address"})
		return
	}
	if err := os.Rename(tmpName, final); err != nil {
		log.Printf("attachment rename for user %d: %v", u.ID, err)
		writeJSON(w, http.StatusInternalServerError, map[string]string{"error": "could not store the attachment"})
		return
	}
	if err := notes.RecordAttachment(udb, sha, mt, size); err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]string{"error": "could not record the attachment"})
		return
	}
	writeJSON(w, http.StatusCreated, map[string]interface{}{"sha256": sha, "mime": mt, "size": size, "stored": "new"})
}

// apiGetAttachment streams a stored file (GET) or answers its presence
// (HEAD) for the browser session or a device token. Range requests work,
// so audio can seek.
func (s *Server) apiGetAttachment(w http.ResponseWriter, r *http.Request, u auth.User, udb *sql.DB) {
	if rateLimitedUser(w, u, attachmentGetGate) {
		return
	}
	sha := strings.ToLower(r.PathValue("sha256"))
	if !notes.ValidSHA256(sha) {
		http.NotFound(w, r)
		return
	}
	mt, known := notes.AttachmentMime(udb, sha)
	f, err := os.Open(s.attachmentPath(u.ID, sha))
	if err != nil || !known {
		if f != nil {
			f.Close()
		}
		w.Header().Set("Cache-Control", "no-store")
		http.NotFound(w, r)
		return
	}
	defer f.Close()
	fi, err := f.Stat()
	if err != nil || !fi.Mode().IsRegular() {
		http.NotFound(w, r)
		return
	}
	h := w.Header()
	h.Set("Content-Type", mt)
	h.Set("X-Content-Type-Options", "nosniff")
	h.Set("Cache-Control", "private, no-cache")
	h.Set("Content-Security-Policy", "default-src 'none'; sandbox")
	if strings.HasPrefix(mt, "audio/") || mt == "image/png" {
		h.Set("Content-Disposition", "inline")
	} else {
		h.Set("Content-Disposition", "attachment")
	}
	http.ServeContent(w, r, "", fi.ModTime(), f)
}

// uploadTimeout bounds how long one attachment PUT may take to arrive.
const uploadTimeout = 5 * time.Minute

// maxUploadsPerUser caps concurrent attachment uploads per account.
const maxUploadsPerUser = 2

type uploadTracker struct {
	mu      sync.Mutex
	running map[int64]int
}

var uploads = &uploadTracker{running: map[int64]int{}}

func (t *uploadTracker) start(userID int64) bool {
	t.mu.Lock()
	defer t.mu.Unlock()
	if t.running[userID] >= maxUploadsPerUser {
		return false
	}
	t.running[userID]++
	return true
}

func (t *uploadTracker) done(userID int64) {
	t.mu.Lock()
	defer t.mu.Unlock()
	if t.running[userID]--; t.running[userID] <= 0 {
		delete(t.running, userID)
	}
}

// attachmentQuotaFromEnv reads OFFNOTE_ATTACHMENT_QUOTA_MB (default 5120,
// so 5 GB per account).
func attachmentQuotaFromEnv() int64 {
	mb := int64(5120)
	if v := strings.TrimSpace(os.Getenv("OFFNOTE_ATTACHMENT_QUOTA_MB")); v != "" {
		if n, err := strconv.ParseInt(v, 10, 64); err == nil && n > 0 {
			mb = n
		} else {
			log.Printf("OFFNOTE_ATTACHMENT_QUOTA_MB is not a positive number; using %d", mb)
		}
	}
	return mb << 20
}

// minFreeDisk is the free space below which uploads are refused.
var minFreeDisk uint64 = 1 << 30

// diskHasRoom is best effort: when free space cannot be read (or on an
// OS without the check) uploads are allowed.
func diskHasRoom(dir string) bool {
	free, ok := freeDiskBytes(dir)
	return !ok || free >= minFreeDisk
}

// sweepStaleUploads removes .upload-* temp files older than an hour under
// root (a user directory, or the attachments directory and its user_*
// children). They are left only by a crash mid-upload.
func sweepStaleUploads(root string) {
	cutoff := time.Now().Add(-time.Hour)
	patterns := []string{filepath.Join(root, ".upload-*"), filepath.Join(root, "user_*", ".upload-*")}
	for _, p := range patterns {
		matches, _ := filepath.Glob(p)
		for _, m := range matches {
			if fi, err := os.Lstat(m); err == nil && fi.Mode().IsRegular() && fi.ModTime().Before(cutoff) {
				os.Remove(m)
			}
		}
	}
}
