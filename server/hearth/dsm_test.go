package hearth

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
)

// fakeDSM answers like the login API in Synology's DSM Login Web API Guide.
// The second step is what DSM lists for the account next to error 403.
type fakeDSM struct {
	mu       sync.Mutex
	logins   int
	open     map[string]bool // sessions not logged out
	urls     []string
	offers   string // "errors" next to 403; empty for none
	redirect string
}

func (f *fakeDSM) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.urls = append(f.urls, r.URL.String())
	if f.redirect != "" {
		http.Redirect(w, r, f.redirect+r.URL.Path, http.StatusTemporaryRedirect)
		return
	}
	_ = r.ParseForm()
	say := func(v any) { _ = json.NewEncoder(w).Encode(v) }
	fail := func(code int) {
		e := map[string]any{"code": code}
		if code == 403 && f.offers != "" {
			e["errors"] = json.RawMessage(f.offers)
		}
		say(map[string]any{"success": false, "error": e})
	}
	switch r.URL.Path {
	case "/webapi/query.cgi":
		say(map[string]any{"success": true, "data": map[string]any{"SYNO.API.Auth": map[string]any{"path": "entry.cgi", "minVersion": 1, "maxVersion": 7}}})
	case "/webapi/entry.cgi":
		if r.PostFormValue("method") == "logout" {
			delete(f.open, r.PostFormValue("_sid"))
			say(map[string]any{"success": true})
			return
		}
		f.logins++
		user := strings.ToLower(r.PostFormValue("account"))
		pass, code := r.PostFormValue("passwd"), r.PostFormValue("otp_code")
		switch {
		case user == "expired" && pass == "right":
			fail(409)
		case (user != "dario" && user != "kim") || pass != "right & proper+1":
			fail(400)
		case user == "dario" && code == "":
			fail(403)
		case user == "dario" && code != "123456":
			fail(404)
		default:
			f.open["sid-"+user] = true
			say(map[string]any{"success": true, "data": map[string]any{"sid": "sid-" + user, "did": "x"}})
		}
	default:
		http.NotFound(w, r)
	}
}

func withDSM(t *testing.T, cfg Config) (*fakeDSM, *httptest.Server) {
	t.Helper()
	f := &fakeDSM{open: map[string]bool{}}
	dsm := httptest.NewServer(f)
	t.Cleanup(dsm.Close)
	cfg.DSM = "http://127.0.0.1:1 " + dsm.URL // the first doesn't answer
	return f, server(t, nil, cfg)
}

const dsmPass = "right & proper+1"

func creds(user, pass, code string) map[string]any {
	return map[string]any{"username": user, "password": pass, "code": code}
}

func TestDSMSignIn(t *testing.T) {
	f, srv := withDSM(t, Config{AllowSignup: true})
	anon := &client{t: t, base: srv.URL}
	if c := anon.must(200, "GET", "/api/hearth/config", nil); c["dsmSignIn"] != true {
		t.Fatalf("config doesn't offer DSM: %v", c)
	}

	// Password, then the code, then who this is in Hearth.
	if out := anon.must(200, "POST", "/api/hearth/dsm/sign-in", creds("Dario", dsmPass, "")); out["needsCode"] != true {
		t.Fatalf("no question for the code: %v", out)
	}
	anon.must(400, "POST", "/api/hearth/dsm/sign-in", creds("Dario", dsmPass, "999999"))
	first := anon.must(200, "POST", "/api/hearth/dsm/sign-in", creds("Dario", dsmPass, "123 456"))
	ticket, _ := first["ticket"].(string)
	if ticket == "" || first["token"] != nil {
		t.Fatalf("want a ticket and no session: %v", first)
	}

	// An existing account is connected with the ticket, which works once.
	dario := signUp(t, srv.URL, "Dario")
	dario.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Home"})
	dario.must(200, "POST", "/api/hearth/dsm/link", map[string]any{"ticket": ticket})
	dario.must(400, "POST", "/api/hearth/dsm/link", map[string]any{"ticket": ticket})
	if s := dario.must(200, "GET", "/api/hearth/dsm", nil); s["username"] != "dario" || s["canUnlink"] != true {
		t.Errorf("status %v", s)
	}
	in := anon.must(200, "POST", "/api/hearth/dsm/sign-in", creds("DARIO ", dsmPass, "123456"))
	rec, _ := in["record"].(map[string]any)
	if rec == nil || rec["id"] != dario.id || in["token"] == "" {
		t.Fatalf("signed in as someone else: %v", in)
	}
	if _, shown := rec["dsm_account"]; shown {
		t.Error("the DSM username is in the record")
	}

	// Connected to someone in a household: nobody else can take it.
	other := signUp(t, srv.URL, "Other")
	other.must(400, "POST", "/api/hearth/dsm/link", creds("dario", dsmPass, "123456"))

	dario.must(204, "POST", "/api/hearth/dsm/unlink", nil)
	if out := anon.must(200, "POST", "/api/hearth/dsm/sign-in", creds("dario", dsmPass, "123456")); out["ticket"] == nil {
		t.Errorf("still connected: %v", out)
	}

	if len(f.open) != 0 {
		t.Errorf("DSM sessions left open: %v", f.open)
	}
	for _, u := range f.urls {
		if strings.Contains(u, "?") {
			t.Errorf("something in the address: %s", u)
		}
	}
}

func TestDSMNewAccount(t *testing.T) {
	_, srv := withDSM(t, Config{AllowSignup: true})
	anon := &client{t: t, base: srv.URL}
	sign := func() map[string]any {
		return anon.must(200, "POST", "/api/hearth/dsm/sign-in", creds("kim", dsmPass, ""))
	}
	anon.must(400, "POST", "/api/hearth/dsm/create", map[string]any{"ticket": "made up", "name": "Kim"})
	made := anon.must(200, "POST", "/api/hearth/dsm/create", map[string]any{"ticket": sign()["ticket"], "name": "Kim"})
	kim := &client{t: t, base: srv.URL, token: made["token"].(string)}
	kim.id = made["record"].(map[string]any)["id"].(string)
	if again := sign(); again["record"].(map[string]any)["id"] != kim.id {
		t.Fatalf("a second account: %v", again)
	}
	// DSM is the only way into this one.
	kim.must(400, "POST", "/api/hearth/dsm/unlink", nil)
	anon.must(400, "POST", "/api/collections/users/auth-with-password", map[string]any{"identity": "", "password": ""})

	// Made by accident: the account they already had can still have it.
	real := signUp(t, srv.URL, "RealKim")
	real.must(200, "POST", "/api/hearth/dsm/link", creds("kim", dsmPass, ""))
	if again := sign(); again["record"].(map[string]any)["id"] != real.id {
		t.Errorf("not moved: %v", again)
	}
}

func TestDSMClosedSignup(t *testing.T) {
	_, srv := withDSM(t, Config{AllowSignup: false})
	anon := &client{t: t, base: srv.URL}
	out := anon.must(200, "POST", "/api/hearth/dsm/sign-in", creds("kim", dsmPass, ""))
	if out["signupEnabled"] != false {
		t.Errorf("%v", out)
	}
	anon.must(403, "POST", "/api/hearth/dsm/create", map[string]any{"ticket": out["ticket"], "name": "Kim"})
}

// Whoever could write dsm_account could sign in as somebody else, or wait for them.
func TestDSMAccountIsNotWritable(t *testing.T) {
	_, srv := withDSM(t, Config{AllowSignup: true})
	mallory := signUp(t, srv.URL, "Mallory")
	mallory.do("PATCH", "/api/collections/users/records/"+mallory.id, map[string]any{"dsm_account": "kim"})
	anon := &client{t: t, base: srv.URL}
	anon.do("POST", "/api/collections/users/records", map[string]any{
		"email": "m2@example.com", "password": "secret123", "passwordConfirm": "secret123", "name": "M", "dsm_account": "kim"})
	if out := anon.must(200, "POST", "/api/hearth/dsm/sign-in", creds("kim", dsmPass, "")); out["ticket"] == nil {
		t.Fatalf("kim ended up in someone else's account: %v", out)
	}
	mallory.deny("GET", "/api/collections/users/records?filter=dsm_account!=''", nil)
	// Signing up the ordinary way still needs an email.
	anon.must(400, "POST", "/api/collections/users/records", map[string]any{
		"password": "secret123", "passwordConfirm": "secret123", "name": "No email"})
}

func TestDSMGuessingStops(t *testing.T) {
	f, srv := withDSM(t, Config{AllowSignup: true})
	anon := &client{t: t, base: srv.URL}
	var wg sync.WaitGroup
	for range 20 {
		wg.Go(func() { anon.do("POST", "/api/hearth/dsm/sign-in", creds("kim", "wrong", "")) })
	}
	wg.Wait()
	if f.logins > 5 {
		t.Errorf("%d wrong tries reached DSM, want at most 5", f.logins)
	}
	anon.must(429, "POST", "/api/hearth/dsm/sign-in", creds("kim", dsmPass, ""))
}

func TestDSMSecondStepAndRefusals(t *testing.T) {
	f, srv := withDSM(t, Config{AllowSignup: true})
	anon := &client{t: t, base: srv.URL}
	message := func(want int, body any) string {
		out := anon.must(want, "POST", "/api/hearth/dsm/sign-in", body)
		m, _ := out["message"].(string)
		return m
	}
	// Both a code and approval on the phone: the code is asked for.
	f.offers = `{"token":"t","types":[{"type":"otp"},{"type":"authenticator"}]}`
	if out := anon.must(200, "POST", "/api/hearth/dsm/sign-in", creds("dario", dsmPass, "")); out["needsCode"] != true {
		t.Errorf("%v", out)
	}
	f.offers = `{"token":"t","types":[{"type":"authenticator"}]}`
	if m := message(400, creds("dario", dsmPass, "")); !strings.Contains(m, "verification code") {
		t.Errorf("approval only: %q", m)
	}
	f.offers = `[]` // nothing Hearth can read: ask for the code
	if out := anon.must(200, "POST", "/api/hearth/dsm/sign-in", creds("dario", dsmPass, "")); out["needsCode"] != true {
		t.Errorf("%v", out)
	}
	if m := message(400, creds("expired", "right", "")); !strings.Contains(m, "expired") {
		t.Errorf("%q", m)
	}
	// Sent on somewhere else: the password doesn't follow.
	elsewhere := &fakeDSM{open: map[string]bool{}}
	away := httptest.NewServer(elsewhere)
	defer away.Close()
	f.redirect = away.URL
	message(502, creds("kim", dsmPass, ""))
	if len(elsewhere.urls) != 0 {
		t.Error("followed a redirect")
	}
}

func TestDSMOnlyEncrypted(t *testing.T) {
	f, srv := withDSM(t, Config{AllowSignup: true})
	try := func(remote, proto string) int {
		req := httptest.NewRequest("POST", "/api/hearth/dsm/sign-in", strings.NewReader(`{"username":"kim","password":"right & proper+1"}`))
		req.Header.Set("Content-Type", "application/json")
		req.RemoteAddr = remote
		if proto != "" {
			req.Header.Set("X-Forwarded-Proto", proto)
		}
		w := httptest.NewRecorder()
		srv.Config.Handler.ServeHTTP(w, req)
		return w.Code
	}
	if got := try("192.168.1.30:5555", ""); got != 400 || f.logins != 0 {
		t.Errorf("plain http from the network: %d, %d logins", got, f.logins)
	}
	if got := try("172.17.0.1:5555", "https"); got != 200 {
		t.Errorf("behind an https proxy: %d", got)
	}
	if got := try("127.0.0.1:5555", ""); got != 200 {
		t.Errorf("through DSM's web server: %d", got)
	}
}

func TestNoDSM(t *testing.T) {
	srv := server(t, nil, Config{AllowSignup: true})
	anon := &client{t: t, base: srv.URL}
	if c := anon.must(200, "GET", "/api/hearth/config", nil); c["dsmSignIn"] != false {
		t.Errorf("%v", c)
	}
	anon.must(400, "POST", "/api/hearth/dsm/sign-in", creds("kim", dsmPass, ""))
}
