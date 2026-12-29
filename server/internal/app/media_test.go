package app

import (
	"bytes"
	"context"
	"crypto/rand"
	"fmt"
	"io"
	"io/fs"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"testing/iotest"
	"time"
)

func photo(n int) []byte {
	b := make([]byte, n)
	rand.Read(b)
	return b
}

func TestUploadDownloadAndRange(t *testing.T) {
	e := newEnv(t)
	a := e.newFamily("Casa")
	b := a.join()
	trip, media, data := uuid(), uuid(), photo(100_000)
	path := "/v1/trips/" + trip + "/originals/" + media + "/heic"
	a.do("HEAD", path, nil).want(t, http.StatusNotFound, "")
	a.upload(trip, kindOriginal, media, "heic", data, 30_000)

	got := b.do("GET", path, nil).want(t, 200, "")
	if !bytes.Equal(got.body, data) || got.header.Get("X-Content-SHA256") != digestOf(data) {
		t.Fatal("download differs")
	}
	head := b.do("HEAD", path, nil).want(t, 200, "")
	if head.header.Get("Content-Length") != "100000" || len(head.body) != 0 {
		t.Fatal(head.header)
	}
	part := b.do("GET", path, nil, map[string]string{"Range": "bytes=99000-"}).want(t, http.StatusPartialContent, "")
	if !bytes.Equal(part.body, data[99000:]) {
		t.Fatal("range")
	}
	b.do("GET", path, nil, map[string]string{"Range": "bytes=200000-"}).want(t, http.StatusRequestedRangeNotSatisfiable, "")

	// Same content again is done at once, different content is refused.
	var state uploadState
	b.startUpload(trip, kindOriginal, media, "heic", data).want(t, 200, "").into(t, &state)
	if !state.Complete {
		t.Fatal(state)
	}
	b.startUpload(trip, kindOriginal, media, "heic", photo(10)).want(t, http.StatusConflict, "conflict")

	// The reduced version is a separate object, and identical bytes count once.
	a.upload(trip, kindMedia, media, "", data, 1<<20)
	got = b.do("GET", "/v1/trips/"+trip+"/media/"+media, nil).want(t, 200, "")
	if !bytes.Equal(got.body, data) {
		t.Fatal("media")
	}
	var usage struct{ UsedBytes, QuotaBytes int64 }
	b.do("GET", "/v1/family", nil).want(t, 200, "").into(t, &usage)
	if usage.UsedBytes != 100_000 || usage.QuotaBytes != e.cfg.QuotaBytes {
		t.Fatal(usage)
	}
}

func TestInterruptedUploadResumes(t *testing.T) {
	e := newEnv(t)
	a := e.newFamily("Casa")
	trip, media, data := uuid(), uuid(), photo(300_000)
	var state uploadState
	a.startUpload(trip, kindOriginal, media, "jpg", data).want(t, 200, "").into(t, &state)

	// Announce everything, send a third and drop the connection.
	conn, err := net.Dial("tcp", strings.TrimPrefix(e.http.URL, "http://"))
	if err != nil {
		t.Fatal(err)
	}
	fmt.Fprintf(conn, "PATCH /v1/uploads/%s HTTP/1.1\r\nHost: x\r\nAuthorization: Bearer %s\r\nUpload-Offset: 0\r\nContent-Length: %d\r\n\r\n",
		state.UploadID, a.token, len(data))
	conn.Write(data[:100_000])
	part := e.store.partPath(state.UploadID)
	for i := 0; ; i++ {
		if n, _ := partSize(part); n == 100_000 {
			break
		}
		if i > 500 {
			t.Fatal("bytes never arrived")
		}
		time.Sleep(10 * time.Millisecond)
	}
	conn.Close()
	a.do("HEAD", "/v1/trips/"+trip+"/originals/"+media+"/jpg", nil).want(t, http.StatusNotFound, "")

	var resumed uploadState
	for i := 0; ; i++ {
		a.startUpload(trip, kindOriginal, media, "jpg", data).want(t, 200, "").into(t, &resumed)
		r := a.patch(resumed.UploadID, 0, nil)
		if r.code() != "upload_busy" {
			r.want(t, http.StatusConflict, "wrong_offset")
			break
		}
		if i > 500 {
			t.Fatal("upload stayed locked")
		}
		time.Sleep(10 * time.Millisecond)
	}
	if resumed.UploadID != state.UploadID || resumed.Offset != 100_000 {
		t.Fatal(resumed)
	}
	a.patch(state.UploadID, 100_000, data[100_000:]).want(t, 200, "")
	got := a.do("GET", "/v1/trips/"+trip+"/originals/"+media+"/jpg", nil).want(t, 200, "")
	if !bytes.Equal(got.body, data) {
		t.Fatal("differs")
	}
}

func TestStalledUploadIsCut(t *testing.T) {
	e := newEnv(t, func(c *Config) { c.IdleTimeout = 300 * time.Millisecond })
	a := e.newFamily("Casa")
	var state uploadState
	a.startUpload(uuid(), kindMedia, uuid(), "jpg", photo(1000)).want(t, 200, "").into(t, &state)
	conn, err := net.Dial("tcp", strings.TrimPrefix(e.http.URL, "http://"))
	if err != nil {
		t.Fatal(err)
	}
	defer conn.Close()
	fmt.Fprintf(conn, "PATCH /v1/uploads/%s HTTP/1.1\r\nHost: x\r\nAuthorization: Bearer %s\r\nUpload-Offset: 0\r\nContent-Length: 1000\r\n\r\nabc",
		state.UploadID, a.token)
	conn.SetReadDeadline(time.Now().Add(5 * time.Second))
	start := time.Now()
	if _, err := io.ReadAll(conn); err != nil {
		t.Fatal("the server did not close a stalled upload:", err)
	}
	if time.Since(start) > 3*time.Second {
		t.Fatal("too slow")
	}
}

func TestCorruptAndOversizedUploads(t *testing.T) {
	e := newEnv(t, func(c *Config) { c.MaxObjectBytes = 10_000; c.MaxChunkBytes = 4000 })
	a := e.newFamily("Casa")
	trip, media, data := uuid(), uuid(), photo(3000)
	var state uploadState
	a.startUpload(trip, kindMedia, media, "jpg", data).want(t, 200, "").into(t, &state)
	bad := bytes.Clone(data)
	bad[0] ^= 1
	a.patch(state.UploadID, 0, bad).want(t, http.StatusUnprocessableEntity, "checksum_mismatch")
	a.do("GET", "/v1/trips/"+trip+"/media/"+media, nil).want(t, http.StatusNotFound, "")
	// The damaged bytes are gone: it starts again from zero.
	a.startUpload(trip, kindMedia, media, "jpg", data).want(t, 200, "").into(t, &state)
	if state.Offset != 0 {
		t.Fatal(state)
	}
	a.patch(state.UploadID, 0, append(bytes.Clone(data), 'x')).want(t, http.StatusRequestEntityTooLarge, "too_large")
	a.patch(state.UploadID, 0, data).want(t, 200, "")

	a.startUpload(trip, kindMedia, uuid(), "jpg", photo(10_001)).want(t, http.StatusRequestEntityTooLarge, "too_large")
	a.startUpload(trip, kindMedia, uuid(), "jpg", photo(9000)).want(t, 200, "").into(t, &state)
	r := a.patch(state.UploadID, 0, photo(9000))
	r.want(t, http.StatusRequestEntityTooLarge, "too_large")
}

func TestQuota(t *testing.T) {
	e := newEnv(t, func(c *Config) { c.QuotaBytes = 5000 })
	a := e.newFamily("Casa")
	trip := uuid()
	var state uploadState
	a.startUpload(trip, kindMedia, uuid(), "jpg", photo(3000)).want(t, 200, "").into(t, &state)
	// Pending uploads reserve their space.
	a.startUpload(trip, kindMedia, uuid(), "jpg", photo(3000)).want(t, http.StatusInsufficientStorage, "quota_exceeded")
	a.do("PUT", batchPathOf(trip, a.id, 1), batchBody(a.id, 1, `"`+strings.Repeat("a", 3000)+`"`)).want(t, http.StatusInsufficientStorage, "quota_exceeded")
	a.do("PUT", batchPathOf(trip, a.id, 1), batchBody(a.id, 1, "")).want(t, http.StatusCreated, "")
	// Another family has its own quota.
	b := e.newFamily("Otra")
	b.startUpload(trip, kindMedia, uuid(), "jpg", photo(3000)).want(t, 200, "")
}

func TestLowDiskRefusesWritesButServesReads(t *testing.T) {
	cfg := testConfig(t)
	e := startEnv(t, cfg)
	a := e.newFamily("Casa")
	trip, media, data := uuid(), uuid(), photo(1000)
	a.upload(trip, kindMedia, media, "jpg", data, 1000)
	a.do("PUT", batchPathOf(trip, a.id, 1), batchBody(a.id, 1, "")).want(t, http.StatusCreated, "")
	e.srv.cfg.MinFreeBytes = 1 << 62
	a.startUpload(trip, kindMedia, uuid(), "jpg", data).want(t, http.StatusInsufficientStorage, "disk_full")
	a.do("PUT", batchPathOf(trip, a.id, 2), batchBody(a.id, 2, "")).want(t, http.StatusInsufficientStorage, "disk_full")
	a.do("PUT", batchPathOf(trip, a.id, 1), batchBody(a.id, 1, "")).want(t, http.StatusOK, "")
	a.do("GET", "/v1/trips/"+trip+"/media/"+media, nil).want(t, 200, "")
	a.do("GET", "/v1/changes", nil).want(t, 200, "")
}

func TestReadErrorDuringAppendKeepsReceivedBytes(t *testing.T) {
	e := newEnv(t)
	a := e.newFamily("Casa")
	data := photo(1000)
	var state uploadState
	a.startUpload(uuid(), kindMedia, uuid(), "jpg", data).want(t, 200, "").into(t, &state)
	body := io.MultiReader(bytes.NewReader(data[:400]), iotest.ErrReader(io.ErrUnexpectedEOF))
	got, err := e.store.Append(context.Background(), a.family, state.UploadID, 0, body)
	if err == nil || got.Offset != 400 || got.Complete {
		t.Fatal(got, err)
	}
}

func TestStaleUploadsAreCleaned(t *testing.T) {
	e := newEnv(t)
	a := e.newFamily("Casa")
	var state uploadState
	a.startUpload(uuid(), kindMedia, uuid(), "jpg", photo(100)).want(t, 200, "").into(t, &state)
	a.patch(state.UploadID, 0, photo(10)).want(t, 200, "")
	if _, err := e.store.db.Exec("UPDATE uploads SET updated_at = 0"); err != nil {
		t.Fatal(err)
	}
	if err := e.store.CleanUploads(context.Background()); err != nil {
		t.Fatal(err)
	}
	if _, err := os.Stat(e.store.partPath(state.UploadID)); !os.IsNotExist(err) {
		t.Fatal("part file left")
	}
	a.patch(state.UploadID, 10, photo(90)).want(t, http.StatusNotFound, "")
}

func TestFamiliesAreSeparated(t *testing.T) {
	e := newEnv(t)
	a, b := e.newFamily("A"), e.newFamily("B")
	trip, media, data := uuid(), uuid(), photo(500)
	a.upload(trip, kindMedia, media, "jpg", data, 500)
	a.upload(trip, kindOriginal, media, "jpg", data, 500)
	a.do("PUT", batchPathOf(trip, a.id, 1), batchBody(a.id, 1, "")).want(t, http.StatusCreated, "")
	var pending uploadState
	a.startUpload(trip, kindMedia, uuid(), "jpg", data).want(t, 200, "").into(t, &pending)

	b.do("GET", "/v1/trips/"+trip+"/media/"+media, nil).want(t, 404, "")
	b.do("GET", "/v1/trips/"+trip+"/originals/"+media+"/jpg", nil).want(t, 404, "")
	b.do("GET", batchPathOf(trip, a.id, 1), nil).want(t, 404, "")
	b.patch(pending.UploadID, 0, data).want(t, 404, "")
	if page := b.pull("", 10); len(page.Batches) != 0 {
		t.Fatal(page)
	}
	for _, path := range []string{"/v1/trips", "/v1/trips/" + trip + "/batches"} {
		if body := string(b.do("GET", path, nil).body); strings.Contains(body, trip) {
			t.Fatal(body)
		}
	}
	b.do("DELETE", "/v1/devices/"+a.id, nil).want(t, 404, "")
	a.do("GET", "/v1/family", nil).want(t, 200, "")
	var list struct{ Devices []Device }
	b.do("GET", "/v1/devices", nil).want(t, 200, "").into(t, &list)
	if len(list.Devices) != 1 || list.Devices[0].ID != b.id {
		t.Fatal(list)
	}
	// Same ids in the other family are a different object.
	other := photo(500)
	b.upload(trip, kindMedia, media, "jpg", other, 500)
	if !bytes.Equal(a.do("GET", "/v1/trips/"+trip+"/media/"+media, nil).body, data) {
		t.Fatal("overwritten by another family")
	}
}

func TestPathTraversal(t *testing.T) {
	e := newEnv(t)
	a := e.newFamily("Casa")
	root := filepath.Dir(e.cfg.DataDir)
	count := func() (n int) {
		filepath.WalkDir(root, func(_ string, _ fs.DirEntry, _ error) error { n++; return nil })
		return
	}
	before := count()
	trip, id := uuid(), uuid()
	for _, evil := range []string{"..", "%2e%2e", "..%2f..%2fetc", "%2fetc%2fpasswd", ".", "a.b", strings.ToUpper(uuid())} {
		for _, path := range []string{
			"/v1/trips/" + evil + "/media/" + id,
			"/v1/trips/" + trip + "/media/" + evil,
			"/v1/trips/" + trip + "/originals/" + id + "/" + evil,
		} {
			r := a.do("GET", path, nil)
			// "." and ".." are cleaned away by the router before matching.
			if r.status == 200 {
				t.Fatal(path, r.status)
			}
		}
	}
	data := []byte("x")
	for _, bad := range []struct{ trip, kind, media, ext string }{
		{"../..", "media", id, "jpg"}, {trip, "media", "../../x", "jpg"}, {trip, "originals", id, "../x"},
		{trip, "originals", id, "a/b"}, {trip, "..", id, "jpg"}, {trip, "media", id, "png"}, {trip, "originals", id, ""},
	} {
		a.startUpload(bad.trip, bad.kind, bad.media, bad.ext, data).want(t, http.StatusBadRequest, "bad_request")
	}
	for _, uploadID := range []string{"..%2f..%2fcarlos.db", "%2e%2e", strings.Repeat(".", 32)} {
		if r := a.patch(uploadID, 0, data); r.status < 300 {
			t.Fatal(uploadID, r.status)
		}
	}
	if count() != before {
		t.Fatal("files were created")
	}
}

// A download may last far longer than the idle timeout while it keeps moving,
// and the connection must stay usable afterwards.
func TestSlowDownloadOutlivesIdleTimeout(t *testing.T) {
	e := newEnv(t, func(c *Config) { c.IdleTimeout = 1500 * time.Millisecond })
	a := e.newFamily("Casa")
	trip, media, data := uuid(), uuid(), photo(16<<20)
	a.upload(trip, kindOriginal, media, "jpg", data, 8<<20)
	req, _ := http.NewRequest("GET", e.http.URL+"/v1/trips/"+trip+"/originals/"+media+"/jpg", nil)
	req.Header.Set("Authorization", "Bearer "+a.token)
	res, err := e.http.Client().Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer res.Body.Close()
	var got bytes.Buffer
	for {
		_, err := io.CopyN(&got, res.Body, 2<<20)
		if err == io.EOF {
			break
		}
		if err != nil {
			t.Fatal(err, got.Len())
		}
		time.Sleep(300 * time.Millisecond)
	}
	if !bytes.Equal(got.Bytes(), data) {
		t.Fatal("cut", got.Len())
	}
	a.do("GET", "/v1/family", nil).want(t, 200, "")
}

func TestLoggedFileErrorsCarryNoPaths(t *testing.T) {
	family := uuid()
	_, err := os.Open(filepath.Join(t.TempDir(), "blobs", family, "x"))
	if msg := loggable(fmt.Errorf("reading: %w", err)); strings.Contains(msg, family) || !strings.Contains(msg, "open") {
		t.Fatal(msg)
	}
	err = os.Rename(filepath.Join(t.TempDir(), family), filepath.Join(t.TempDir(), "y"))
	if msg := loggable(err); strings.Contains(msg, family) {
		t.Fatal(msg)
	}
}
