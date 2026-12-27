package hearth

import (
	"context"
	"crypto/rand"
	"crypto/tls"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"os"
	"strings"
	"sync"
	"time"
	"unicode"

	"github.com/pocketbase/pocketbase/apis"
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/migrations"
	"github.com/pocketbase/pocketbase/tools/router"
	"github.com/pocketbase/pocketbase/tools/types"
)

// Signing in with a Synology (DSM) account. Hearth hands the username, the
// password and the 2-factor code to DSM's own login API on the same NAS, and
// if DSM accepts them, signs in the Hearth account that DSM account is
// connected to. Hearth keeps none of the three, and ends the DSM session at once.
//
// The API: "DSM Login Web API Guide", Synology.

// A Hearth account knows its DSM account by name (users.dsm_account). Only the
// routes below set it: whoever could write it could sign in as somebody else.
func init() {
	migrations.Register(func(app core.App) error {
		users, err := app.FindCollectionByNameOrId("users")
		if err != nil {
			return err
		}
		users.Fields.Add(&core.TextField{Name: "dsm_account", Max: 256, Hidden: true,
			Help: "The Synology account this person signs in with. Set from Hearth itself."})
		users.AddIndex("idx_users_dsm_account", true, "dsm_account", "dsm_account != ''")
		const untouched = ` && @request.body.dsm_account:isset = false`
		if users.CreateRule != nil {
			users.CreateRule = types.Pointer(*users.CreateRule + untouched)
		}
		if users.UpdateRule != nil {
			users.UpdateRule = types.Pointer(*users.UpdateRule + untouched)
		}
		// Accounts made by signing in with DSM have no email. Signing up still
		// asks for one (see registerDSM).
		if email, ok := users.Fields.GetByName(core.FieldNameEmail).(*core.EmailField); ok {
			email.Required = false
		}
		return app.Save(users)
	}, nil, "1767340800_hearth_dsm.go")
}

// What DSM said about a sign-in.
var (
	errDSMCode     = errors.New("DSM wants a 2-factor code")
	errDSMWrong    = errors.New("wrong username or password")
	errDSMBadCode  = errors.New("wrong 2-factor code")
	errDSMApproval = errors.New("DSM only offers approval on the phone")
)

// dsmRefusal is any other answer, in words for the person signing in.
type dsmRefusal struct{ message string }

func (r dsmRefusal) Error() string { return r.message }

// dsmClient talks to the login API of the DSM that Hearth runs on.
type dsmClient struct {
	addresses []string // where DSM may answer, best first
	http      *http.Client
}

// newDSM returns nil when no address is set: Hearth isn't on a Synology NAS.
func newDSM(addresses string) *dsmClient {
	d := &dsmClient{http: &http.Client{
		Timeout: 15 * time.Second,
		// A redirect must never carry a password somewhere else.
		CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
	}}
	loopbackOnly := true
	for _, a := range strings.Fields(addresses) {
		u, err := url.Parse(strings.TrimRight(a, "/"))
		if err != nil || u.Host == "" || (u.Scheme != "http" && u.Scheme != "https") {
			continue
		}
		loopbackOnly = loopbackOnly && isLoopback(u.Hostname())
		d.addresses = append(d.addresses, u.String())
	}
	if len(d.addresses) == 0 {
		return nil
	}
	t := http.DefaultTransport.(*http.Transport).Clone()
	t.Proxy = nil
	if loopbackOnly {
		// DSM's certificate is for its public name, never for 127.0.0.1, and
		// what is sent there doesn't leave the NAS.
		t.TLSClientConfig = &tls.Config{InsecureSkipVerify: true}
	}
	d.http.Transport = t
	return d
}

func isLoopback(host string) bool {
	if host == "localhost" {
		return true
	}
	ip := net.ParseIP(host)
	return ip != nil && ip.IsLoopback()
}

type dsmAnswer struct {
	Success bool            `json:"success"`
	Data    json.RawMessage `json:"data"`
	Error   struct {
		Code   int             `json:"code"`
		Errors json.RawMessage `json:"errors"`
	} `json:"error"`
}

func (d *dsmClient) call(ctx context.Context, address string, form url.Values) (*dsmAnswer, error) {
	// Always in the body, so that no password ends up in a log of addresses.
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, address, strings.NewReader(form.Encode()))
	if err != nil {
		return nil, err
	}
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	res, err := d.http.Do(req)
	if err != nil {
		return nil, err
	}
	defer res.Body.Close()
	if res.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("DSM answered %d", res.StatusCode)
	}
	var out dsmAnswer
	if err := json.NewDecoder(io.LimitReader(res.Body, 1<<20)).Decode(&out); err != nil {
		return nil, fmt.Errorf("not DSM's login API: %w", err)
	}
	return &out, nil
}

// find asks each address where the login API is, before any password is sent.
func (d *dsmClient) find(ctx context.Context) (string, error) {
	var last error
	for _, a := range d.addresses {
		out, err := d.call(ctx, a+"/webapi/query.cgi", url.Values{
			"api": {"SYNO.API.Info"}, "version": {"1"}, "method": {"query"}, "query": {"SYNO.API.Auth"},
		})
		if err != nil {
			last = err
			continue
		}
		var apis map[string]struct {
			Path       string `json:"path"`
			MaxVersion int    `json:"maxVersion"`
		}
		_ = json.Unmarshal(out.Data, &apis)
		auth := apis["SYNO.API.Auth"]
		if auth.MaxVersion < 6 || auth.Path == "" || strings.ContainsAny(auth.Path, ":?#") || strings.Contains(auth.Path, "..") {
			last = errors.New("DSM's login API is missing or too old")
			continue
		}
		return a + "/webapi/" + strings.TrimLeft(auth.Path, "/"), nil
	}
	return "", last
}

// check asks DSM whether these are a DSM user's credentials. code may be empty.
func (d *dsmClient) check(ctx context.Context, username, password, code string) error {
	address, err := d.find(ctx)
	if err != nil {
		return err
	}
	form := url.Values{
		"api": {"SYNO.API.Auth"}, "version": {"6"}, "method": {"login"},
		"account": {username}, "passwd": {password}, "format": {"sid"},
	}
	if code != "" {
		form.Set("otp_code", code)
	}
	out, err := d.call(ctx, address, form)
	if err != nil {
		return err
	}
	if out.Success {
		var session struct {
			SID string `json:"sid"`
		}
		_ = json.Unmarshal(out.Data, &session)
		if session.SID == "" {
			return errors.New("DSM said yes without a session")
		}
		// Hearth has its own sign-in from here on; don't leave DSM's open.
		_, _ = d.call(ctx, address, url.Values{
			"api": {"SYNO.API.Auth"}, "version": {"6"}, "method": {"logout"}, "_sid": {session.SID},
		})
		return nil
	}
	switch out.Error.Code {
	case 400:
		return errDSMWrong
	case 401:
		return dsmRefusal{"This DSM account is turned off."}
	case 402:
		return dsmRefusal{"This DSM account isn't allowed to sign in to DSM. Whoever runs the NAS can allow it in Control Panel, under Application Privileges."}
	case 403:
		if approvalOnly(out.Error.Errors) {
			return errDSMApproval
		}
		return errDSMCode
	case 404:
		return errDSMBadCode
	case 406:
		return dsmRefusal{"DSM requires 2-factor sign-in for this account, and it isn't set up yet. Sign in to DSM once to set it up."}
	case 407:
		return dsmRefusal{"DSM has blocked sign-ins from Hearth after too many wrong tries. Whoever runs the NAS can lift it in Control Panel, Security, Protection."}
	case 408, 409, 410:
		return dsmRefusal{"This DSM password has expired. Sign in to DSM to choose a new one, then come back."}
	}
	return fmt.Errorf("DSM refused with code %d", out.Error.Code)
}

// approvalOnly reads which second steps DSM offers, which it lists next to
// error 403. Synology doesn't document the list, so only a clear answer
// counts: with no list, or one that can't be read, Hearth asks for a code.
func approvalOnly(raw json.RawMessage) bool {
	var offered struct {
		Types []struct {
			Type string `json:"type"`
		} `json:"types"`
	}
	if json.Unmarshal(raw, &offered) != nil || len(offered.Types) == 0 {
		return false
	}
	for _, t := range offered.Types {
		if t.Type != "authenticator" {
			return false
		}
	}
	return true
}

// dsmName is how Hearth keeps a DSM username: DSM ignores upper and lower case.
func dsmName(username string) (string, bool) {
	name := strings.ToLower(strings.TrimSpace(username))
	if name == "" || len(name) > 256 || strings.ContainsFunc(name, unicode.IsControl) {
		return "", false
	}
	return name, true
}

// DSM sees every try as coming from the NAS itself, and blocks an address
// after a number of wrong ones (10 in 5 minutes, unless changed). Hearth stops
// well before that, for everybody together, so that nobody can get the NAS to
// block itself; and slows down guessing at one account.
type dsmGuard struct {
	mu        sync.Mutex
	all, each *tries
}

func newDSMGuard() *dsmGuard {
	return &dsmGuard{
		all:  &tries{max: 5, window: 5 * time.Minute, failures: map[string][]time.Time{}},
		each: &tries{max: 10, window: time.Hour, failures: map[string][]time.Time{}},
	}
}

// begin counts a try as a wrong one until it turns out not to be, so that many
// at the same moment can't slip through. ok is false when there were too many.
func (g *dsmGuard) begin(name string) (notWrong func(), ok bool) {
	g.mu.Lock()
	defer g.mu.Unlock()
	if !g.all.allowed("") || !g.each.allowed(name) {
		return nil, false
	}
	g.all.failed("")
	g.each.failed(name)
	return func() {
		g.all.forgive("")
		g.each.forgive(name)
	}, true
}

// forgive takes back the last failure.
func (t *tries) forgive(who string) {
	t.mu.Lock()
	defer t.mu.Unlock()
	if n := len(t.failures[who]); n > 1 {
		t.failures[who] = t.failures[who][:n-1]
	} else {
		delete(t.failures, who)
	}
}

// dsmTickets remember, for ten minutes, that someone proved a DSM account is
// theirs, while they say which Hearth account goes with it. (A 2-factor code
// works only once, so they can't be asked to prove it again.)
type dsmTickets struct {
	mu   sync.Mutex
	open map[string]dsmTicket
}

type dsmTicket struct {
	name  string
	until time.Time
}

func (t *dsmTickets) issue(name string) string {
	b := make([]byte, 32)
	_, _ = rand.Read(b)
	id := hex.EncodeToString(b)
	t.mu.Lock()
	defer t.mu.Unlock()
	for k, v := range t.open {
		if time.Now().After(v.until) {
			delete(t.open, k)
		}
	}
	t.open[id] = dsmTicket{name, time.Now().Add(10 * time.Minute)}
	return id
}

func (t *dsmTickets) look(id string) (string, bool) {
	t.mu.Lock()
	defer t.mu.Unlock()
	v, ok := t.open[id]
	return v.name, ok && time.Now().Before(v.until)
}

func (t *dsmTickets) used(id string) {
	t.mu.Lock()
	defer t.mu.Unlock()
	delete(t.open, id)
}

type dsmSignIn struct {
	client   *dsmClient
	guard    *dsmGuard
	tickets  *dsmTickets
	settings *settingsState
}

// registerDSM adds the routes for signing in with DSM, and what the app has to
// know about them. With no DSM, the routes say so.
func registerDSM(app core.App, cfg Config, settings *settingsState) *dsmSignIn {
	app.OnRecordCreateRequest("users").BindFunc(func(e *core.RecordRequestEvent) error {
		if e.Record.Email() == "" && !e.HasSuperuserAuth() {
			return e.BadRequestError("Enter your email address.", nil)
		}
		return e.Next()
	})
	return &dsmSignIn{client: newDSM(cfg.DSM), guard: newDSMGuard(), tickets: &dsmTickets{open: map[string]dsmTicket{}}, settings: settings}
}

func (s *dsmSignIn) register(g, auth *router.RouterGroup[*core.RequestEvent]) {
	g.POST("/dsm/sign-in", s.signIn)
	g.POST("/dsm/create", s.create)
	auth.GET("/dsm", s.status)
	auth.POST("/dsm/link", s.link)
	auth.POST("/dsm/unlink", s.unlink)
}

// config is what /config says about it: whether to offer DSM, and DSM's https
// port, where a browser on a plain http address can go instead.
func (s *dsmSignIn) config(out map[string]any) {
	out["dsmSignIn"] = s.client != nil
	if s.client == nil {
		return
	}
	for _, a := range s.client.addresses {
		if u, err := url.Parse(a); err == nil && u.Scheme == "https" && u.Port() != "" {
			out["dsmHttpsPort"] = u.Port()
		}
	}
}

type dsmBody struct {
	Username string `json:"username"`
	Password string `json:"password"`
	Code     string `json:"code"`
	Ticket   string `json:"ticket"`
}

// overHTTPS is false when the request surely crossed the network unencrypted:
// straight to Hearth's own port, which only speaks http. Through DSM's web
// server it comes from the NAS itself, and the apps check their own address.
func overHTTPS(e *core.RequestEvent) bool {
	return isLoopback(e.RemoteIP()) || strings.EqualFold(e.Request.Header.Get("X-Forwarded-Proto"), "https")
}

// prove checks the credentials in body with DSM. When it returns done, the
// answer has been written already (a code is needed, or something is wrong).
func (s *dsmSignIn) prove(e *core.RequestEvent, body dsmBody) (name string, done bool, err error) {
	if s.client == nil {
		return "", true, e.BadRequestError("This Hearth doesn't run on a Synology NAS, so there's no DSM to sign in with.", nil)
	}
	if !overHTTPS(e) {
		return "", true, e.BadRequestError("Your DSM password should only travel encrypted. Open Hearth at an https address to sign in with DSM.", nil)
	}
	name, ok := dsmName(body.Username)
	if !ok || body.Password == "" || len(body.Password) > 1024 || len(body.Code) > 32 {
		return "", true, e.BadRequestError("Enter your DSM username and password.", nil)
	}
	notWrong, ok := s.guard.begin(name)
	if !ok {
		return "", true, e.TooManyRequestsError("Too many wrong tries. Wait a few minutes and try again.", nil)
	}
	code := strings.Join(strings.Fields(body.Code), "")
	err = s.client.check(e.Request.Context(), strings.TrimSpace(body.Username), body.Password, code)
	var refusal dsmRefusal
	switch {
	case err == nil:
		notWrong()
		return name, false, nil
	case errors.Is(err, errDSMWrong):
		return "", true, e.BadRequestError("DSM doesn't accept that username and password.", nil)
	case errors.Is(err, errDSMBadCode):
		return "", true, e.BadRequestError("DSM doesn't accept that code. Wait for the next one and try again.", nil)
	case errors.Is(err, errDSMCode):
		notWrong()
		return "", true, e.JSON(http.StatusOK, map[string]any{"needsCode": true})
	case errors.Is(err, errDSMApproval):
		notWrong()
		return "", true, e.BadRequestError("DSM offers only approval on your phone for this account, and other apps can't use that. "+
			"In DSM, open Personal, Security, 2-Factor Authentication and add a verification code (OTP) next to it.", nil)
	case errors.As(err, &refusal):
		return "", true, e.BadRequestError(refusal.message, nil)
	}
	notWrong()
	e.App.Logger().Warn("Signing in with DSM failed", "error", err)
	return "", true, e.Error(http.StatusBadGateway, "Hearth couldn't reach DSM on the NAS. Try again, or sign in with your email.", nil)
}

func (s *dsmSignIn) owner(app core.App, name string) *core.Record {
	r, err := app.FindFirstRecordByData("users", "dsm_account", name)
	if err != nil {
		return nil
	}
	return r
}

// signIn answers with a session, with needsCode, or, the first time a DSM
// account is used, with a ticket for connecting it to a Hearth account.
func (s *dsmSignIn) signIn(e *core.RequestEvent) error {
	var body dsmBody
	if err := e.BindBody(&body); err != nil {
		return e.BadRequestError("Invalid body.", err)
	}
	name, done, err := s.prove(e, body)
	if done || err != nil {
		return err
	}
	if user := s.owner(e.App, name); user != nil {
		return apis.RecordAuthResponse(e, user, "", nil)
	}
	return e.JSON(http.StatusOK, map[string]any{
		"ticket": s.tickets.issue(name), "username": strings.TrimSpace(body.Username), "signupEnabled": s.settings.signupOpen(e.App),
	})
}

// create makes a Hearth account for a DSM account that has none.
func (s *dsmSignIn) create(e *core.RequestEvent) error {
	var body struct {
		Ticket string `json:"ticket"`
		Name   string `json:"name"`
	}
	if err := e.BindBody(&body); err != nil {
		return e.BadRequestError("Invalid body.", err)
	}
	display := strings.TrimSpace(body.Name)
	if display == "" {
		return e.BadRequestError("Enter your name.", nil)
	}
	name, ok := s.tickets.look(body.Ticket)
	if !ok {
		return e.BadRequestError("That took too long. Sign in with DSM again.", nil)
	}
	if !s.settings.signupOpen(e.App) {
		return e.ForbiddenError("Sign-ups are turned off on this server. Ask the owner to create your account.", nil)
	}
	users, err := e.App.FindCollectionByNameOrId("users")
	if err != nil {
		return err
	}
	user := core.NewRecord(users)
	user.Set("name", display)
	user.Set("dsm_account", name)
	user.SetRandomPassword() // nobody knows it: DSM is the way in
	if err := e.App.Save(user); err != nil {
		return e.BadRequestError("Couldn't create the account.", err)
	}
	s.tickets.used(body.Ticket)
	return apis.RecordAuthResponse(e, user, "", nil)
}

func (s *dsmSignIn) status(e *core.RequestEvent) error {
	return e.JSON(http.StatusOK, map[string]any{
		"username": e.Auth.GetString("dsm_account"),
		// Without an email there would be no way back in.
		"canUnlink": e.Auth.GetString("dsm_account") != "" && e.Auth.Email() != "",
	})
}

// link connects a DSM account to the signed-in Hearth account, with a ticket
// from signIn or with the credentials themselves.
func (s *dsmSignIn) link(e *core.RequestEvent) error {
	var body dsmBody
	if err := e.BindBody(&body); err != nil {
		return e.BadRequestError("Invalid body.", err)
	}
	var name string
	if body.Ticket != "" {
		n, ok := s.tickets.look(body.Ticket)
		if !ok {
			return e.BadRequestError("That took too long. Sign in with DSM again.", nil)
		}
		name = n
	} else {
		n, done, err := s.prove(e, body)
		if done || err != nil {
			return err
		}
		name = n
	}
	err := e.App.RunInTransaction(func(tx core.App) error {
		if other := s.owner(tx, name); other != nil && other.Id != e.Auth.Id {
			// Both are proven to be theirs. One made by accident, not in a
			// household yet, gives way; one in use doesn't.
			if other.GetString("household") != "" {
				return e.BadRequestError("That DSM account is already connected to another Hearth account ("+nameOf(other)+"). Disconnect it there first.", nil)
			}
			other.Set("dsm_account", "")
			if err := tx.Save(other); err != nil {
				return err
			}
		}
		user, err := tx.FindRecordById("users", e.Auth.Id)
		if err != nil {
			return err
		}
		user.Set("dsm_account", name)
		return tx.Save(user)
	})
	if err != nil {
		var api *router.ApiError
		if errors.As(err, &api) {
			return api
		}
		return e.InternalServerError("Couldn't connect the DSM account.", err)
	}
	s.tickets.used(body.Ticket)
	return e.JSON(http.StatusOK, map[string]any{"username": name})
}

func (s *dsmSignIn) unlink(e *core.RequestEvent) error {
	user, err := e.App.FindRecordById("users", e.Auth.Id)
	if err != nil {
		return err
	}
	if user.Email() == "" {
		return e.BadRequestError("This account has no email and password, so DSM is the only way in.", nil)
	}
	user.Set("dsm_account", "")
	if err := e.App.Save(user); err != nil {
		return e.InternalServerError("Couldn't disconnect the DSM account.", err)
	}
	return e.NoContent(http.StatusNoContent)
}

func dsmFromEnv() string { return strings.TrimSpace(os.Getenv("HEARTH_DSM_URL")) }
