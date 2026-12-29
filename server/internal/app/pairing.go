package app

import (
	"context"
	"database/sql"
	"time"
)

const (
	maxDevices        = 30
	maxPendingInvites = 10
	bootstrapTTL      = time.Hour
)

// Device is a paired phone. Its token is never stored.
type Device struct {
	ID         string `json:"deviceId"`
	Name       string `json:"name"`
	CreatedAt  int64  `json:"createdAt"`
	LastSeenAt int64  `json:"lastSeenAt"`
	RevokedAt  *int64 `json:"revokedAt,omitempty"`
	// Current marks the phone that is asking.
	Current bool `json:"current"`
}

type identity struct{ FamilyID, DeviceID string }

// CreateInvite returns a single use code. familyID "" creates a bootstrap code;
// createdBy "" means it was made from the command line.
func (s *Store) CreateInvite(ctx context.Context, familyID, createdBy string, ttl time.Duration) (code string, expires int64, err error) {
	code, id, hash := newCode()
	expires = time.Now().Add(ttl).UnixMilli()
	err = s.tx(ctx, func(tx *sql.Tx) error {
		if _, err := tx.Exec("DELETE FROM invites WHERE used_at IS NOT NULL OR expires_at < ?", now()); err != nil {
			return err
		}
		if familyID != "" {
			var exists, pending int
			if err := tx.QueryRow("SELECT count(*) FROM families WHERE id = ?", familyID).Scan(&exists); err != nil {
				return err
			}
			if exists == 0 {
				return errNotFound
			}
			if createdBy != "" {
				if err := tx.QueryRow("SELECT count(*) FROM invites WHERE family_id = ?", familyID).Scan(&pending); err != nil {
					return err
				}
				if pending >= maxPendingInvites {
					return errTooManyInvites
				}
			}
		}
		_, err := tx.Exec("INSERT INTO invites (id, secret_hash, family_id, created_by, expires_at) VALUES (?, ?, NULLIF(?, ''), NULLIF(?, ''), ?)",
			id, hash, familyID, createdBy, expires)
		return err
	})
	return code, expires, err
}

type pairRequest struct {
	Code       string `json:"code"`
	DeviceID   string `json:"deviceId"`
	DeviceName string `json:"deviceName"`
	FamilyID   string `json:"familyId"`
	FamilyName string `json:"familyName"`
}

type pairResponse struct {
	Token      string `json:"token"`
	FamilyID   string `json:"familyId"`
	FamilyName string `json:"familyName"`
}

// Pair exchanges a code for a device token. Any failure leaves the code unused.
func (s *Store) Pair(ctx context.Context, req pairRequest) (pairResponse, error) {
	var out pairResponse
	if !isUUID(req.DeviceID) || !validName(req.DeviceName) {
		return out, errBadRequest
	}
	inviteID, secret, ok := splitCode(req.Code)
	if !ok {
		return out, errInvite
	}
	err := s.tx(ctx, func(tx *sql.Tx) error {
		var hash []byte
		var family sql.NullString
		var expires int64
		var used sql.NullInt64
		err := tx.QueryRow("SELECT secret_hash, family_id, expires_at, used_at FROM invites WHERE id = ?", inviteID).
			Scan(&hash, &family, &expires, &used)
		if notFound(err) {
			return errInvite
		}
		if err != nil {
			return err
		}
		// One answer for wrong, used and expired codes.
		if !secretMatches(hash, secret) || used.Valid || expires < now() {
			return errInvite
		}

		out.FamilyID = family.String
		if family.Valid {
			if req.FamilyID != "" && req.FamilyID != family.String {
				return errInvite
			}
			if err := tx.QueryRow("SELECT name FROM families WHERE id = ?", family.String).Scan(&out.FamilyName); err != nil {
				return err
			}
		} else {
			// Bootstrap: the phone brings its family, which must be new here.
			if !isUUID(req.FamilyID) || !validName(req.FamilyName) {
				return errBadRequest
			}
			res, err := tx.Exec("INSERT INTO families (id, name, created_at) VALUES (?, ?, ?) ON CONFLICT DO NOTHING",
				req.FamilyID, req.FamilyName, now())
			if err != nil {
				return err
			}
			if n, _ := res.RowsAffected(); n == 0 {
				return errFamilyExists
			}
			out.FamilyID, out.FamilyName = req.FamilyID, req.FamilyName
		}

		var active, total int
		if err := tx.QueryRow("SELECT count(*) FROM devices WHERE family_id = ? AND device_id = ? AND revoked_at IS NULL",
			out.FamilyID, req.DeviceID).Scan(&active); err != nil {
			return err
		}
		if active > 0 {
			return errDeviceExists
		}
		if err := tx.QueryRow("SELECT count(*) FROM devices WHERE family_id = ? AND revoked_at IS NULL",
			out.FamilyID).Scan(&total); err != nil {
			return err
		}
		if total >= maxDevices {
			return errTooManyDevices
		}

		token, tokenID, tokenHash := newToken()
		out.Token = token
		if _, err := tx.Exec(`INSERT INTO devices (family_id, device_id, name, token_id, token_hash, created_at, last_seen_at)
			VALUES (?, ?, ?, ?, ?, ?, ?)
			ON CONFLICT (family_id, device_id) DO UPDATE SET name = excluded.name, token_id = excluded.token_id,
			token_hash = excluded.token_hash, created_at = excluded.created_at, last_seen_at = excluded.last_seen_at, revoked_at = NULL`,
			out.FamilyID, req.DeviceID, req.DeviceName, tokenID, tokenHash, now(), now()); err != nil {
			return err
		}
		_, err = tx.Exec("UPDATE invites SET used_at = ? WHERE id = ?", now(), inviteID)
		return err
	})
	if err != nil {
		return pairResponse{}, err
	}
	return out, nil
}

// authenticate resolves a bearer token to its family and device.
func (s *Store) authenticate(ctx context.Context, token string) (identity, error) {
	var who identity
	tokenID, secret, ok := splitToken(token)
	if !ok {
		return who, errUnauthorized
	}
	var hash []byte
	var seen int64
	err := s.db.QueryRowContext(ctx,
		"SELECT family_id, device_id, token_hash, last_seen_at FROM devices WHERE token_id = ? AND revoked_at IS NULL", tokenID).
		Scan(&who.FamilyID, &who.DeviceID, &hash, &seen)
	if notFound(err) {
		return who, errUnauthorized
	}
	if err != nil {
		return who, err
	}
	if !secretMatches(hash, secret) {
		return identity{}, errUnauthorized
	}
	if now()-seen > time.Hour.Milliseconds() {
		// Best effort: a full disk must not lock phones out of downloading.
		s.db.ExecContext(ctx, "UPDATE devices SET last_seen_at = ? WHERE token_id = ?", now(), tokenID)
	}
	return who, nil
}

// Devices lists the phones of a family, revoked ones included.
func (s *Store) Devices(ctx context.Context, familyID string) ([]Device, error) {
	rows, err := s.db.QueryContext(ctx,
		"SELECT device_id, name, created_at, last_seen_at, revoked_at FROM devices WHERE family_id = ? ORDER BY created_at, device_id", familyID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []Device{}
	for rows.Next() {
		var d Device
		if err := rows.Scan(&d.ID, &d.Name, &d.CreatedAt, &d.LastSeenAt, &d.RevokedAt); err != nil {
			return nil, err
		}
		out = append(out, d)
	}
	return out, rows.Err()
}

// Revoke cuts a device off and cancels the invitations it had pending.
func (s *Store) Revoke(ctx context.Context, familyID, deviceID string) error {
	return s.tx(ctx, func(tx *sql.Tx) error {
		res, err := tx.Exec("UPDATE devices SET revoked_at = coalesce(revoked_at, ?) WHERE family_id = ? AND device_id = ?",
			now(), familyID, deviceID)
		if err != nil {
			return err
		}
		if n, _ := res.RowsAffected(); n == 0 {
			return errNotFound
		}
		_, err = tx.Exec("DELETE FROM invites WHERE family_id = ? AND created_by = ?", familyID, deviceID)
		return err
	})
}
