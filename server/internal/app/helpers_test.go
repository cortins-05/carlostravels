package app

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strconv"
	"sync"
	"testing"
	"time"
)

type syncBuffer struct {
	mu sync.Mutex
	b  bytes.Buffer
}

func (s *syncBuffer) Write(p []byte) (int, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.b.Write(p)
}

func (s *syncBuffer) String() string {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.b.String()
}

type env struct {
	t     *testing.T
	store *Store
	cfg   Config
	srv   *Server
	http  *httptest.Server
	logs  *syncBuffer
}

func testConfig(t *testing.T) Config {
	c := DefaultConfig()
	c.DataDir = t.TempDir()
	c.MinFreeBytes = 0
	c.PairPerMinute = 1000
	c.PublicURL = "https://viajes.test:8443"
	return c
}

func newEnv(t *testing.T, change ...func(*Config)) *env {
	t.Helper()
	cfg := testConfig(t)
	for _, f := range change {
		f(&cfg)
	}
	return startEnv(t, cfg)
}

func startEnv(t *testing.T, cfg Config) *env {
	t.Helper()
	store, err := OpenStore(context.Background(), cfg.DataDir)
	if err != nil {
		t.Fatal(err)
	}
	logs := &syncBuffer{}
	srv := NewServer(store, cfg, slog.New(slog.NewTextHandler(logs, nil)))
	ts := httptest.NewServer(srv.Handler())
	t.Cleanup(func() { ts.Close(); store.Close() })
	return &env{t, store, cfg, srv, ts, logs}
}

func uuid() string {
	h := randomHex(16)
	return h[:8] + "-" + h[8:12] + "-" + h[12:16] + "-" + h[16:20] + "-" + h[20:]
}

type phone struct {
	e      *env
	id     string
	family string
	token  string
}

type reply struct {
	status int
	header http.Header
	body   []byte
}

func (r reply) code() string {
	var v struct {
		Error string `json:"error"`
	}
	json.Unmarshal(r.body, &v)
	return v.Error
}

func (r reply) into(t *testing.T, v any) {
	t.Helper()
	if err := json.Unmarshal(r.body, v); err != nil {
		t.Fatalf("bad json %q: %v", r.body, err)
	}
}

func (r reply) want(t *testing.T, status int, code string) reply {
	t.Helper()
	if r.status != status || (code != "" && r.code() != code) {
		t.Fatalf("got %d %s, want %d %s", r.status, r.body, status, code)
	}
	return r
}

// request is safe to call from any goroutine.
func (e *env) request(token, method, path string, body []byte, headers map[string]string) (reply, error) {
	req, err := http.NewRequest(method, e.http.URL+path, bytes.NewReader(body))
	if err != nil {
		return reply{}, err
	}
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
	}
	for k, v := range headers {
		req.Header.Set(k, v)
	}
	res, err := e.http.Client().Do(req)
	if err != nil {
		return reply{}, err
	}
	defer res.Body.Close()
	data, err := io.ReadAll(res.Body)
	return reply{res.StatusCode, res.Header, data}, err
}

func (e *env) do(token, method, path string, body []byte, headers ...map[string]string) reply {
	e.t.Helper()
	var h map[string]string
	if len(headers) > 0 {
		h = headers[0]
	}
	r, err := e.request(token, method, path, body, h)
	if err != nil {
		e.t.Fatal(err)
	}
	return r
}

func (p *phone) do(method, path string, body []byte, headers ...map[string]string) reply {
	p.e.t.Helper()
	return p.e.do(p.token, method, path, body, headers...)
}

func jsonBytes(v any) []byte {
	b, err := json.Marshal(v)
	if err != nil {
		panic(err)
	}
	return b
}

func (e *env) pairWith(code, familyID, familyName string) (*phone, reply) {
	e.t.Helper()
	p := &phone{e: e, id: uuid()}
	r := e.do("", "POST", "/v1/pair", jsonBytes(pairRequest{Code: code, DeviceID: p.id, DeviceName: "Móvil", FamilyID: familyID, FamilyName: familyName}))
	if r.status == http.StatusCreated {
		var out pairResponse
		r.into(e.t, &out)
		p.token, p.family = out.Token, out.FamilyID
	}
	return p, r
}

// newFamily pairs the first phone of a family with a bootstrap code.
func (e *env) newFamily(name string) *phone {
	e.t.Helper()
	code, _, err := e.store.CreateInvite(context.Background(), "", "", time.Hour)
	if err != nil {
		e.t.Fatal(err)
	}
	p, r := e.pairWith(groupCode(code), uuid(), name)
	r.want(e.t, http.StatusCreated, "")
	return p
}

func (p *phone) inviteCode() string {
	p.e.t.Helper()
	var out struct{ Code string }
	p.do("POST", "/v1/invites", nil).want(p.e.t, http.StatusCreated, "").into(p.e.t, &out)
	return out.Code
}

// join adds another phone to the family of p.
func (p *phone) join() *phone {
	p.e.t.Helper()
	q, r := p.e.pairWith(p.inviteCode(), "", "")
	r.want(p.e.t, http.StatusCreated, "")
	return q
}

func batchPathOf(trip, device string, seq int) string {
	return "/v1/trips/" + trip + "/batches/" + device + "/" + strconv.Itoa(seq)
}

func batchBody(device string, seq int, events string) []byte {
	return fmt.Appendf(nil, `{"v":1,"deviceId":%q,"seq":%d,"events":[%s]}`, device, seq, events)
}

func digestOf(b []byte) string {
	h := sha256.Sum256(b)
	return hex.EncodeToString(h[:])
}

func (p *phone) startUpload(trip, kind, mediaID, ext string, data []byte) reply {
	p.e.t.Helper()
	return p.do("POST", "/v1/uploads", jsonBytes(map[string]any{
		"tripId": trip, "kind": kind, "mediaId": mediaID, "ext": ext, "size": len(data), "sha256": digestOf(data)}))
}

func (p *phone) patch(uploadID string, offset int, chunk []byte) reply {
	p.e.t.Helper()
	return p.do("PATCH", "/v1/uploads/"+uploadID, chunk, map[string]string{"Upload-Offset": strconv.Itoa(offset)})
}

// upload sends a whole file in chunks.
func (p *phone) upload(trip, kind, mediaID, ext string, data []byte, chunk int) {
	p.e.t.Helper()
	var state uploadState
	p.startUpload(trip, kind, mediaID, ext, data).want(p.e.t, http.StatusOK, "").into(p.e.t, &state)
	for !state.Complete {
		end := min(int(state.Offset)+chunk, len(data))
		id := state.UploadID
		p.patch(id, int(state.Offset), data[state.Offset:end]).want(p.e.t, http.StatusOK, "").into(p.e.t, &state)
		state.UploadID = id
	}
}
