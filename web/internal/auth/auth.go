// Package auth owns the single shared database: users and cookie sessions.
// The first registered user is the admin; later users self-register.
// Passwords are bcrypt hashes; sessions are 32 random bytes in HttpOnly
// cookies, revocable by deleting the row.
package auth

import (
	"crypto/rand"
	"crypto/sha256"
	"database/sql"
	"encoding/hex"
	"errors"
	"strings"
	"time"
	"unicode"
	"unicode/utf8"

	"offnote-web/internal/db"

	"golang.org/x/crypto/bcrypt"
)

var steps = []db.Step{
	{Version: 1, SQL: []string{
		`CREATE TABLE IF NOT EXISTS users (id INTEGER PRIMARY KEY AUTOINCREMENT, username TEXT UNIQUE NOT NULL, pass_hash TEXT NOT NULL, is_admin INTEGER NOT NULL DEFAULT 0, created_at TEXT NOT NULL)`,
		`CREATE TABLE IF NOT EXISTS sessions (token TEXT PRIMARY KEY, user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE, expires_at TEXT NOT NULL)`,
	}},
	{Version: 2, SQL: []string{
		// Per-device sync tokens: only hashes touch the disk. A token is
		// shown once at mint time and never again.
		`CREATE TABLE IF NOT EXISTS device_tokens (id INTEGER PRIMARY KEY AUTOINCREMENT, user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE, label TEXT NOT NULL DEFAULT '', token_hash TEXT UNIQUE NOT NULL, created_at TEXT NOT NULL, last_used_at TEXT, expires_at TEXT NOT NULL, revoked_at TEXT)`,
		// Single-use pairing codes for native client enrollment: short-lived,
		// sync scope is implied (they only mint device tokens).
		`CREATE TABLE IF NOT EXISTS pairing_codes (code TEXT PRIMARY KEY, user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE, created_at TEXT NOT NULL, expires_at TEXT NOT NULL, used_at TEXT)`,
	}},
}

const sessionDays = 30

// Open migrates auth.db inside dataDir and returns it. Expired sessions
// are purged on open so the table cannot grow forever.
func Open(dataDir string) (*sql.DB, error) {
	sqldb, err := db.Migrate(dataDir+"/auth.db", steps)
	if err != nil {
		return nil, err
	}
	sqldb.Exec(`DELETE FROM sessions WHERE expires_at < ?`, time.Now().UTC().Format(time.RFC3339))
	return sqldb, nil
}

type User struct {
	ID       int64
	Username string
	IsAdmin  bool
}

// Register creates a user. With no users yet, it becomes the admin. The
// count+insert runs in one transaction so two simultaneous first
// registrations cannot both become admin.
func Register(sqldb *sql.DB, username, password string) (User, error) {
	username = strings.TrimSpace(username)
	if username == "" || password == "" {
		return User{}, errors.New("username and password are required")
	}
	if len(password) < 8 || len(password) > 72 {
		return User{}, errors.New("password must be 8 to 72 characters")
	}
	hash, err := bcrypt.GenerateFromPassword([]byte(password), bcrypt.DefaultCost)
	if err != nil {
		return User{}, err
	}
	tx, err := sqldb.Begin()
	if err != nil {
		return User{}, err
	}
	defer tx.Rollback()
	var count int
	if err := tx.QueryRow(`SELECT COUNT(*) FROM users`).Scan(&count); err != nil {
		return User{}, err
	}
	res, err := tx.Exec(
		`INSERT INTO users (username, pass_hash, is_admin, created_at) VALUES (?, ?, ?, ?)`,
		username, string(hash), count == 0, time.Now().UTC().Format(time.RFC3339),
	)
	if err != nil {
		return User{}, errors.New("that name is taken")
	}
	if err := tx.Commit(); err != nil {
		return User{}, err
	}
	id, _ := res.LastInsertId()
	return User{ID: id, Username: username, IsAdmin: count == 0}, nil
}

// Login checks the password and returns the user.
func Login(sqldb *sql.DB, username, password string) (User, error) {
	var u User
	var hash string
	var admin int
	err := sqldb.QueryRow(`SELECT id, username, pass_hash, is_admin FROM users WHERE username = ?`, username).
		Scan(&u.ID, &u.Username, &hash, &admin)
	if err != nil {
		return User{}, errors.New("wrong name or password")
	}
	if bcrypt.CompareHashAndPassword([]byte(hash), []byte(password)) != nil {
		return User{}, errors.New("wrong name or password")
	}
	u.IsAdmin = admin != 0
	return u, nil
}

// NewSession mints a session token for the user.
func NewSession(sqldb *sql.DB, userID int64) (string, error) {
	raw := make([]byte, 32)
	if _, err := rand.Read(raw); err != nil {
		return "", err
	}
	token := hex.EncodeToString(raw)
	exp := time.Now().UTC().Add(sessionDays * 24 * time.Hour).Format(time.RFC3339)
	if _, err := sqldb.Exec(`INSERT INTO sessions (token, user_id, expires_at) VALUES (?, ?, ?)`, token, userID, exp); err != nil {
		return "", err
	}
	return token, nil
}

// FromSession returns the session's user, or an error when unknown/expired.
func FromSession(sqldb *sql.DB, token string) (User, error) {
	var u User
	var admin int
	var exp string
	err := sqldb.QueryRow(
		`SELECT u.id, u.username, u.is_admin, s.expires_at FROM sessions s JOIN users u ON u.id = s.user_id WHERE s.token = ?`,
		token).Scan(&u.ID, &u.Username, &admin, &exp)
	if err != nil {
		return User{}, errors.New("not signed in")
	}
	t, err := time.Parse(time.RFC3339, exp)
	if err != nil || time.Now().UTC().After(t) {
		sqldb.Exec(`DELETE FROM sessions WHERE token = ?`, token)
		return User{}, errors.New("session expired")
	}
	u.IsAdmin = admin != 0
	return u, nil
}

// EndSession logs one session out; EndAllSessions logs the user out everywhere.
func EndSession(sqldb *sql.DB, token string) {
	sqldb.Exec(`DELETE FROM sessions WHERE token = ?`, token)
}

func EndAllSessions(sqldb *sql.DB, userID int64) error {
	tx, err := sqldb.Begin()
	if err != nil {
		return err
	}
	defer tx.Rollback()
	stamp := now()
	for _, query := range []struct {
		sql  string
		args []interface{}
	}{
		{`DELETE FROM sessions WHERE user_id = ?`, []interface{}{userID}},
		{`UPDATE device_tokens SET revoked_at = ? WHERE user_id = ? AND revoked_at IS NULL`, []interface{}{stamp, userID}},
		{`UPDATE pairing_codes SET used_at = ? WHERE user_id = ? AND used_at IS NULL`, []interface{}{stamp, userID}},
	} {
		if _, err := tx.Exec(query.sql, query.args...); err != nil {
			return err
		}
	}
	return tx.Commit()
}

func now() string { return time.Now().UTC().Format(time.RFC3339) }

func hashToken(raw string) string {
	sum := sha256.Sum256([]byte(raw))
	return hex.EncodeToString(sum[:])
}

func mintToken() (string, error) {
	raw := make([]byte, 32)
	if _, err := rand.Read(raw); err != nil {
		return "", err
	}
	return hex.EncodeToString(raw), nil
}

// Device is one enrolled sync client.
type Device struct {
	ID       int64
	Label    string
	Created  string
	LastUsed string
	Revoked  bool
}

// ValidateDeviceLabel accepts a short, readable name for a linked device.
func ValidateDeviceLabel(label string) (string, error) {
	label = strings.TrimSpace(label)
	if label == "" || !utf8.ValidString(label) || utf8.RuneCountInString(label) > 80 {
		return "", errors.New("device name must be 1 to 80 characters")
	}
	for _, r := range label {
		if unicode.IsControl(r) {
			return "", errors.New("device name cannot contain control characters")
		}
	}
	return label, nil
}

// RenameDevice updates only a device owned by the signed-in account.
func RenameDevice(sqldb *sql.DB, userID, deviceID int64, label string) error {
	label, err := ValidateDeviceLabel(label)
	if err != nil {
		return err
	}
	res, err := sqldb.Exec(`UPDATE device_tokens SET label = ? WHERE id = ? AND user_id = ? AND revoked_at IS NULL`, label, deviceID, userID)
	if err != nil {
		return err
	}
	n, err := res.RowsAffected()
	if err != nil {
		return err
	}
	if n != 1 {
		return sql.ErrNoRows
	}
	return nil
}

// MintDevice creates a per-device sync token. The raw token is returned
// once and never stored; only its hash hits the disk.
func MintDevice(sqldb *sql.DB, userID int64, label string, days int) (string, error) {
	raw, err := mintToken()
	if err != nil {
		return "", err
	}
	exp := time.Now().UTC().Add(time.Duration(days) * 24 * time.Hour).Format(time.RFC3339)
	if _, err := sqldb.Exec(
		`INSERT INTO device_tokens (user_id, label, token_hash, created_at, expires_at) VALUES (?, ?, ?, ?, ?)`,
		userID, strings.TrimSpace(label), hashToken(raw), now(), exp,
	); err != nil {
		return "", err
	}
	return raw, nil
}

// DeviceFromToken resolves a Bearer token to its user, touching last_used.
// Revoked, expired, or unknown tokens fail.
func DeviceFromToken(sqldb *sql.DB, raw string) (User, error) {
	var u User
	var admin int
	err := sqldb.QueryRow(
		`SELECT u.id, u.username, u.is_admin FROM device_tokens d JOIN users u ON u.id = d.user_id
		 WHERE d.token_hash = ? AND d.revoked_at IS NULL AND d.expires_at > ?`,
		hashToken(strings.TrimSpace(raw)), now(),
	).Scan(&u.ID, &u.Username, &admin)
	if err != nil {
		return User{}, errors.New("unknown or revoked device")
	}
	u.IsAdmin = admin != 0
	sqldb.Exec(`UPDATE device_tokens SET last_used_at = ? WHERE token_hash = ?`, now(), hashToken(strings.TrimSpace(raw)))
	return u, nil
}

func Devices(sqldb *sql.DB, userID int64) ([]Device, error) {
	rows, err := sqldb.Query(
		`SELECT id, label, created_at, COALESCE(last_used_at, ''), revoked_at IS NOT NULL FROM device_tokens WHERE user_id = ? ORDER BY id`,
		userID,
	)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Device
	for rows.Next() {
		var d Device
		if rows.Scan(&d.ID, &d.Label, &d.Created, &d.LastUsed, &d.Revoked) == nil {
			out = append(out, d)
		}
	}
	return out, rows.Err()
}

func RevokeDevice(sqldb *sql.DB, userID, deviceID int64) {
	sqldb.Exec(`UPDATE device_tokens SET revoked_at = ? WHERE id = ? AND user_id = ?`, now(), deviceID, userID)
}

// RevokeDeviceToken revokes only the device represented by this bearer token.
// The raw token is hashed before it is compared with stored credentials.
func RevokeDeviceToken(sqldb *sql.DB, raw string) error {
	res, err := sqldb.Exec(
		`UPDATE device_tokens SET revoked_at = ? WHERE token_hash = ? AND revoked_at IS NULL AND expires_at > ?`,
		now(), hashToken(strings.TrimSpace(raw)), now(),
	)
	if err != nil {
		return err
	}
	n, err := res.RowsAffected()
	if err != nil {
		return err
	}
	if n != 1 {
		return errors.New("unknown or revoked device")
	}
	return nil
}

// PairingCode is a short-lived single-use code for native client enrollment.
func NewPairingCode(sqldb *sql.DB, userID int64, minutes int) (code, expires string, err error) {
	raw := make([]byte, 9)
	if _, err := rand.Read(raw); err != nil {
		return "", "", err
	}
	code = hex.EncodeToString(raw)
	exp := time.Now().UTC().Add(time.Duration(minutes) * time.Minute).Format(time.RFC3339)
	tx, err := sqldb.Begin()
	if err != nil {
		return "", "", err
	}
	defer tx.Rollback()
	stamp := now()
	if _, err := tx.Exec(`UPDATE pairing_codes SET used_at = ? WHERE user_id = ? AND used_at IS NULL`, stamp, userID); err != nil {
		return "", "", err
	}
	if _, err := tx.Exec(
		`INSERT INTO pairing_codes (code, user_id, created_at, expires_at) VALUES (?, ?, ?, ?)`,
		code, userID, stamp, exp,
	); err != nil {
		return "", "", err
	}
	if err := tx.Commit(); err != nil {
		return "", "", err
	}
	return code, exp, nil
}

// RedeemPairing consumes a code for a device token. Used codes, expired
// codes, and unknown codes all fail identically.
func RedeemPairing(sqldb *sql.DB, code, label string, days int) (User, string, error) {
	tx, err := sqldb.Begin()
	if err != nil {
		return User{}, "", err
	}
	defer tx.Rollback()
	stamp := now()
	res, err := tx.Exec(
		`UPDATE pairing_codes SET used_at = ? WHERE code = ? AND used_at IS NULL AND expires_at > ?`,
		stamp, strings.TrimSpace(code), stamp,
	)
	if err != nil {
		return User{}, "", err
	}
	used, err := res.RowsAffected()
	if err != nil {
		return User{}, "", err
	}
	if used != 1 {
		return User{}, "", errors.New("that code is used, expired, or wrong")
	}
	var u User
	var admin int
	if err := tx.QueryRow(`SELECT users.id, users.username, users.is_admin FROM users JOIN pairing_codes ON pairing_codes.user_id = users.id WHERE pairing_codes.code = ?`, strings.TrimSpace(code)).Scan(&u.ID, &u.Username, &admin); err != nil {
		return User{}, "", err
	}
	u.IsAdmin = admin != 0
	raw, err := mintToken()
	if err != nil {
		return User{}, "", err
	}
	exp := time.Now().UTC().Add(time.Duration(days) * 24 * time.Hour).Format(time.RFC3339)
	if _, err := tx.Exec(
		`INSERT INTO device_tokens (user_id, label, token_hash, created_at, expires_at) VALUES (?, ?, ?, ?, ?)`,
		u.ID, strings.TrimSpace(label), hashToken(raw), now(), exp,
	); err != nil {
		return User{}, "", err
	}
	if err := tx.Commit(); err != nil {
		return User{}, "", err
	}
	return u, raw, nil
}
