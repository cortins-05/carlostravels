package app

import (
	"context"
	"crypto/sha256"
	"database/sql"
	"encoding/hex"
	"errors"
	"io"
	"io/fs"
	"os"
	"path/filepath"
	"sync"
	"syscall"
	"time"
)

const (
	kindMedia         = "media"
	kindOriginal      = "originals"
	maxPendingUploads = 500
	staleUpload       = 7 * 24 * time.Hour
)

// objectKey names a file of a trip. None of its parts ever becomes a path.
type objectKey struct {
	Family, Trip, Kind, MediaID, Ext string
}

func (k objectKey) valid() bool {
	return isUUID(k.Trip) && isUUID(k.MediaID) && extPattern.MatchString(k.Ext) &&
		(k.Kind == kindOriginal || (k.Kind == kindMedia && k.Ext == "jpg"))
}

type object struct {
	Size   int64
	SHA256 string
}

type uploadState struct {
	UploadID string `json:"uploadId,omitempty"`
	Offset   int64  `json:"offset"`
	Size     int64  `json:"size"`
	Complete bool   `json:"complete"`
}

// blobPath is made only of a validated family UUID and a digest the server computed.
func (s *Store) blobPath(family, digest string) string {
	return filepath.Join(s.dir, "blobs", family, digest[:2], digest)
}

func (s *Store) partPath(uploadID string) string {
	return filepath.Join(s.dir, "uploads", uploadID+".part")
}

// Object returns the stored size and digest of a file.
func (s *Store) Object(ctx context.Context, k objectKey) (object, error) {
	var o object
	err := s.db.QueryRowContext(ctx,
		"SELECT size, sha256 FROM objects WHERE family_id = ? AND trip_id = ? AND kind = ? AND media_id = ? AND ext = ?",
		k.Family, k.Trip, k.Kind, k.MediaID, k.Ext).Scan(&o.Size, &o.SHA256)
	if notFound(err) {
		err = errNotFound
	}
	return o, err
}

func partSize(path string) (int64, error) {
	info, err := os.Stat(path)
	if errors.Is(err, fs.ErrNotExist) {
		return 0, nil
	}
	if err != nil {
		return 0, err
	}
	return info.Size(), nil
}

// StartUpload creates or resumes an upload. Calling it again is how a phone
// finds out where to continue.
func (s *Store) StartUpload(ctx context.Context, k objectKey, size int64, digest string, cfg Config) (uploadState, error) {
	state := uploadState{Size: size}
	if !k.valid() || size < 1 || !hashPattern.MatchString(digest) {
		return state, errBadRequest
	}
	if size > cfg.MaxObjectBytes {
		return state, errTooLarge
	}
	if o, err := s.Object(ctx, k); err == nil {
		if o.SHA256 != digest || o.Size != size {
			return state, errConflict
		}
		return uploadState{Offset: size, Size: size, Complete: true}, nil
	} else if !errors.Is(err, errNotFound) {
		return state, err
	}

	var replaced string
	err := s.tx(ctx, func(tx *sql.Tx) error {
		var id, oldDigest string
		var oldSize int64
		err := tx.QueryRow(`SELECT id, size, sha256 FROM uploads
			WHERE family_id = ? AND trip_id = ? AND kind = ? AND media_id = ? AND ext = ?`,
			k.Family, k.Trip, k.Kind, k.MediaID, k.Ext).Scan(&id, &oldSize, &oldDigest)
		switch {
		case err == nil && oldSize == size && oldDigest == digest:
			state.UploadID = id
			_, err = tx.Exec("UPDATE uploads SET updated_at = ? WHERE id = ?", now(), id)
			return err
		case err == nil:
			replaced = id
			if _, err := tx.Exec("DELETE FROM uploads WHERE id = ?", id); err != nil {
				return err
			}
		case !notFound(err):
			return err
		}
		var used, reserved, pending int64
		if err := tx.QueryRow(`SELECT used_bytes, (SELECT coalesce(sum(size), 0) FROM uploads WHERE family_id = ?1),
			(SELECT count(*) FROM uploads WHERE family_id = ?1) FROM families WHERE id = ?1`, k.Family).
			Scan(&used, &reserved, &pending); err != nil {
			return err
		}
		if used+reserved+size > cfg.QuotaBytes {
			return errQuota
		}
		if pending >= maxPendingUploads {
			return errTooManyUploads
		}
		if free, ok := freeBytes(s.dir); ok && free-size < cfg.MinFreeBytes {
			return errNoSpace
		}
		state.UploadID = randomHex(16)
		_, err = tx.Exec("INSERT INTO uploads VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
			state.UploadID, k.Family, k.Trip, k.Kind, k.MediaID, k.Ext, size, digest, now())
		return err
	})
	if err != nil {
		return state, err
	}
	if replaced != "" {
		os.Remove(s.partPath(replaced))
	}
	state.Offset, err = partSize(s.partPath(state.UploadID))
	return state, err
}

func (s *Store) pendingUpload(ctx context.Context, family, id string) (k objectKey, size int64, digest string, err error) {
	k.Family = family
	err = s.db.QueryRowContext(ctx,
		"SELECT trip_id, kind, media_id, ext, size, sha256 FROM uploads WHERE id = ? AND family_id = ?", id, family).
		Scan(&k.Trip, &k.Kind, &k.MediaID, &k.Ext, &size, &digest)
	if notFound(err) {
		err = errNotFound
	}
	return
}

// uploadLocks stops two requests from appending to the same file at once.
type uploadLocks struct{ busy sync.Map }

func (l *uploadLocks) lock(id string) (release func(), ok bool) {
	if _, taken := l.busy.LoadOrStore(id, true); taken {
		return nil, false
	}
	return func() { l.busy.Delete(id) }, true
}

// Append adds a chunk at offset. Whatever arrives before a cut is kept, and
// the file only becomes visible once its size and SHA-256 match.
func (s *Store) Append(ctx context.Context, family, id string, offset int64, body io.Reader) (uploadState, error) {
	var state uploadState
	k, size, digest, err := s.pendingUpload(ctx, family, id)
	if err != nil {
		return state, err
	}
	path := s.partPath(id)
	current, err := partSize(path)
	if err != nil {
		return state, err
	}
	state = uploadState{UploadID: id, Offset: current, Size: size}
	if offset != current {
		return state, errOffset
	}
	f, err := os.OpenFile(path, os.O_WRONLY|os.O_APPEND|os.O_CREATE, 0o600)
	if err != nil {
		return state, diskError(err)
	}
	defer f.Close()

	n, copyErr := io.Copy(f, io.LimitReader(body, size-current+1))
	state.Offset += n
	if state.Offset > size {
		if err := f.Truncate(current); err != nil {
			return state, err
		}
		state.Offset = current
		return state, errTooLarge
	}
	if err := f.Sync(); err != nil {
		return state, diskError(err)
	}
	if copyErr != nil {
		return state, diskError(copyErr)
	}
	if state.Offset < size {
		return state, nil
	}
	if err := s.commit(ctx, k, id, size, digest); err != nil {
		return state, err
	}
	state.Complete = true
	return state, nil
}

func fileDigest(path string) (string, int64, error) {
	f, err := os.Open(path)
	if err != nil {
		return "", 0, err
	}
	defer f.Close()
	h := sha256.New()
	n, err := io.Copy(h, f)
	return hex.EncodeToString(h.Sum(nil)), n, err
}

func syncDir(path string) error {
	d, err := os.Open(path)
	if err != nil {
		return err
	}
	defer d.Close()
	return d.Sync()
}

// makeDurableDir creates a directory under root and flushes the new entries.
func makeDurableDir(root, dir string) error {
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return err
	}
	for d := filepath.Dir(dir); ; d = filepath.Dir(d) {
		if err := syncDir(d); err != nil {
			return err
		}
		if d == filepath.Clean(root) || d == filepath.Dir(d) {
			return nil
		}
	}
}

func (s *Store) commit(ctx context.Context, k objectKey, id string, size int64, digest string) error {
	part := s.partPath(id)
	got, n, err := fileDigest(part)
	if err != nil {
		return err
	}
	if got != digest || n != size {
		// Corrupt: throw it away so the phone starts again.
		os.Remove(part)
		return errChecksum
	}
	final := s.blobPath(k.Family, digest)
	if err := makeDurableDir(s.dir, filepath.Dir(final)); err != nil {
		return diskError(err)
	}
	if err := os.Rename(part, final); err != nil {
		return diskError(err)
	}
	if err := syncDir(filepath.Dir(final)); err != nil {
		return diskError(err)
	}
	return s.tx(ctx, func(tx *sql.Tx) error {
		var same int
		if err := tx.QueryRow("SELECT count(*) FROM objects WHERE family_id = ? AND sha256 = ?", k.Family, digest).Scan(&same); err != nil {
			return err
		}
		res, err := tx.Exec("INSERT INTO objects VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING",
			k.Family, k.Trip, k.Kind, k.MediaID, k.Ext, size, digest)
		if err != nil {
			return err
		}
		if added, _ := res.RowsAffected(); added > 0 && same == 0 {
			if _, err := tx.Exec("UPDATE families SET used_bytes = used_bytes + ? WHERE id = ?", size, k.Family); err != nil {
				return err
			}
		}
		_, err = tx.Exec("DELETE FROM uploads WHERE id = ?", id)
		return err
	})
}

// CleanUploads drops uploads nobody has touched for a week.
func (s *Store) CleanUploads(ctx context.Context) error {
	rows, err := s.db.QueryContext(ctx, "DELETE FROM uploads WHERE updated_at < ? RETURNING id",
		time.Now().Add(-staleUpload).UnixMilli())
	if err != nil {
		return err
	}
	defer rows.Close()
	for rows.Next() {
		var id string
		if err := rows.Scan(&id); err != nil {
			return err
		}
		os.Remove(s.partPath(id))
	}
	return rows.Err()
}

func diskError(err error) error {
	if errors.Is(err, syscall.ENOSPC) || errors.Is(err, syscall.EDQUOT) {
		return errNoSpace
	}
	return err
}

func freeBytes(dir string) (int64, bool) {
	var st syscall.Statfs_t
	if err := syscall.Statfs(dir, &st); err != nil {
		return 0, false
	}
	return int64(st.Bavail) * int64(st.Bsize), true
}
