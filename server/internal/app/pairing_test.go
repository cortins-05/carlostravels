package app

import (
	"context"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestPairingAndSingleUse(t *testing.T) {
	e := newEnv(t)
	first := e.newFamily("Casa")
	code := first.inviteCode()
	// Typed by hand: lowercase with dashes and spaces.
	second, r := e.pairWith(" "+strings.ToLower(groupCode(code))+" ", "", "")
	r.want(t, http.StatusCreated, "")
	if second.family != first.family {
		t.Fatal("different family")
	}
	_, r = e.pairWith(code, "", "")
	r.want(t, http.StatusForbidden, "invalid_invitation")

	for _, bad := range []string{"", "nope", code[:codeIDLen] + strings.Repeat("A", codeLen-codeIDLen), strings.Repeat("A", codeLen), strings.Repeat("A", 500)} {
		_, r = e.pairWith(bad, "", "")
		r.want(t, http.StatusForbidden, "invalid_invitation")
	}
	// A wrong secret does not burn the invitation.
	code = first.inviteCode()
	_, r = e.pairWith(code[:codeIDLen]+strings.Repeat("A", codeLen-codeIDLen), "", "")
	r.want(t, http.StatusForbidden, "")
	_, r = e.pairWith(code, "", "")
	r.want(t, http.StatusCreated, "")
}

func TestExpiredInvitation(t *testing.T) {
	e := newEnv(t)
	first := e.newFamily("Casa")
	code, _, err := e.store.CreateInvite(context.Background(), first.family, first.id, -time.Second)
	if err != nil {
		t.Fatal(err)
	}
	_, r := e.pairWith(code, "", "")
	r.want(t, http.StatusForbidden, "invalid_invitation")
}

func TestBootstrapCannotTakeOverAFamily(t *testing.T) {
	e := newEnv(t)
	first := e.newFamily("Casa")
	code, _, _ := e.store.CreateInvite(context.Background(), "", "", time.Hour)
	_, r := e.pairWith(code, first.family, "Intrusa")
	r.want(t, http.StatusConflict, "family_exists")
	// The code survives a failed attempt, and needs a family.
	_, r = e.pairWith(code, "", "")
	r.want(t, http.StatusBadRequest, "bad_request")
	_, r = e.pairWith(code, uuid(), "Otra")
	r.want(t, http.StatusCreated, "")
}

func TestInviteOfOtherFamilyIsRejected(t *testing.T) {
	e := newEnv(t)
	a, b := e.newFamily("A"), e.newFamily("B")
	code := a.inviteCode()
	_, r := e.pairWith(code, b.family, "B")
	r.want(t, http.StatusForbidden, "invalid_invitation")
}

func TestActiveDeviceIDCannotBeHijacked(t *testing.T) {
	e := newEnv(t)
	first := e.newFamily("Casa")
	r := e.do("", "POST", "/v1/pair", jsonBytes(pairRequest{Code: first.inviteCode(), DeviceID: first.id, DeviceName: "Otro"}))
	r.want(t, http.StatusConflict, "device_exists")
	first.do("GET", "/v1/family", nil).want(t, http.StatusOK, "")
}

func TestListRevokeAndRepair(t *testing.T) {
	e := newEnv(t)
	first := e.newFamily("Casa")
	lost := first.join()
	pending := lost.inviteCode()

	var list struct{ Devices []Device }
	first.do("GET", "/v1/devices", nil).want(t, http.StatusOK, "").into(t, &list)
	if len(list.Devices) != 2 {
		t.Fatalf("devices: %+v", list)
	}
	for _, d := range list.Devices {
		if d.Current != (d.ID == first.id) {
			t.Fatalf("current flag: %+v", d)
		}
	}

	first.do("DELETE", "/v1/devices/"+lost.id, nil).want(t, http.StatusNoContent, "")
	lost.do("GET", "/v1/family", nil).want(t, http.StatusUnauthorized, "unauthorized")
	lost.do("POST", "/v1/invites", nil).want(t, http.StatusUnauthorized, "")
	lost.do("GET", "/v1/changes", nil).want(t, http.StatusUnauthorized, "")
	// Invitations made by the revoked phone die with it.
	_, r := e.pairWith(pending, "", "")
	r.want(t, http.StatusForbidden, "invalid_invitation")

	// It can come back only with a new invitation, and gets a new token.
	r = e.do("", "POST", "/v1/pair", jsonBytes(pairRequest{Code: first.inviteCode(), DeviceID: lost.id, DeviceName: "Recuperado"}))
	r.want(t, http.StatusCreated, "")
	lost.do("GET", "/v1/family", nil).want(t, http.StatusUnauthorized, "")
}

func TestBadTokens(t *testing.T) {
	e := newEnv(t)
	first := e.newFamily("Casa")
	id, _, _ := splitToken(first.token)
	for _, token := range []string{"", "x", tokenPrefix, tokenPrefix + id + "_wrong", first.token + "a", strings.Repeat("a", 5000)} {
		e.do(token, "GET", "/v1/family", nil).want(t, http.StatusUnauthorized, "")
	}
}

func TestSecretsAreStoredOnlyAsHashesAndNotLogged(t *testing.T) {
	e := newEnv(t)
	first := e.newFamily("Nombre Secreto")
	code := first.inviteCode()
	first.do("GET", "/v1/family", nil).want(t, http.StatusOK, "")
	first.do("GET", "/v1/devices", nil).want(t, http.StatusOK, "")
	trip := uuid()
	first.do("PUT", batchPathOf(trip, first.id, 1), batchBody(first.id, 1, `{"note":"contenido privado"}`)).want(t, http.StatusCreated, "")

	_, secret, _ := splitToken(first.token)
	var db []byte
	for _, name := range []string{"carlos.db", "carlos.db-wal"} {
		b, _ := os.ReadFile(filepath.Join(e.cfg.DataDir, name))
		db = append(db, b...)
	}
	for _, s := range []string{secret, code[codeIDLen:]} {
		if strings.Contains(string(db), s) {
			t.Fatal("a secret is stored in clear text")
		}
	}
	logs := e.logs.String()
	for _, s := range []string{secret, code, "Nombre Secreto", "contenido privado", first.id, first.family, trip, "127.0.0.1"} {
		if strings.Contains(logs, s) {
			t.Fatalf("log contains %q:\n%s", s, logs)
		}
	}
	if !strings.Contains(logs, "route=") {
		t.Fatal("nothing was logged")
	}
}

func TestPairingRateLimit(t *testing.T) {
	e := newEnv(t, func(c *Config) { c.PairPerMinute = 3 })
	for range 3 {
		_, r := e.pairWith("nope", "", "")
		r.want(t, http.StatusForbidden, "")
	}
	_, r := e.pairWith("nope", "", "")
	r.want(t, http.StatusTooManyRequests, "rate_limited")
	// Forged proxy headers change nothing unless a proxy is configured.
	e.do("", "POST", "/v1/pair", []byte(`{}`), map[string]string{"X-Forwarded-For": "203.0.113.9"}).want(t, http.StatusTooManyRequests, "")
}

func TestRateLimitBehindProxyAndGlobalCap(t *testing.T) {
	e := newEnv(t, func(c *Config) { c.PairPerMinute = 2; c.TrustProxy = true })
	try := func(ip string) int {
		return e.do("", "POST", "/v1/pair", []byte(`{}`), map[string]string{"X-Forwarded-For": "198.51.100.1, " + ip}).status
	}
	try("203.0.113.1")
	try("203.0.113.1")
	if try("203.0.113.1") != http.StatusTooManyRequests {
		t.Fatal("same address not limited")
	}
	if try("203.0.113.2") == http.StatusTooManyRequests {
		t.Fatal("another address limited")
	}
	for i := range 20 {
		try("203.0.113." + string(rune('0'+i%10)) + "9")
	}
	if try("203.0.113.250") != http.StatusTooManyRequests {
		t.Fatal("no global cap")
	}
}

func TestLimiterRefills(t *testing.T) {
	l := newLimiter(2)
	at := time.Unix(0, 0)
	l.now = func() time.Time { return at }
	if !l.allow("a") || !l.allow("a") || l.allow("a") {
		t.Fatal("burst")
	}
	at = at.Add(30 * time.Second)
	if !l.allow("a") || l.allow("a") {
		t.Fatal("refill")
	}
}

func TestInviteCarriesPublicURL(t *testing.T) {
	e := newEnv(t)
	first := e.newFamily("Los Muñoz & cía")
	var out struct {
		Code, Link, ServerURL string
		ExpiresAt             int64
	}
	first.do("POST", "/v1/invites", nil).want(t, http.StatusCreated, "").into(t, &out)
	want := "https://cortins-05.github.io/carlostravels/unirse/#v=2&f=" + first.family +
		"&n=Los%20Mu%C3%B1oz%20%26%20c%C3%ADa&s=https%3A%2F%2Fviajes.test%3A8443&c=" + out.Code
	if out.Link != want || out.ServerURL != "https://viajes.test:8443" {
		t.Fatalf("link:\n%s\n%s", out.Link, want)
	}
	if left := time.Until(time.UnixMilli(out.ExpiresAt)); left < 9*time.Minute || left > 10*time.Minute {
		t.Fatal("expiry", left)
	}
}

func TestPendingInvitationLimit(t *testing.T) {
	e := newEnv(t)
	first := e.newFamily("Casa")
	for range maxPendingInvites {
		first.inviteCode()
	}
	first.do("POST", "/v1/invites", nil).want(t, http.StatusTooManyRequests, "too_many_invitations")
}

func TestInfoAndHealthHaveNoSensitiveData(t *testing.T) {
	e := newEnv(t)
	first := e.newFamily("Casa")
	if body := string(e.do("", "GET", "/healthz", nil).want(t, 200, "").body); body != "{\"status\":\"ok\"}\n" {
		t.Fatal(body)
	}
	var info map[string]any
	r := e.do("", "GET", "/v1/info", nil).want(t, 200, "")
	r.into(t, &info)
	if info["service"] != "carlostravels" || info["apiVersion"] != float64(1) {
		t.Fatal(info)
	}
	if strings.Contains(string(r.body), first.family) || strings.Contains(string(r.body), "Casa") {
		t.Fatal("leak")
	}
}
