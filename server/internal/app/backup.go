package app

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"os"
	"path/filepath"
	"time"
)

const manifestName = "manifest.json"

type manifest struct {
	Version   int    `json:"version"`
	CreatedAt string `json:"createdAt"`
	DBSHA256  string `json:"dbSha256"`
	Files     int    `json:"files"`
}

func emptyDir(dir string) error {
	entries, err := os.ReadDir(dir)
	if errors.Is(err, fs.ErrNotExist) {
		return os.MkdirAll(dir, 0o700)
	}
	if err != nil {
		return err
	}
	if len(entries) > 0 {
		return fmt.Errorf("la carpeta %s no está vacía", dir)
	}
	return nil
}

// copyVerified copies a file, flushes it and checks its digest.
func copyVerified(from, to, digest string) error {
	in, err := os.Open(from)
	if err != nil {
		return err
	}
	defer in.Close()
	out, err := os.OpenFile(to, os.O_WRONLY|os.O_CREATE|os.O_EXCL, 0o600)
	if err != nil {
		return err
	}
	defer out.Close()
	if _, err := io.Copy(out, in); err != nil {
		return err
	}
	if err := out.Sync(); err != nil {
		return err
	}
	got, _, err := fileDigest(to)
	if err != nil {
		return err
	}
	if got != digest {
		return fmt.Errorf("archivo dañado: el resumen de %s no coincide", filepath.Base(from))
	}
	return nil
}

func openSnapshot(path string) (*sql.DB, error) {
	return sql.Open("sqlite", "file:"+path+"?mode=ro&immutable=1")
}

// blobList returns the files a database refers to, as (family, digest) pairs.
func blobList(ctx context.Context, dbPath string) ([][2]string, error) {
	db, err := openSnapshot(dbPath)
	if err != nil {
		return nil, err
	}
	defer db.Close()
	rows, err := db.QueryContext(ctx, "SELECT DISTINCT family_id, sha256 FROM objects ORDER BY 1, 2")
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out [][2]string
	for rows.Next() {
		var family, digest string
		if err := rows.Scan(&family, &digest); err != nil {
			return nil, err
		}
		if !isUUID(family) || !hashPattern.MatchString(digest) {
			return nil, errors.New("la base de datos tiene una referencia a un archivo que no es válida")
		}
		out = append(out, [2]string{family, digest})
	}
	return out, rows.Err()
}

func blobIn(root string, b [2]string) string {
	return filepath.Join(root, "blobs", b[0], b[1][:2], b[1])
}

func copyBlobs(ctx context.Context, blobs [][2]string, from, to string) error {
	for _, b := range blobs {
		if err := ctx.Err(); err != nil {
			return err
		}
		target := blobIn(to, b)
		if err := makeDurableDir(to, filepath.Dir(target)); err != nil {
			return err
		}
		if err := copyVerified(blobIn(from, b), target, b[1]); err != nil {
			return err
		}
		if err := syncDir(filepath.Dir(target)); err != nil {
			return err
		}
	}
	return nil
}

// Backup writes a consistent copy while the server keeps running: first an
// online snapshot of the database, then the files it refers to, which never
// change once stored.
func (s *Store) Backup(ctx context.Context, dest string) (files int, err error) {
	if err := emptyDir(dest); err != nil {
		return 0, err
	}
	dbCopy := filepath.Join(dest, "carlos.db")
	if _, err := s.db.ExecContext(ctx, "VACUUM INTO ?", dbCopy); err != nil {
		return 0, err
	}
	if err := os.Chmod(dbCopy, 0o600); err != nil {
		return 0, err
	}
	blobs, err := blobList(ctx, dbCopy)
	if err != nil {
		return 0, err
	}
	if err := copyBlobs(ctx, blobs, s.dir, dest); err != nil {
		return 0, err
	}
	f, err := os.Open(dbCopy)
	if err != nil {
		return 0, err
	}
	err = f.Sync()
	f.Close()
	if err != nil {
		return 0, err
	}
	m := manifest{Version: 1, CreatedAt: time.Now().UTC().Format(time.RFC3339), Files: len(blobs)}
	if m.DBSHA256, _, err = fileDigest(dbCopy); err != nil {
		return 0, err
	}
	data, err := json.Marshal(m)
	if err != nil {
		return 0, err
	}
	// The manifest is written last: a copy without it is incomplete.
	out, err := os.OpenFile(filepath.Join(dest, manifestName), os.O_WRONLY|os.O_CREATE|os.O_EXCL, 0o600)
	if err != nil {
		return 0, err
	}
	defer out.Close()
	if _, err := out.Write(data); err != nil {
		return 0, err
	}
	if err := out.Sync(); err != nil {
		return 0, err
	}
	return len(blobs), syncDir(dest)
}

// VerifyBackup checks the database and every file of a copy.
func VerifyBackup(ctx context.Context, dir string) (files int, err error) {
	data, err := os.ReadFile(filepath.Join(dir, manifestName))
	if err != nil {
		return 0, fmt.Errorf("la copia no está completa: %w", err)
	}
	var m manifest
	if err := json.Unmarshal(data, &m); err != nil || m.Version != 1 {
		return 0, errors.New("no puedo leer el manifiesto de la copia")
	}
	dbCopy := filepath.Join(dir, "carlos.db")
	got, _, err := fileDigest(dbCopy)
	if err != nil {
		return 0, err
	}
	if got != m.DBSHA256 {
		return 0, errors.New("archivo dañado: el resumen de la base de datos no coincide")
	}
	db, err := openSnapshot(dbCopy)
	if err != nil {
		return 0, err
	}
	defer db.Close()
	var check string
	if err := db.QueryRowContext(ctx, "PRAGMA integrity_check").Scan(&check); err != nil || check != "ok" {
		return 0, errors.New("la base de datos de la copia no pasa la comprobación de integridad")
	}
	// The database is the source of truth for which files must be there.
	blobs, err := blobList(ctx, dbCopy)
	if err != nil {
		return 0, err
	}
	for _, b := range blobs {
		got, _, err := fileDigest(blobIn(dir, b))
		if err != nil {
			return 0, err
		}
		if got != b[1] {
			return 0, fmt.Errorf("archivo dañado: el resumen de %s no coincide", b[1])
		}
	}
	return len(blobs), nil
}

// Restore fills an empty data directory from a verified copy.
func Restore(ctx context.Context, from, dataDir string) (files int, err error) {
	if _, err := VerifyBackup(ctx, from); err != nil {
		return 0, err
	}
	// A volume mount point may hold the filesystem's lost+found.
	entries, err := os.ReadDir(dataDir)
	if err != nil && !errors.Is(err, fs.ErrNotExist) {
		return 0, err
	}
	for _, e := range entries {
		if e.Name() != "lost+found" {
			return 0, fmt.Errorf("la carpeta de datos %s no está vacía: aparta antes los datos antiguos", dataDir)
		}
	}
	dbCopy := filepath.Join(from, "carlos.db")
	blobs, err := blobList(ctx, dbCopy)
	if err != nil {
		return 0, err
	}
	if err := os.MkdirAll(dataDir, 0o700); err != nil {
		return 0, err
	}
	if err := copyBlobs(ctx, blobs, from, dataDir); err != nil {
		return 0, err
	}
	digest, _, err := fileDigest(dbCopy)
	if err != nil {
		return 0, err
	}
	if err := copyVerified(dbCopy, filepath.Join(dataDir, "carlos.db"), digest); err != nil {
		return 0, err
	}
	store, err := OpenStore(ctx, dataDir)
	if err != nil {
		return 0, err
	}
	defer store.Close()
	// Half finished uploads were not copied, and old cursors must not be trusted.
	if _, err := store.db.ExecContext(ctx, "DELETE FROM uploads"); err != nil {
		return 0, err
	}
	return len(blobs), store.ResetCursors(ctx)
}
