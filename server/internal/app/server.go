package app

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"io/fs"
	"log/slog"
	"net"
	"net/http"
	"os"
	"strconv"
	"strings"
	"time"
)

// APIVersion is the newest API the server speaks and MinAPIVersion the oldest.
const (
	APIVersion    = 1
	MinAPIVersion = 1
)

// Server is the HTTP API over a Store.
type Server struct {
	store   *Store
	cfg     Config
	log     *slog.Logger
	pairing *limiter
	// pairingAll caps guessing even when the caller changes address.
	pairingAll *limiter
	locks      uploadLocks
}

// NewServer builds the API.
func NewServer(store *Store, cfg Config, log *slog.Logger) *Server {
	return &Server{store: store, cfg: cfg, log: log,
		pairing: newLimiter(cfg.PairPerMinute), pairingAll: newLimiter(cfg.PairPerMinute * 6)}
}

type handler func(w http.ResponseWriter, r *http.Request, who identity) error

// Handler returns the routes, with logging that never includes tokens, names,
// identifiers or contents.
func (s *Server) Handler() http.Handler {
	mux := http.NewServeMux()
	public := func(pattern string, h handler) {
		mux.HandleFunc(pattern, func(w http.ResponseWriter, r *http.Request) {
			if err := h(w, r, identity{}); err != nil {
				s.fail(w, r, err)
			}
		})
	}
	private := func(pattern string, h handler) {
		mux.HandleFunc(pattern, func(w http.ResponseWriter, r *http.Request) {
			token, ok := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer ")
			if !ok {
				s.fail(w, r, errUnauthorized)
				return
			}
			who, err := s.store.authenticate(r.Context(), token)
			if err == nil {
				err = h(w, r, who)
			}
			if err != nil {
				s.fail(w, r, err)
			}
		})
	}

	public("GET /healthz", s.health)
	public("GET /v1/info", s.info)
	public("POST /v1/pair", s.pair)
	private("GET /v1/family", s.family)
	private("POST /v1/invites", s.invite)
	private("GET /v1/devices", s.devices)
	private("DELETE /v1/devices/{deviceId}", s.revoke)
	private("GET /v1/changes", s.changes)
	private("GET /v1/trips", s.trips)
	private("GET /v1/trips/{tripId}/batches", s.tripBatches)
	private("GET /v1/trips/{tripId}/batches/{deviceId}/{seq}", s.getBatch)
	private("PUT /v1/trips/{tripId}/batches/{deviceId}/{seq}", s.putBatch)
	// GET patterns also serve HEAD.
	private("GET /v1/trips/{tripId}/media/{mediaId}", s.download(kindMedia))
	private("GET /v1/trips/{tripId}/originals/{mediaId}/{ext}", s.download(kindOriginal))
	private("POST /v1/uploads", s.startUpload)
	private("PATCH /v1/uploads/{uploadId}", s.appendUpload)
	return s.logged(mux)
}

type recorder struct {
	http.ResponseWriter
	status int
}

func (r *recorder) WriteHeader(status int) {
	r.status = status
	r.ResponseWriter.WriteHeader(status)
}

// Unwrap lets http.ResponseController reach the connection.
func (r *recorder) Unwrap() http.ResponseWriter { return r.ResponseWriter }

func (s *Server) logged(next *http.ServeMux) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		start := time.Now()
		rec := &recorder{ResponseWriter: w, status: http.StatusOK}
		rec.Header().Set("X-Content-Type-Options", "nosniff")
		rec.Header().Set("Cache-Control", "no-store")
		// Short deadline by default; transfers push it forward while they move.
		rc := http.NewResponseController(w)
		// Only when there is a body: otherwise net/http is already watching the
		// connection and a read deadline would cancel a long download.
		if r.ContentLength != 0 {
			rc.SetReadDeadline(start.Add(s.cfg.IdleTimeout))
		}
		rc.SetWriteDeadline(start.Add(2 * s.cfg.IdleTimeout))
		next.ServeHTTP(rec, r)
		if r.URL.Path != "/healthz" {
			// r.Pattern is the route template, not the requested path.
			s.log.Info("request", "route", r.Pattern, "status", rec.status, "ms", time.Since(start).Milliseconds())
		}
	})
}

func (s *Server) fail(w http.ResponseWriter, r *http.Request, err error) {
	var e *apiError
	if !errors.As(err, &e) {
		var netErr net.Error
		if errors.As(err, &netErr) || errors.Is(err, io.ErrUnexpectedEOF) {
			e = &apiError{http.StatusBadRequest, "interrupted"}
		} else {
			e = &apiError{http.StatusInternalServerError, "internal"}
			s.log.Error("request failed", "route", r.Pattern, "error", loggable(err))
		}
	}
	if e.status == http.StatusUnauthorized {
		w.Header().Set("WWW-Authenticate", "Bearer")
	}
	writeJSON(w, e.status, map[string]string{"error": e.code})
}

// loggable drops file paths, which contain family and upload identifiers.
func loggable(err error) string {
	var path *fs.PathError
	if errors.As(err, &path) {
		return path.Op + ": " + path.Err.Error()
	}
	var link *os.LinkError
	if errors.As(err, &link) {
		return link.Op + ": " + link.Err.Error()
	}
	return err.Error()
}

func writeJSON(w http.ResponseWriter, status int, v any) error {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	enc := json.NewEncoder(w)
	enc.SetEscapeHTML(false)
	return enc.Encode(v)
}

func readJSON(w http.ResponseWriter, r *http.Request, v any) error {
	// Unknown fields are ignored, as in the rest of the project.
	dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, 4<<10))
	if err := dec.Decode(v); err != nil {
		return errBadRequest
	}
	return nil
}

func (s *Server) health(w http.ResponseWriter, r *http.Request, _ identity) error {
	if _, err := s.store.Epoch(r.Context()); err != nil {
		return writeJSON(w, http.StatusServiceUnavailable, map[string]string{"status": "error"})
	}
	return writeJSON(w, http.StatusOK, map[string]string{"status": "ok"})
}

// info backs the "Probar conexión" button: it says that this is the right kind
// of server and which API it speaks, and nothing about who uses it.
func (s *Server) info(w http.ResponseWriter, _ *http.Request, _ identity) error {
	return writeJSON(w, http.StatusOK, map[string]any{
		"service":       "carlostravels",
		"apiVersion":    APIVersion,
		"minApiVersion": MinAPIVersion,
		"maxBatchBytes": s.cfg.MaxBatchBytes,
		"maxChunkBytes": s.cfg.MaxChunkBytes,
		"serverTime":    now(),
	})
}

func (s *Server) clientKey(r *http.Request) string {
	if s.cfg.TrustProxy {
		// The last entry is the one our own proxy added.
		values := r.Header.Values("X-Forwarded-For")
		if len(values) > 0 {
			parts := strings.Split(values[len(values)-1], ",")
			return strings.TrimSpace(parts[len(parts)-1])
		}
	}
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		return r.RemoteAddr
	}
	return host
}

func (s *Server) pair(w http.ResponseWriter, r *http.Request, _ identity) error {
	if !s.pairing.allow(s.clientKey(r)) || !s.pairingAll.allow("") {
		w.Header().Set("Retry-After", "60")
		return errRateLimited
	}
	var req pairRequest
	if err := readJSON(w, r, &req); err != nil {
		return err
	}
	out, err := s.store.Pair(r.Context(), req)
	if err != nil {
		return diskError(err)
	}
	return writeJSON(w, http.StatusCreated, out)
}

func (s *Server) family(w http.ResponseWriter, r *http.Request, who identity) error {
	out := struct {
		FamilyID   string `json:"familyId"`
		Name       string `json:"name"`
		DeviceID   string `json:"deviceId"`
		Devices    int    `json:"activeDevices"`
		UsedBytes  int64  `json:"usedBytes"`
		QuotaBytes int64  `json:"quotaBytes"`
		// HistoryID changes when the server goes back in time (restore).
		HistoryID string `json:"historyId"`
	}{FamilyID: who.FamilyID, DeviceID: who.DeviceID, QuotaBytes: s.cfg.QuotaBytes}
	err := s.store.db.QueryRowContext(r.Context(), `SELECT name, used_bytes,
		(SELECT count(*) FROM devices WHERE family_id = ?1 AND revoked_at IS NULL) FROM families WHERE id = ?1`, who.FamilyID).
		Scan(&out.Name, &out.UsedBytes, &out.Devices)
	if err != nil {
		return err
	}
	if out.HistoryID, err = s.store.Epoch(r.Context()); err != nil {
		return err
	}
	return writeJSON(w, http.StatusOK, out)
}

func (s *Server) invite(w http.ResponseWriter, r *http.Request, who identity) error {
	code, expires, err := s.store.CreateInvite(r.Context(), who.FamilyID, who.DeviceID, s.cfg.InviteTTL)
	if err != nil {
		return diskError(err)
	}
	out := map[string]any{"code": code, "expiresAt": expires}
	if s.cfg.PublicURL != "" {
		var name string
		if err := s.store.db.QueryRowContext(r.Context(), "SELECT name FROM families WHERE id = ?", who.FamilyID).Scan(&name); err != nil {
			return err
		}
		out["serverUrl"] = s.cfg.PublicURL
		out["link"], _ = inviteLinks(who.FamilyID, name, s.cfg.PublicURL, code)
	}
	return writeJSON(w, http.StatusCreated, out)
}

func (s *Server) devices(w http.ResponseWriter, r *http.Request, who identity) error {
	list, err := s.store.Devices(r.Context(), who.FamilyID)
	if err != nil {
		return err
	}
	for i := range list {
		list[i].Current = list[i].ID == who.DeviceID
	}
	return writeJSON(w, http.StatusOK, map[string]any{"devices": list})
}

func (s *Server) revoke(w http.ResponseWriter, r *http.Request, who identity) error {
	id := r.PathValue("deviceId")
	if !isUUID(id) {
		return errBadRequest
	}
	if err := s.store.Revoke(r.Context(), who.FamilyID, id); err != nil {
		return diskError(err)
	}
	w.WriteHeader(http.StatusNoContent)
	return nil
}

func (s *Server) changes(w http.ResponseWriter, r *http.Request, who identity) error {
	limit := maxChangePage
	if v := r.URL.Query().Get("limit"); v != "" {
		n, err := strconv.Atoi(v)
		if err != nil || n < 1 {
			return errBadRequest
		}
		limit = min(n, maxChangePage)
	}
	page, err := s.store.Changes(r.Context(), who.FamilyID, r.URL.Query().Get("after"), limit)
	if err != nil {
		return err
	}
	s.extendWrite(w)
	return writeJSON(w, http.StatusOK, page)
}

func (s *Server) trips(w http.ResponseWriter, r *http.Request, who identity) error {
	list, err := s.store.Trips(r.Context(), who.FamilyID)
	if err != nil {
		return err
	}
	return writeJSON(w, http.StatusOK, map[string]any{"trips": list})
}

func (s *Server) tripBatches(w http.ResponseWriter, r *http.Request, who identity) error {
	trip := r.PathValue("tripId")
	if !isUUID(trip) {
		return errBadRequest
	}
	list, err := s.store.TripBatches(r.Context(), who.FamilyID, trip)
	if err != nil {
		return err
	}
	s.extendWrite(w)
	return writeJSON(w, http.StatusOK, map[string]any{"batches": list})
}

func batchPath(r *http.Request) (trip, device string, seq int64, err error) {
	trip, device = r.PathValue("tripId"), r.PathValue("deviceId")
	seq, convErr := strconv.ParseInt(r.PathValue("seq"), 10, 64)
	if !isUUID(trip) || !isUUID(device) || convErr != nil || seq < 1 || seq > maxSeq {
		err = errBadRequest
	}
	return
}

func (s *Server) getBatch(w http.ResponseWriter, r *http.Request, who identity) error {
	trip, device, seq, err := batchPath(r)
	if err != nil {
		return err
	}
	content, digest, err := s.store.Batch(r.Context(), who.FamilyID, trip, device, seq)
	if err != nil {
		return err
	}
	s.extendWrite(w)
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Content-Length", strconv.Itoa(len(content)))
	w.Header().Set("ETag", `"`+digest+`"`)
	_, err = w.Write(content)
	return err
}

func (s *Server) putBatch(w http.ResponseWriter, r *http.Request, who identity) error {
	trip, device, seq, err := batchPath(r)
	if err != nil {
		return err
	}
	// A phone only writes its own batches.
	if device != who.DeviceID {
		return errForbidden
	}
	content, err := io.ReadAll(http.MaxBytesReader(w, s.moving(w, r.Body), s.cfg.MaxBatchBytes))
	var tooBig *http.MaxBytesError
	if errors.As(err, &tooBig) {
		return errTooLarge
	}
	if err != nil {
		return err
	}
	if err := checkBatch(content, device, seq); err != nil {
		return err
	}
	if free, ok := freeBytes(s.store.dir); ok && free-int64(len(content)) < s.cfg.MinFreeBytes {
		// A batch already stored is still acknowledged.
		if _, _, err := s.store.Batch(r.Context(), who.FamilyID, trip, device, seq); err != nil {
			return errNoSpace
		}
	}
	created, err := s.store.PutBatch(r.Context(), who.FamilyID, trip, device, seq, content, s.cfg.QuotaBytes)
	if err != nil {
		return diskError(err)
	}
	status := http.StatusOK
	if created {
		status = http.StatusCreated
	}
	return writeJSON(w, status, map[string]bool{"created": created})
}

// movingReader renews the deadlines on every chunk, so that slow but alive
// transfers finish and stalled ones are cut.
type movingReader struct {
	io.ReadCloser
	rc   *http.ResponseController
	idle time.Duration
}

func (m movingReader) Read(p []byte) (int, error) {
	m.rc.SetReadDeadline(time.Now().Add(m.idle))
	m.rc.SetWriteDeadline(time.Now().Add(2 * m.idle))
	return m.ReadCloser.Read(p)
}

func (s *Server) moving(w http.ResponseWriter, body io.ReadCloser) io.ReadCloser {
	return movingReader{body, http.NewResponseController(w), s.cfg.IdleTimeout}
}

type movingWriter struct {
	http.ResponseWriter
	rc   *http.ResponseController
	idle time.Duration
}

func (m movingWriter) Write(p []byte) (int, error) {
	m.rc.SetWriteDeadline(time.Now().Add(m.idle))
	return m.ResponseWriter.Write(p)
}

func (s *Server) extendWrite(w http.ResponseWriter) {
	// Room for a full page on a slow mobile connection.
	http.NewResponseController(w).SetWriteDeadline(time.Now().Add(5 * s.cfg.IdleTimeout))
}

func (s *Server) download(kind string) handler {
	return func(w http.ResponseWriter, r *http.Request, who identity) error {
		ext := r.PathValue("ext")
		if kind == kindMedia {
			ext = "jpg"
		}
		key := objectKey{who.FamilyID, r.PathValue("tripId"), kind, r.PathValue("mediaId"), ext}
		if !key.valid() {
			return errBadRequest
		}
		o, err := s.store.Object(r.Context(), key)
		if err != nil {
			return err
		}
		f, err := os.Open(s.store.blobPath(who.FamilyID, o.SHA256))
		if err != nil {
			return err
		}
		defer f.Close()
		w.Header().Set("Content-Type", "application/octet-stream")
		w.Header().Set("ETag", `"`+o.SHA256+`"`)
		w.Header().Set("X-Content-SHA256", o.SHA256)
		// ServeContent handles HEAD, Range and If-Range.
		http.ServeContent(movingWriter{w, http.NewResponseController(w), s.cfg.IdleTimeout}, r, "", time.Time{}, f)
		return nil
	}
}

func (s *Server) startUpload(w http.ResponseWriter, r *http.Request, who identity) error {
	var req struct {
		TripID  string `json:"tripId"`
		Kind    string `json:"kind"`
		MediaID string `json:"mediaId"`
		Ext     string `json:"ext"`
		Size    int64  `json:"size"`
		SHA256  string `json:"sha256"`
	}
	if err := readJSON(w, r, &req); err != nil {
		return err
	}
	if req.Kind == kindMedia && req.Ext == "" {
		req.Ext = "jpg"
	}
	state, err := s.store.StartUpload(r.Context(), objectKey{who.FamilyID, req.TripID, req.Kind, req.MediaID, req.Ext},
		req.Size, req.SHA256, s.cfg)
	if err != nil {
		return diskError(err)
	}
	return writeJSON(w, http.StatusOK, state)
}

func (s *Server) appendUpload(w http.ResponseWriter, r *http.Request, who identity) error {
	id := r.PathValue("uploadId")
	offset, err := strconv.ParseInt(r.Header.Get("Upload-Offset"), 10, 64)
	if err != nil || offset < 0 || len(id) != 32 {
		return errBadRequest
	}
	release, ok := s.locks.lock(id)
	if !ok {
		return errUploadBusy
	}
	defer release()
	body := http.MaxBytesReader(w, s.moving(w, r.Body), s.cfg.MaxChunkBytes)
	// Not the request context: bytes that arrived before a cut are still committed.
	state, err := s.store.Append(context.WithoutCancel(r.Context()), who.FamilyID, id, offset, body)
	var tooBig *http.MaxBytesError
	switch {
	case errors.Is(err, errOffset):
		return writeJSON(w, errOffset.status, map[string]any{"error": errOffset.code, "offset": state.Offset})
	case errors.As(err, &tooBig):
		return errTooLarge
	case err != nil:
		return diskError(err)
	}
	return writeJSON(w, http.StatusOK, state)
}
