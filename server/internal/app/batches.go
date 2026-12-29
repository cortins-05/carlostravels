package app

import (
	"bytes"
	"context"
	"crypto/sha256"
	"database/sql"
	"encoding/hex"
	"encoding/json"
	"strconv"
	"strings"
	"unicode/utf8"
)

const (
	maxSeq         = 99_999_999
	maxChangePage  = 200
	maxChangeBytes = 8 << 20
)

// BatchInfo describes one stored batch. Content is the exact uploaded text.
type BatchInfo struct {
	TripID   string `json:"tripId"`
	DeviceID string `json:"deviceId"`
	Seq      int64  `json:"seq"`
	Size     int64  `json:"size"`
	SHA256   string `json:"sha256"`
	Content  string `json:"content,omitempty"`
}

// checkBatch reads only the envelope. Events are never interpreted, and a
// version this server does not know is kept as it is.
func checkBatch(content []byte, deviceID string, seq int64) error {
	trimmed := bytes.TrimLeft(content, " \t\r\n")
	if !utf8.Valid(content) || !json.Valid(content) || len(trimmed) == 0 || trimmed[0] != '{' {
		return errBadBatch
	}
	var fields map[string]json.RawMessage
	if err := json.Unmarshal(content, &fields); err != nil {
		return errBadBatch
	}
	v, err := strconv.ParseInt(string(fields["v"]), 10, 64)
	if err != nil || v < 1 {
		return errBadBatch
	}
	if v != 1 {
		return nil
	}
	var head struct {
		DeviceID string `json:"deviceId"`
		Seq      int64  `json:"seq"`
	}
	if err := json.Unmarshal(content, &head); err != nil || head.DeviceID != deviceID || head.Seq != seq {
		return errBadBatch
	}
	return nil
}

// PutBatch stores an immutable batch. created is false when it was already there.
func (s *Store) PutBatch(ctx context.Context, family, trip, device string, seq int64, content []byte, quota int64) (created bool, err error) {
	sum := sha256.Sum256(content)
	digest := hex.EncodeToString(sum[:])
	err = s.tx(ctx, func(tx *sql.Tx) error {
		var existing string
		err := tx.QueryRow("SELECT sha256 FROM batches WHERE family_id = ? AND trip_id = ? AND device_id = ? AND seq = ?",
			family, trip, device, seq).Scan(&existing)
		if err == nil {
			if existing != digest {
				return errConflict
			}
			return nil
		}
		if !notFound(err) {
			return err
		}
		var cursor int64
		err = tx.QueryRow(`UPDATE families SET last_cursor = last_cursor + 1, used_bytes = used_bytes + ?1
			WHERE id = ?2 AND used_bytes + ?1 + (SELECT coalesce(sum(size), 0) FROM uploads WHERE family_id = ?2) <= ?3
			RETURNING last_cursor`, len(content), family, quota).Scan(&cursor)
		if notFound(err) {
			return errQuota
		}
		if err != nil {
			return err
		}
		created = true
		_, err = tx.Exec("INSERT INTO batches VALUES (?, ?, ?, ?, ?, ?, ?)", family, cursor, trip, device, seq, digest, content)
		return err
	})
	return created && err == nil, err
}

// Batch returns the exact bytes of one batch.
func (s *Store) Batch(ctx context.Context, family, trip, device string, seq int64) (content []byte, digest string, err error) {
	err = s.db.QueryRowContext(ctx,
		"SELECT content, sha256 FROM batches WHERE family_id = ? AND trip_id = ? AND device_id = ? AND seq = ?",
		family, trip, device, seq).Scan(&content, &digest)
	if notFound(err) {
		err = errNotFound
	}
	return
}

// Trips lists every trip that has something in the mailbox.
func (s *Store) Trips(ctx context.Context, family string) ([]string, error) {
	rows, err := s.db.QueryContext(ctx, "SELECT DISTINCT trip_id FROM batches WHERE family_id = ? ORDER BY trip_id", family)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []string{}
	for rows.Next() {
		var id string
		if err := rows.Scan(&id); err != nil {
			return nil, err
		}
		out = append(out, id)
	}
	return out, rows.Err()
}

// TripBatches lists the batches of a trip without their content.
func (s *Store) TripBatches(ctx context.Context, family, trip string) ([]BatchInfo, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT trip_id, device_id, seq, length(content), sha256 FROM batches
		WHERE family_id = ? AND trip_id = ? ORDER BY device_id, seq`, family, trip)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []BatchInfo{}
	for rows.Next() {
		var b BatchInfo
		if err := rows.Scan(&b.TripID, &b.DeviceID, &b.Seq, &b.Size, &b.SHA256); err != nil {
			return nil, err
		}
		out = append(out, b)
	}
	return out, rows.Err()
}

type changePage struct {
	Batches []BatchInfo `json:"batches"`
	Cursor  string      `json:"cursor"`
	More    bool        `json:"more"`
}

// Changes returns what arrived after a cursor, in arrival order.
func (s *Store) Changes(ctx context.Context, family, after string, limit int) (changePage, error) {
	page := changePage{Batches: []BatchInfo{}}
	epoch, err := s.Epoch(ctx)
	if err != nil {
		return page, err
	}
	var from, last int64
	if err := s.db.QueryRowContext(ctx, "SELECT last_cursor FROM families WHERE id = ?", family).Scan(&last); err != nil {
		return page, err
	}
	if after != "" {
		e, n, ok := strings.Cut(after, ".")
		from, err = strconv.ParseInt(n, 10, 64)
		if !ok || err != nil || from < 0 {
			return page, errBadRequest
		}
		if e != epoch || from > last {
			return page, errCursorReset
		}
	}
	rows, err := s.db.QueryContext(ctx, `SELECT cursor, trip_id, device_id, seq, sha256, content FROM batches
		WHERE family_id = ? AND cursor > ? ORDER BY cursor LIMIT ?`, family, from, limit+1)
	if err != nil {
		return page, err
	}
	defer rows.Close()
	var total int
	for rows.Next() {
		var b BatchInfo
		var cursor int64
		var content []byte
		if err := rows.Scan(&cursor, &b.TripID, &b.DeviceID, &b.Seq, &b.SHA256, &content); err != nil {
			return page, err
		}
		if len(page.Batches) == limit || (len(page.Batches) > 0 && total+len(content) > maxChangeBytes) {
			page.More = true
			break
		}
		total += len(content)
		b.Size, b.Content, from = int64(len(content)), string(content), cursor
		page.Batches = append(page.Batches, b)
	}
	page.Cursor = epoch + "." + strconv.FormatInt(from, 10)
	return page, rows.Err()
}
