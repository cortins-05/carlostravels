package app

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"time"

	_ "modernc.org/sqlite" // pure Go driver, so CGO stays off
)

const schemaVersion = 1

const schema = `
CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT NOT NULL);
CREATE TABLE families (
  id TEXT PRIMARY KEY,
  name TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  used_bytes INTEGER NOT NULL DEFAULT 0,
  last_cursor INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE devices (
  family_id TEXT NOT NULL REFERENCES families(id),
  device_id TEXT NOT NULL,
  name TEXT NOT NULL,
  token_id TEXT NOT NULL UNIQUE,
  token_hash BLOB NOT NULL,
  created_at INTEGER NOT NULL,
  last_seen_at INTEGER NOT NULL,
  revoked_at INTEGER,
  PRIMARY KEY (family_id, device_id)
);
-- family_id NULL is a bootstrap code: it can only create a new family.
CREATE TABLE invites (
  id TEXT PRIMARY KEY,
  secret_hash BLOB NOT NULL,
  family_id TEXT REFERENCES families(id),
  created_by TEXT,
  expires_at INTEGER NOT NULL,
  used_at INTEGER
);
CREATE TABLE batches (
  family_id TEXT NOT NULL REFERENCES families(id),
  cursor INTEGER NOT NULL,
  trip_id TEXT NOT NULL,
  device_id TEXT NOT NULL,
  seq INTEGER NOT NULL,
  sha256 TEXT NOT NULL,
  content BLOB NOT NULL,
  PRIMARY KEY (family_id, cursor),
  UNIQUE (family_id, trip_id, device_id, seq)
);
CREATE TABLE objects (
  family_id TEXT NOT NULL REFERENCES families(id),
  trip_id TEXT NOT NULL,
  kind TEXT NOT NULL,
  media_id TEXT NOT NULL,
  ext TEXT NOT NULL,
  size INTEGER NOT NULL,
  sha256 TEXT NOT NULL,
  PRIMARY KEY (family_id, trip_id, kind, media_id, ext)
);
CREATE INDEX objects_blob ON objects (family_id, sha256);
CREATE TABLE uploads (
  id TEXT PRIMARY KEY,
  family_id TEXT NOT NULL REFERENCES families(id),
  trip_id TEXT NOT NULL,
  kind TEXT NOT NULL,
  media_id TEXT NOT NULL,
  ext TEXT NOT NULL,
  size INTEGER NOT NULL,
  sha256 TEXT NOT NULL,
  updated_at INTEGER NOT NULL,
  UNIQUE (family_id, trip_id, kind, media_id, ext)
);
`

// Store is the SQLite database plus the files under the data directory.
type Store struct {
	db  *sql.DB
	dir string
}

func dbDSN(path string) string {
	// Path comes from the operator, never from a request.
	return "file:" + path + "?_txlock=immediate" +
		"&_pragma=busy_timeout(10000)&_pragma=journal_mode(WAL)" +
		"&_pragma=synchronous(FULL)&_pragma=foreign_keys(1)"
}

// OpenStore opens or creates the data directory.
func OpenStore(ctx context.Context, dir string) (*Store, error) {
	for _, d := range []string{dir, filepath.Join(dir, "blobs"), filepath.Join(dir, "uploads")} {
		if err := os.MkdirAll(d, 0o700); err != nil {
			return nil, fmt.Errorf("no puedo crear %s: revisa que la carpeta de datos pertenezca al usuario 65532 (%w)", d, err)
		}
	}
	db, err := sql.Open("sqlite", dbDSN(filepath.Join(dir, "carlos.db")))
	if err != nil {
		return nil, err
	}
	s := &Store{db: db, dir: dir}
	if err := s.migrate(ctx); err != nil {
		db.Close()
		return nil, fmt.Errorf("no puedo abrir la base de datos en %s: revisa los permisos de la carpeta de datos (%w)", dir, err)
	}
	return s, nil
}

func (s *Store) Close() error { return s.db.Close() }

func (s *Store) migrate(ctx context.Context) error {
	return s.tx(ctx, func(tx *sql.Tx) error {
		var version int
		if err := tx.QueryRow("PRAGMA user_version").Scan(&version); err != nil {
			return err
		}
		switch version {
		case schemaVersion:
			return nil
		case 0:
			if _, err := tx.Exec(schema); err != nil {
				return err
			}
			if _, err := tx.Exec("INSERT INTO meta VALUES ('epoch', ?)", randomHex(8)); err != nil {
				return err
			}
			_, err := tx.Exec(fmt.Sprintf("PRAGMA user_version = %d", schemaVersion))
			return err
		}
		return fmt.Errorf("la base de datos es de la versión %d y este programa no la admite", version)
	})
}

// tx runs fn in a write transaction. Writers are serialized by SQLite, which is
// what makes family cursors become visible in order.
func (s *Store) tx(ctx context.Context, fn func(*sql.Tx) error) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if err := fn(tx); err != nil {
		return err
	}
	return tx.Commit()
}

// Epoch identifies this history of cursors. It changes after a restore.
func (s *Store) Epoch(ctx context.Context) (string, error) {
	var v string
	err := s.db.QueryRowContext(ctx, "SELECT value FROM meta WHERE key = 'epoch'").Scan(&v)
	return v, err
}

// ResetCursors makes every phone pull from the beginning again.
func (s *Store) ResetCursors(ctx context.Context) error {
	_, err := s.db.ExecContext(ctx, "UPDATE meta SET value = ? WHERE key = 'epoch'", randomHex(8))
	return err
}

func now() int64 { return time.Now().UnixMilli() }

func notFound(err error) bool { return errors.Is(err, sql.ErrNoRows) }
