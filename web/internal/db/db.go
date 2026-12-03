// Package db opens SQLite files and applies forward migrations stamped in
// PRAGMA user_version, mirroring the Qt client's Store runner: each step
// runs in its own transaction, and before a step changes an existing
// database a copy is kept as <path>.bak-v<old version>.
package db

import (
	"database/sql"
	"fmt"
	"io"
	"os"
	"path/filepath"

	_ "modernc.org/sqlite"
)

// Step is one forward migration, oldest first.
type Step struct {
	Version int
	SQL     []string
}

// Migrate brings path up to the newest step in steps. A missing file is
// created; user_version 0 with existing tables is stamped, never rebuilt.
func Migrate(path string, steps []Step) (*sql.DB, error) {
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		return nil, err
	}
	sqldb, err := sql.Open("sqlite", path+"?cache=shared")
	if err != nil {
		return nil, err
	}
	if _, err := sqldb.Exec(`PRAGMA journal_mode=WAL; PRAGMA busy_timeout=5000; PRAGMA foreign_keys=ON`); err != nil {
		sqldb.Close()
		return nil, err
	}
	var version int
	if err := sqldb.QueryRow(`PRAGMA user_version`).Scan(&version); err != nil {
		sqldb.Close()
		return nil, err
	}
	for _, s := range steps {
		if s.Version <= version {
			continue
		}
		if version > 0 {
			if err := backup(path, version); err != nil {
				sqldb.Close()
				return nil, fmt.Errorf("backup before v%d: %w", s.Version, err)
			}
		}
		tx, err := sqldb.Begin()
		if err != nil {
			sqldb.Close()
			return nil, err
		}
		for _, stmt := range s.SQL {
			if _, err := tx.Exec(stmt); err != nil {
				tx.Rollback()
				sqldb.Close()
				return nil, fmt.Errorf("migrate to v%d: %w", s.Version, err)
			}
		}
		if _, err := tx.Exec(fmt.Sprintf(`PRAGMA user_version=%d`, s.Version)); err != nil {
			tx.Rollback()
			sqldb.Close()
			return nil, err
		}
		if err := tx.Commit(); err != nil {
			sqldb.Close()
			return nil, err
		}
		version = s.Version
	}
	return sqldb, nil
}

func backup(path string, version int) error {
	src, err := os.Open(path)
	if err != nil {
		return err
	}
	defer src.Close()
	dst, err := os.Create(fmt.Sprintf("%s.bak-v%d", path, version))
	if err != nil {
		return err
	}
	defer dst.Close()
	_, err = io.Copy(dst, src)
	return err
}
