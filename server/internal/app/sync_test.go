package app

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"maps"
	"net/http"
	"net/url"
	"os"
	"sync"
	"testing"
)

func (p *phone) pull(after string, limit int) changePage {
	p.e.t.Helper()
	var page changePage
	p.do("GET", fmt.Sprintf("/v1/changes?after=%s&limit=%d", url.QueryEscape(after), limit), nil).
		want(p.e.t, http.StatusOK, "").into(p.e.t, &page)
	return page
}

func TestBatchesAreImmutableAndIdempotent(t *testing.T) {
	e := newEnv(t)
	a := e.newFamily("Casa")
	trip := uuid()
	body := batchBody(a.id, 1, "")
	a.do("PUT", batchPathOf(trip, a.id, 1), body).want(t, http.StatusCreated, "")
	a.do("PUT", batchPathOf(trip, a.id, 1), body).want(t, http.StatusOK, "")
	a.do("PUT", batchPathOf(trip, a.id, 1), batchBody(a.id, 1, `{}`)).want(t, http.StatusConflict, "conflict")
	got := a.do("GET", batchPathOf(trip, a.id, 1), nil).want(t, http.StatusOK, "")
	if !bytes.Equal(got.body, body) {
		t.Fatal("content changed")
	}
	if page := a.pull("", 10); len(page.Batches) != 1 || page.More {
		t.Fatal(page)
	}
}

func TestSharedVectorBatchesAndUnknownVersionsAreUntouched(t *testing.T) {
	data, err := os.ReadFile("../../../docs/vectores/merge.json")
	if err != nil {
		t.Skip("shared vectors not available:", err)
	}
	var vectors struct {
		Batches []struct{ Name, JSON, Result string }
	}
	if err := json.Unmarshal(data, &vectors); err != nil {
		t.Fatal(err)
	}
	e := newEnv(t)
	a := e.newFamily("Casa")
	trip := uuid()
	stored := 0
	bodies := []string{"  {\"v\": 7, \"algo\": \"nuevo ñ <&>\",\n \"seq\": \"x\"}\n"}
	for _, b := range vectors.Batches {
		if b.Result == "needsUpdate" {
			bodies = append(bodies, b.JSON)
		}
	}
	for i, content := range bodies {
		a.do("PUT", batchPathOf(trip, a.id, i+1), []byte(content)).want(t, http.StatusCreated, "")
		got := a.do("GET", batchPathOf(trip, a.id, i+1), nil).want(t, 200, "")
		if string(got.body) != content {
			t.Fatalf("changed: %q != %q", got.body, content)
		}
		stored++
	}
	page := a.pull("", 200)
	if len(page.Batches) != stored {
		t.Fatal(len(page.Batches))
	}
	for i, b := range page.Batches {
		if b.Content != bodies[i] || b.SHA256 != digestOf([]byte(bodies[i])) {
			t.Fatalf("changed in feed: %q", b.Content)
		}
	}
}

func TestInvalidBatches(t *testing.T) {
	e := newEnv(t, func(c *Config) { c.MaxBatchBytes = 1000 })
	a := e.newFamily("Casa")
	trip := uuid()
	path := batchPathOf(trip, a.id, 1)
	for _, body := range []string{"", "nope", "[1]", "{}", `{"v":"1"}`, `{"v":0}`, `{"v":1}`, `{"v":1,"deviceId":"x","seq":1}`,
		string(batchBody(a.id, 2, "")), string(batchBody(uuid(), 1, "")), "{\"v\":2,\"a\":\"\xff\"}", `{"v":2} {"v":2}`} {
		a.do("PUT", path, []byte(body)).want(t, http.StatusBadRequest, "bad_batch")
	}
	a.do("PUT", path, batchBody(a.id, 1, `"`+string(bytes.Repeat([]byte("a"), 2000))+`"`)).want(t, http.StatusRequestEntityTooLarge, "too_large")
	for _, seq := range []string{"0", "-1", "100000000", "x"} {
		a.do("PUT", "/v1/trips/"+trip+"/batches/"+a.id+"/"+seq, batchBody(a.id, 1, "")).want(t, http.StatusBadRequest, "")
	}
	b := a.join()
	a.do("PUT", batchPathOf(trip, b.id, 1), batchBody(b.id, 1, "")).want(t, http.StatusForbidden, "forbidden")
	if page := a.pull("", 10); len(page.Batches) != 0 {
		t.Fatal("something was stored")
	}
}

func TestCursors(t *testing.T) {
	e := newEnv(t)
	a := e.newFamily("Casa")
	trip := uuid()
	empty := a.pull("", 10)
	for seq := 1; seq <= 5; seq++ {
		a.do("PUT", batchPathOf(trip, a.id, seq), batchBody(a.id, seq, "")).want(t, http.StatusCreated, "")
	}
	cursor, seen := empty.Cursor, 0
	for {
		page := a.pull(cursor, 2)
		for _, b := range page.Batches {
			seen++
			if b.Seq != int64(seen) {
				t.Fatal("order", b.Seq, seen)
			}
		}
		cursor = page.Cursor
		if !page.More {
			break
		}
	}
	if seen != 5 {
		t.Fatal(seen)
	}
	if page := a.pull(cursor, 2); len(page.Batches) != 0 || page.Cursor != cursor {
		t.Fatal(page)
	}
	for _, bad := range []string{"x", "1", "abc.x", "abc.-1"} {
		a.do("GET", "/v1/changes?after="+bad, nil).want(t, http.StatusBadRequest, "")
	}
	a.do("GET", "/v1/changes?after=0000000000000000.1", nil).want(t, http.StatusGone, "cursor_reset")
	epoch, _ := e.store.Epoch(context.Background())
	a.do("GET", "/v1/changes?after="+epoch+".99", nil).want(t, http.StatusGone, "cursor_reset")
	if err := e.store.ResetCursors(context.Background()); err != nil {
		t.Fatal(err)
	}
	a.do("GET", "/v1/changes?after="+cursor, nil).want(t, http.StatusGone, "cursor_reset")
}

func TestLargeFeedIsPagedBySize(t *testing.T) {
	e := newEnv(t)
	a := e.newFamily("Casa")
	trip := uuid()
	big := `"` + string(bytes.Repeat([]byte("a"), 3<<20)) + `"`
	for seq := 1; seq <= 4; seq++ {
		a.do("PUT", batchPathOf(trip, a.id, seq), batchBody(a.id, seq, big)).want(t, http.StatusCreated, "")
	}
	page := a.pull("", 200)
	if len(page.Batches) != 2 || !page.More {
		t.Fatal(len(page.Batches), page.More)
	}
}

func TestConcurrentPushAndPullLosesNothing(t *testing.T) {
	const writers, perWriter = 6, 40
	e := newEnv(t)
	first := e.newFamily("Casa")
	phones := []*phone{first}
	for len(phones) < writers {
		phones = append(phones, first.join())
	}
	trip := uuid()
	var pushers, pullers sync.WaitGroup
	done := make(chan struct{})
	for _, p := range phones {
		pushers.Add(1)
		go func() {
			defer pushers.Done()
			for seq := 1; seq <= perWriter; seq++ {
				// Every batch is retried once, as after a lost answer.
				for attempt := range 2 {
					r, err := e.request(p.token, "PUT", batchPathOf(trip, p.id, seq), batchBody(p.id, seq, ""), nil)
					want := []int{http.StatusCreated, http.StatusOK}[attempt]
					if err != nil || r.status != want {
						t.Error("push", r.status, string(r.body), err)
						return
					}
				}
			}
		}()
	}
	for range 4 {
		pullers.Add(1)
		go func() {
			defer pullers.Done()
			seen := map[string]int{}
			cursor, finished := "", false
			for {
				r, err := e.request(first.token, "GET", "/v1/changes?limit=7&after="+cursor, nil, nil)
				var page changePage
				if err != nil || r.status != 200 || json.Unmarshal(r.body, &page) != nil {
					t.Error("pull", r.status, err)
					return
				}
				for _, b := range page.Batches {
					seen[fmt.Sprintf("%s/%d", b.DeviceID, b.Seq)]++
				}
				cursor = page.Cursor
				if page.More {
					continue
				}
				if finished {
					break
				}
				select {
				case <-done:
					finished = true
				default:
				}
			}
			if len(seen) != writers*perWriter {
				t.Error("missing batches:", writers*perWriter-len(seen))
			}
			for k, n := range seen {
				if n != 1 {
					t.Error("received", n, "times:", k)
				}
			}
		}()
	}
	pushers.Wait()
	close(done)
	pullers.Wait()
}

// client is a minimal phone: entities merged by the highest hlc, as in the apps.
type client struct {
	p      *phone
	trip   string
	seq    int
	clock  int64
	cursor string
	state  map[string]string // entity id -> "hlc value"
	outbox []clientEvent
}

type clientEvent struct {
	Entity string `json:"entityId"`
	HLC    string `json:"hlc"`
	Value  string `json:"value"`
}

func (c *client) apply(ev clientEvent) {
	if v := ev.HLC + " " + ev.Value; v > c.state[ev.Entity] {
		c.state[ev.Entity] = v
	}
}

func (c *client) edit(entity, value string, at int64) {
	c.clock = max(c.clock+1, at)
	ev := clientEvent{entity, fmt.Sprintf("%015d-0000-%s", c.clock, c.p.id), value}
	c.apply(ev)
	c.outbox = append(c.outbox, ev)
}

func (c *client) push() {
	t := c.p.e.t
	t.Helper()
	if len(c.outbox) == 0 {
		return
	}
	c.seq++
	body := jsonBytes(map[string]any{"v": 1, "deviceId": c.p.id, "seq": c.seq, "events": c.outbox})
	c.p.do("PUT", batchPathOf(c.trip, c.p.id, c.seq), body).want(t, http.StatusCreated, "")
	c.outbox = nil
}

func (c *client) pull() {
	t := c.p.e.t
	t.Helper()
	for {
		r := c.p.do("GET", "/v1/changes?limit=2&after="+c.cursor, nil)
		if r.status == http.StatusGone {
			// The server went back in time: pull it all and send everything again.
			c.cursor = ""
			for entity, v := range c.state {
				c.outbox = append(c.outbox, clientEvent{entity, v[:len("000000000000000-0000-")+36], v[len("000000000000000-0000-")+37:]})
			}
			continue
		}
		var page changePage
		r.want(t, 200, "").into(t, &page)
		for _, b := range page.Batches {
			var batch struct{ Events []clientEvent }
			if err := json.Unmarshal([]byte(b.Content), &batch); err != nil {
				t.Fatal(err)
			}
			for _, ev := range batch.Events {
				c.apply(ev)
			}
		}
		c.cursor = page.Cursor
		if !page.More {
			return
		}
	}
}

func TestTwoClientsConverge(t *testing.T) {
	e := newEnv(t)
	first := e.newFamily("Casa")
	trip := uuid()
	a := &client{p: first, trip: trip, state: map[string]string{}}
	b := &client{p: first.join(), trip: trip, state: map[string]string{}}

	a.edit("note-1", "a1", 1000)
	a.edit("note-2", "a2", 1001)
	a.push()
	b.edit("note-1", "b1", 2000) // newer, made offline
	b.edit("note-3", "b3", 500)
	b.pull()
	b.push()
	a.edit("note-2", "a2bis", 3000)
	a.pull()
	a.push()
	b.pull()
	a.pull()
	if !maps.Equal(a.state, b.state) || len(a.state) != 3 {
		t.Fatal(a.state, b.state)
	}

	// Lose the server's history; both keep working and converge again.
	if err := e.store.ResetCursors(context.Background()); err != nil {
		t.Fatal(err)
	}
	b.edit("note-4", "b4", 4000)
	for range 2 {
		a.pull()
		a.push()
		b.pull()
		b.push()
	}
	a.pull()
	b.pull()
	if !maps.Equal(a.state, b.state) || len(a.state) != 4 {
		t.Fatal(a.state, b.state)
	}
}
