package app

import (
	"bytes"
	"context"
	"io/fs"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func cli(t *testing.T, vars map[string]string, args ...string) (string, int) {
	t.Helper()
	var out, errOut bytes.Buffer
	code := Run(context.Background(), args, func(k string) string { return vars[k] }, &out, &errOut)
	return out.String() + errOut.String(), code
}

func TestBackupAndRestoreEndToEnd(t *testing.T) {
	cfg := testConfig(t)
	e := startEnv(t, cfg)
	a := e.newFamily("Casa")
	trip, media, data := uuid(), uuid(), photo(50_000)
	a.upload(trip, kindOriginal, media, "jpg", data, 1<<20)
	batch := batchBody(a.id, 1, "")
	a.do("PUT", batchPathOf(trip, a.id, 1), batch).want(t, http.StatusCreated, "")
	var pending uploadState
	a.startUpload(trip, kindMedia, uuid(), "jpg", data).want(t, 200, "").into(t, &pending)
	cursor := a.pull("", 10).Cursor
	var before, after struct{ HistoryID string }
	a.do("GET", "/v1/family", nil).want(t, 200, "").into(t, &before)

	// Backup with the server running and writing.
	dest := filepath.Join(t.TempDir(), "copy")
	stop := make(chan struct{})
	finished := make(chan struct{})
	go func() {
		defer close(finished)
		for seq := 2; ; seq++ {
			select {
			case <-stop:
				return
			default:
			}
			e.request(a.token, "PUT", batchPathOf(trip, a.id, seq), batchBody(a.id, seq, ""), nil)
		}
	}()
	out, code := cli(t, map[string]string{"CARLOS_DATA_DIR": cfg.DataDir}, "backup", dest)
	close(stop)
	<-finished
	if code != 0 {
		t.Fatal(out)
	}
	if out, code = cli(t, nil, "verify-backup", dest); code != 0 {
		t.Fatal(out)
	}
	if out, code = cli(t, map[string]string{"CARLOS_DATA_DIR": cfg.DataDir}, "backup", dest); code == 0 {
		t.Fatal("overwrote a backup", out)
	}
	filepath.WalkDir(dest, func(path string, d fs.DirEntry, _ error) error {
		if info, _ := d.Info(); info.Mode().Perm()&0o077 != 0 {
			t.Error("readable by others:", path, info.Mode())
		}
		return nil
	})

	restored := filepath.Join(t.TempDir(), "data")
	if out, code = cli(t, map[string]string{"CARLOS_DATA_DIR": cfg.DataDir}, "restore", dest); code == 0 {
		t.Fatal("restored over live data", out)
	}
	if out, code = cli(t, map[string]string{"CARLOS_DATA_DIR": restored}, "restore", dest); code != 0 {
		t.Fatal(out)
	}
	cfg.DataDir = restored
	e2 := startEnv(t, cfg)
	b := &phone{e: e2, id: a.id, token: a.token}
	if got := b.do("GET", "/v1/trips/"+trip+"/originals/"+media+"/jpg", nil).want(t, 200, ""); !bytes.Equal(got.body, data) {
		t.Fatal("photo differs")
	}
	if got := b.do("GET", batchPathOf(trip, a.id, 1), nil).want(t, 200, ""); !bytes.Equal(got.body, batch) {
		t.Fatal("batch differs")
	}
	b.do("GET", "/v1/changes?after="+cursor, nil).want(t, http.StatusGone, "cursor_reset")
	b.patch(pending.UploadID, 0, data).want(t, http.StatusNotFound, "")
	b.do("GET", "/v1/family", nil).want(t, 200, "").into(t, &after)
	if before.HistoryID == "" || before.HistoryID == after.HistoryID {
		t.Fatal("history id", before, after)
	}
}

func TestDamagedBackupIsDetected(t *testing.T) {
	e := newEnv(t)
	a := e.newFamily("Casa")
	a.upload(uuid(), kindMedia, uuid(), "jpg", photo(1000), 1000)
	make := func() (string, string) {
		dest := filepath.Join(t.TempDir(), "copy")
		if _, err := e.store.Backup(context.Background(), dest); err != nil {
			t.Fatal(err)
		}
		blobs, _ := filepath.Glob(filepath.Join(dest, "blobs", "*", "*", "*"))
		if len(blobs) != 1 {
			t.Fatal(blobs)
		}
		return dest, blobs[0]
	}
	check := func(dest, why string) {
		if _, err := VerifyBackup(context.Background(), dest); err == nil {
			t.Fatal("not detected:", why)
		}
		target := filepath.Join(t.TempDir(), "data")
		if _, err := Restore(context.Background(), dest, target); err == nil {
			t.Fatal("restored:", why)
		}
		if _, err := os.Stat(target); !os.IsNotExist(err) {
			t.Fatal("wrote before verifying")
		}
	}
	dest, blob := make()
	os.WriteFile(blob, []byte("damaged"), 0o600)
	check(dest, "changed photo")
	dest, blob = make()
	os.Remove(blob)
	check(dest, "missing photo")
	dest, _ = make()
	f, _ := os.OpenFile(filepath.Join(dest, "carlos.db"), os.O_WRONLY, 0)
	f.WriteAt([]byte("zz"), 200)
	f.Close()
	check(dest, "damaged database")
	dest, _ = make()
	os.Remove(filepath.Join(dest, manifestName))
	check(dest, "incomplete copy")
}

func TestCommandLine(t *testing.T) {
	cfg := testConfig(t)
	vars := map[string]string{"CARLOS_DATA_DIR": cfg.DataDir, "CARLOS_DOMAIN": "viajes.test", "CARLOS_HTTPS_PORT": "8443"}
	out, code := cli(t, vars, "bootstrap")
	if code != 0 || !strings.Contains(out, "https://viajes.test:8443") {
		t.Fatal(out)
	}
	invite := strings.Fields(out[strings.Index(out, "\n\n")+2:])[0]
	e := startEnv(t, cfg)
	p, r := e.pairWith(invite, uuid(), "Casa")
	r.want(t, http.StatusCreated, "")

	if out, code = cli(t, vars, "families"); code != 0 || !strings.Contains(out, p.family) {
		t.Fatal(out)
	}
	if out, code = cli(t, vars, "invite", "--family", p.family); code != 0 || !strings.Contains(out, "#v=2&f="+p.family) {
		t.Fatal(out)
	}
	if out, code = cli(t, vars, "invite", "--family", uuid()); code == 0 {
		t.Fatal(out)
	}
	if out, code = cli(t, vars, "devices", "--family", p.family); code != 0 || !strings.Contains(out, p.id) {
		t.Fatal(out)
	}
	if out, code = cli(t, vars, "revoke", "--family", p.family, "--device", p.id); code != 0 {
		t.Fatal(out)
	}
	p.do("GET", "/v1/family", nil).want(t, http.StatusUnauthorized, "")
	for _, args := range [][]string{{}, {"nope"}, {"revoke"}, {"backup"}, {"devices", "--family", "x"}} {
		if _, code = cli(t, vars, args...); code == 0 {
			t.Fatal(args)
		}
	}
	healthy := map[string]string{"CARLOS_ADDR": strings.TrimPrefix(e.http.URL, "http://")}
	if out, code = cli(t, healthy, "healthcheck"); code != 0 {
		t.Fatal(out)
	}
	e.http.Close()
	if out, code = cli(t, healthy, "healthcheck"); code == 0 {
		t.Fatal("healthy with the server down", out)
	}
}

func TestConfiguration(t *testing.T) {
	load := func(vars map[string]string) (Config, error) {
		return ConfigFromEnv(func(k string) string { return vars[k] })
	}
	c, err := load(map[string]string{"CARLOS_DOMAIN": "viajes.mi-casa.es", "CARLOS_HTTP_PORT": "9000", "CARLOS_QUOTA_GB": "3"})
	if err != nil || c.PublicURL != "https://viajes.mi-casa.es" || c.Addr != "127.0.0.1:9000" || c.QuotaBytes != 3<<30 {
		t.Fatal(c, err)
	}
	c, err = load(map[string]string{"CARLOS_DOMAIN": "nas.cola.ts.net", "CARLOS_HTTPS_PORT": "8443"})
	if err != nil || c.PublicURL != "https://nas.cola.ts.net:8443" {
		t.Fatal(c, err)
	}
	for name, values := range map[string][]string{
		"CARLOS_DOMAIN":      {"https://viajes.test", "viajes.test:8443", "viajes.test/x", "192.168.1.4", "Viajes.test", "casa", "a..b", "viajes.example.com", "a b.es", "-a.es"},
		"CARLOS_HTTPS_PORT":  {"0", "65536", "abc", "-1", "8443 "},
		"CARLOS_HTTP_PORT":   {"0", "70000", "x"},
		"CARLOS_QUOTA_GB":    {"0", "-1", "1.5", "10GB", "99999999999"},
		"CARLOS_MIN_FREE_GB": {"-1", "x"},
		"CARLOS_TRUST_PROXY": {"si", "1"},
		"CARLOS_ADDR":        {"8080"},
	} {
		for _, v := range values {
			_, err := load(map[string]string{name: v})
			if err == nil || !strings.Contains(err.Error(), name) {
				t.Error(name, v, err)
			}
		}
	}
}
