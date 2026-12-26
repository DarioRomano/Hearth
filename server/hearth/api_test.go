package hearth

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"image"
	"image/png"
	"io"
	"mime/multipart"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/pocketbase/pocketbase/apis"
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/tests"
)

type fakeScanner struct {
	gotTags, gotShops []string
	receiptsRead      int
	receipt           *Receipt // what the next photos show, if not the corner shop's
	readPages         func(bookPages) ([]PageRecipe, error)
}

func (f *fakeScanner) Recognize(_ context.Context, img []byte, tags []string) (*RecognizedRecipe, error) {
	f.gotTags = tags
	return &RecognizedRecipe{IsRecipe: true, Title: "Shakshuka", Tags: []string{"Breakfast", "breakfast", "#Vegetarian"},
		Ingredients: []Ingredient{{"6", "eggs"}}, Steps: []string{"Cook."}}, nil
}

func (f *fakeScanner) ReadPages(_ context.Context, pages bookPages, tags []string) ([]PageRecipe, error) {
	if f.readPages == nil {
		return nil, nil
	}
	return f.readPages(pages)
}

func (f *fakeScanner) ReadReceipt(_ context.Context, img []byte, names, shops []string) (*Receipt, error) {
	f.gotTags, f.gotShops = names, shops
	f.receiptsRead++
	if f.receipt != nil {
		r := *f.receipt
		r.Lines = append([]ReceiptLine{}, r.Lines...)
		return &r, nil
	}
	return &Receipt{IsReceipt: true, Shop: "Corner shop", Total: 7.4, Lines: []ReceiptLine{
		{Text: "OATLY BARISTA 1L", Name: "oat milk", Price: 2.15},
		{Text: "BIO BANANEN", Name: "bananas", Price: 1.99},
		{Text: "LAVAZZA CREMA", Name: "coffee", Price: 3.26},
		{Text: "TUETE", Name: "carrier bag", Price: 0},
	}}, nil
}

// server starts Hearth on a fresh, empty database. With a scanner, the
// environment is set up as if an API key were configured.
func server(t *testing.T, scanner recognizer, cfg Config) *httptest.Server {
	t.Helper()
	if scanner != nil && cfg.AnthropicAPIKey == "" {
		cfg.AnthropicAPIKey = "from-env"
	}
	_, srv := serverWithApp(t, func(scanKey) recognizer { return scanner }, cfg)
	return srv
}

// serverWithApp also returns the app, for changing settings as the admin would.
func serverWithApp(t *testing.T, scanners func(scanKey) recognizer, cfg Config) (core.App, *httptest.Server) {
	t.Helper()
	app, err := tests.NewTestAppWithConfig(core.BaseAppConfig{DataDir: t.TempDir()})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(app.Cleanup)
	register(app, cfg, scanners)
	router, err := apis.NewRouter(app)
	if err != nil {
		t.Fatal(err)
	}
	var handler http.Handler
	err = app.OnServe().Trigger(&core.ServeEvent{App: app, Router: router}, func(e *core.ServeEvent) error {
		mux, err := e.Router.BuildMux()
		handler = mux
		return err
	})
	if err != nil {
		t.Fatal(err)
	}
	srv := httptest.NewServer(withBasePath(handler)) // as the server runs it
	t.Cleanup(srv.Close)
	return app, srv
}

type client struct {
	t     *testing.T
	base  string
	token string
	id    string
}

func (c *client) do(method, path string, body any) (int, map[string]any) {
	c.t.Helper()
	var r io.Reader
	contentType := "application/json"
	switch b := body.(type) {
	case nil:
	case *multipart.Writer:
		c.t.Fatal("use upload")
	default:
		raw, _ := json.Marshal(b)
		r = bytes.NewReader(raw)
	}
	req, _ := http.NewRequest(method, c.base+path, r)
	req.Header.Set("Content-Type", contentType)
	if c.token != "" {
		req.Header.Set("Authorization", c.token)
	}
	return c.send(req)
}

func (c *client) send(req *http.Request) (int, map[string]any) {
	res, err := http.DefaultClient.Do(req)
	if err != nil {
		c.t.Fatal(err)
	}
	defer res.Body.Close()
	raw, _ := io.ReadAll(res.Body)
	raw = bytes.TrimSpace(raw)
	out := map[string]any{}
	if len(raw) > 0 && raw[0] == '{' {
		_ = json.Unmarshal(raw, &out)
	}
	return res.StatusCode, out
}

func (c *client) must(want int, method, path string, body any) map[string]any {
	c.t.Helper()
	got, out := c.do(method, path, body)
	if got != want {
		c.t.Fatalf("%s %s: status %d, want %d (%v)", method, path, got, want, out)
	}
	return out
}

// deny checks that a request is refused (PocketBase answers 400 or 404 depending on the rule).
func (c *client) deny(method, path string, body any) {
	c.t.Helper()
	got, out := c.do(method, path, body)
	if got != 400 && got != 403 && got != 404 {
		c.t.Fatalf("%s %s: status %d, want a refusal (%v)", method, path, got, out)
	}
}

func (c *client) items(path string) []map[string]any {
	c.t.Helper()
	out := c.must(200, "GET", path, nil)
	var list []map[string]any
	for _, it := range out["items"].([]any) {
		list = append(list, it.(map[string]any))
	}
	return list
}

func signUp(t *testing.T, base, name string) *client {
	t.Helper()
	c := &client{t: t, base: base}
	email := strings.ToLower(name) + "@example.com"
	c.must(200, "POST", "/api/collections/users/records", map[string]any{
		"email": email, "password": "secret123", "passwordConfirm": "secret123", "name": name,
	})
	out := c.must(200, "POST", "/api/collections/users/auth-with-password", map[string]any{"identity": email, "password": "secret123"})
	c.token = out["token"].(string)
	c.id = out["record"].(map[string]any)["id"].(string)
	return c
}

func TestHouseholdFlow(t *testing.T) {
	scanner := &fakeScanner{}
	srv := server(t, scanner, Config{AllowSignup: true})
	alice := signUp(t, srv.URL, "Alice")
	bob := signUp(t, srv.URL, "Bob")
	mallory := signUp(t, srv.URL, "Mallory")

	house := alice.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Home"})
	hid, code := house["id"].(string), house["invite_code"].(string)
	alice.must(400, "POST", "/api/hearth/household", map[string]any{"name": "Second"})

	// Nobody can put themselves into a household by editing their profile.
	bob.deny("PATCH", "/api/collections/users/records/"+bob.id, map[string]any{"household": hid})
	bob.deny("GET", "/api/collections/households/records/"+hid, nil)
	bob.must(404, "POST", "/api/hearth/join", map[string]any{"code": "WRONG2"})
	bob.must(200, "POST", "/api/hearth/join", map[string]any{"code": strings.ToLower(code)})
	bob.must(200, "GET", "/api/collections/households/records/"+hid, nil)
	// Members see each other's names, outsiders don't.
	if n := len(bob.items("/api/collections/users/records")); n != 2 {
		t.Errorf("bob sees %d users, want 2", n)
	}
	if n := len(mallory.items("/api/collections/users/records")); n != 1 {
		t.Errorf("mallory sees %d users, want 1", n)
	}
	// Members can rename, not set the invite code.
	bob.must(200, "PATCH", "/api/collections/households/records/"+hid, map[string]any{"name": "Our home"})
	bob.deny("PATCH", "/api/collections/households/records/"+hid, map[string]any{"invite_code": "AAAAAA"})

	// Lists: private ones are only visible to their owner.
	private := alice.must(200, "POST", "/api/collections/lists/records", map[string]any{"household": hid, "owner": alice.id, "name": "Gifts", "shared": false})
	shared := alice.must(200, "POST", "/api/collections/lists/records", map[string]any{"household": hid, "owner": alice.id, "name": "Weekly", "shared": true})
	pid, sid := private["id"].(string), shared["id"].(string)
	if lists := bob.items("/api/collections/lists/records"); len(lists) != 1 || lists[0]["id"] != sid {
		t.Errorf("bob sees lists %v, want only the shared one", lists)
	}
	bob.deny("GET", "/api/collections/lists/records/"+pid, nil)
	bob.deny("POST", "/api/collections/items/records", map[string]any{"list": pid, "name": "x"})
	bob.must(200, "POST", "/api/collections/items/records", map[string]any{"list": sid, "name": "Onion", "quantity": "1", "added_by": bob.id})
	bob.deny("PATCH", "/api/collections/lists/records/"+sid, map[string]any{"shared": false})
	bob.deny("PATCH", "/api/collections/lists/records/"+sid, map[string]any{"owner": bob.id})
	bob.must(200, "PATCH", "/api/collections/lists/records/"+sid, map[string]any{"name": "Weekly shop"})
	bob.deny("POST", "/api/collections/lists/records", map[string]any{"household": hid, "owner": alice.id, "name": "Fake"})
	alice.must(200, "PATCH", "/api/collections/lists/records/"+pid, map[string]any{"shared": true})

	// Adding recipe ingredients merges with what's on the list.
	bob.must(204, "POST", "/api/hearth/lists/"+sid+"/add", map[string]any{
		"recipeTitle": "Soup", "ingredients": []map[string]string{{"quantity": "2", "name": "onions"}, {"quantity": "", "name": "salt"}},
	})
	items := bob.items("/api/collections/items/records?filter=" + urlq(`list="`+sid+`"`) + "&sort=created")
	if len(items) != 2 || items[0]["quantity"] != "1 + 2" || items[0]["recipe_title"] != "Soup" || items[1]["name"] != "salt" {
		t.Errorf("merged items = %v", items)
	}
	mallory.must(400, "POST", "/api/hearth/lists/"+sid+"/add", map[string]any{"ingredients": []any{}})

	// Ran out.
	flagged := bob.must(200, "POST", "/api/hearth/pantry/flag", map[string]any{"name": "Eggs"})
	alice.must(200, "POST", "/api/hearth/pantry/flag", map[string]any{"name": "egg"})
	pantry := alice.items("/api/collections/pantry/records")
	if len(pantry) != 1 || pantry[0]["out_of_stock"] != true || pantry[0]["flagged_by"] != alice.id {
		t.Errorf("pantry = %v", pantry)
	}
	alice.must(204, "POST", "/api/hearth/pantry/bought", map[string]any{"name": "milk"})
	alice.must(200, "POST", "/api/hearth/pantry/bought", map[string]any{"name": "eggs"})
	if p := alice.must(200, "GET", "/api/collections/pantry/records/"+flagged["id"].(string), nil); p["out_of_stock"] != false {
		t.Errorf("eggs still out of stock: %v", p)
	}
	mallory.deny("GET", "/api/collections/pantry/records/"+flagged["id"].(string), nil)
	staple := bob.must(200, "POST", "/api/hearth/pantry/staple", map[string]any{"name": "Rice"})
	if again := alice.must(200, "POST", "/api/hearth/pantry/staple", map[string]any{"name": "rice"}); again["id"] != staple["id"] || again["out_of_stock"] != false {
		t.Errorf("staple added twice or flagged: %v %v", staple, again)
	}

	// Recipes are household-wide; outsiders can't add to or move them.
	recipe := alice.must(200, "POST", "/api/collections/recipes/records", map[string]any{
		"household": hid, "title": "Dal", "tags": []string{"dinner", "indian"}, "ingredients": []any{}, "steps": []any{},
	})
	mallory.deny("POST", "/api/collections/recipes/records", map[string]any{"household": hid, "title": "Spam"})
	otherHouse := mallory.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Elsewhere"})
	bob.deny("PATCH", "/api/collections/recipes/records/"+recipe["id"].(string), map[string]any{"household": otherHouse["id"]})
	if n := len(mallory.items("/api/collections/recipes/records")); n != 0 {
		t.Errorf("mallory sees %d recipes", n)
	}

	// Scanning goes through the server's recognizer, with the household's tags.
	out := upload(t, bob, "/api/hearth/scan")
	if out["title"] != "Shakshuka" || len(out["tags"].([]any)) != 2 {
		t.Errorf("scan = %v", out)
	}
	if strings.Join(scanner.gotTags, ",") != "dinner,indian" {
		t.Errorf("known tags = %v", scanner.gotTags)
	}

	// Leaving.
	bob.must(204, "POST", "/api/hearth/leave", nil)
	bob.deny("GET", "/api/collections/households/records/"+hid, nil)
	if n := len(bob.items("/api/collections/lists/records")); n != 0 {
		t.Errorf("bob still sees %d lists after leaving", n)
	}
}

func TestScanDisabledAndSignupOff(t *testing.T) {
	srv := server(t, nil, Config{AllowSignup: true})
	alice := signUp(t, srv.URL, "Alice")
	alice.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Home"})
	if got, _ := uploadStatus(t, alice, "/api/hearth/scan"); got != http.StatusServiceUnavailable {
		t.Errorf("scan without key: %d", got)
	}
	cfg := (&client{t: t, base: srv.URL}).must(200, "GET", "/api/hearth/config", nil)
	if cfg["scanEnabled"] != false {
		t.Errorf("config = %v", cfg)
	}

	closed := server(t, nil, Config{AllowSignup: false})
	(&client{t: t, base: closed.URL}).must(403, "POST", "/api/collections/users/records", map[string]any{
		"email": "x@example.com", "password": "secret123", "passwordConfirm": "secret123",
	})
}

// The owner can change settings on the admin page; they win over the environment.
func TestSettingsCollection(t *testing.T) {
	var got scanKey
	app, srv := serverWithApp(t, func(k scanKey) recognizer { got = k; return &fakeScanner{} }, Config{AllowSignup: true})
	anon := &client{t: t, base: srv.URL}
	if cfg := anon.must(200, "GET", "/api/hearth/config", nil); cfg["scanEnabled"] != false || cfg["signupEnabled"] != true {
		t.Fatalf("defaults: %v", cfg)
	}
	alice := signUp(t, srv.URL, "Alice")
	// Members can't read or change server settings.
	alice.deny("GET", "/api/collections/settings/records", nil)

	rec, err := app.FindFirstRecordByFilter("settings", "id != ''")
	if err != nil {
		t.Fatal(err)
	}
	alice.deny("PATCH", "/api/collections/settings/records/"+rec.Id, map[string]any{"signup_closed": true})
	rec.Set("anthropic_api_key", " sk-test ")
	rec.Set("signup_closed", true)
	if err := app.Save(rec); err != nil {
		t.Fatal(err)
	}
	if cfg := anon.must(200, "GET", "/api/hearth/config", nil); cfg["scanEnabled"] != true || cfg["scanWith"] != "Claude" || cfg["signupEnabled"] != false {
		t.Errorf("after settings: %v", cfg)
	}
	if got != (scanKey{Service: scanClaude, Key: "sk-test"}) {
		t.Errorf("scanner built with %+v", got)
	}
	anon.must(403, "POST", "/api/collections/users/records", map[string]any{
		"email": "y@example.com", "password": "secret123", "passwordConfirm": "secret123",
	})

	// A Gemini key too: Claude still reads, until the owner picks Gemini.
	rec.Set("gemini_api_key", "AIza-test")
	if err := app.Save(rec); err != nil {
		t.Fatal(err)
	}
	if cfg := anon.must(200, "GET", "/api/hearth/config", nil); cfg["scanWith"] != "Claude" {
		t.Errorf("both keys: %v", cfg)
	}
	rec.Set("scan_with", "gemini")
	if err := app.Save(rec); err != nil {
		t.Fatal(err)
	}
	if cfg := anon.must(200, "GET", "/api/hearth/config", nil); cfg["scanWith"] != "Gemini" {
		t.Errorf("gemini chosen: %v", cfg)
	}
	if got.Service != scanGemini || got.Key != "AIza-test" {
		t.Errorf("scanner built with %+v", got)
	}
	// Only a Gemini key: Gemini, whatever scan_with says.
	rec.Set("anthropic_api_key", "")
	rec.Set("scan_with", "claude")
	if err := app.Save(rec); err != nil {
		t.Fatal(err)
	}
	if cfg := anon.must(200, "GET", "/api/hearth/config", nil); cfg["scanWith"] != "Gemini" {
		t.Errorf("gemini only: %v", cfg)
	}
}

// A Gemini key in the environment is enough on its own.
func TestGeminiFromEnvironment(t *testing.T) {
	var got scanKey
	_, srv := serverWithApp(t, func(k scanKey) recognizer { got = k; return &fakeScanner{} },
		Config{AllowSignup: true, GeminiAPIKey: "AIza-env", GeminiModel: "gemini-test"})
	cfg := (&client{t: t, base: srv.URL}).must(200, "GET", "/api/hearth/config", nil)
	if cfg["scanEnabled"] != true || cfg["scanWith"] != "Gemini" {
		t.Errorf("config: %v", cfg)
	}
	if got != (scanKey{Service: scanGemini, Key: "AIza-env", Model: "gemini-test"}) {
		t.Errorf("scanner built with %+v", got)
	}
}

func urlq(s string) string { return strings.NewReplacer(`"`, "%22", " ", "%20", "=", "%3D").Replace(s) }

func uploadStatus(t *testing.T, c *client, path string) (int, map[string]any) {
	var buf bytes.Buffer
	w := multipart.NewWriter(&buf)
	part, _ := w.CreateFormFile("photo", "recipe.png")
	_ = png.Encode(part, image.NewRGBA(image.Rect(0, 0, 2000, 1000)))
	w.Close()
	req, _ := http.NewRequest("POST", c.base+path, &buf)
	req.Header.Set("Content-Type", w.FormDataContentType())
	req.Header.Set("Authorization", c.token)
	return c.send(req)
}

func upload(t *testing.T, c *client, path string) map[string]any {
	t.Helper()
	got, out := uploadStatus(t, c, path)
	if got != 200 {
		t.Fatalf("upload: %d %v", got, out)
	}
	return out
}

// Behind DSM's web server Hearth is reached under /hearth/ (see basepath.go).
func TestBasePath(t *testing.T) {
	srv := server(t, nil, Config{AllowSignup: true})
	anon := &client{t: t, base: srv.URL + "/hearth"}
	if cfg := anon.must(200, "GET", "/api/hearth/config", nil); cfg["signupEnabled"] != true {
		t.Errorf("config under /hearth: %v", cfg)
	}
	alice := signUp(t, srv.URL+"/hearth", "Alice")
	alice.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Maple Street"})

	noFollow := &http.Client{CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
	res, err := noFollow.Get(srv.URL + "/hearth")
	if err != nil {
		t.Fatal(err)
	}
	res.Body.Close()
	if res.StatusCode != http.StatusMovedPermanently || res.Header.Get("Location") != "/hearth/" {
		t.Errorf("/hearth: %d %s", res.StatusCode, res.Header.Get("Location"))
	}
	// Live updates aren't held back by the proxy.
	req, _ := http.NewRequest("GET", srv.URL+"/hearth/api/realtime", nil)
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
	defer cancel()
	res, err = http.DefaultClient.Do(req.WithContext(ctx))
	if err != nil {
		t.Fatal(err)
	}
	res.Body.Close()
	if res.Header.Get("X-Accel-Buffering") != "no" {
		t.Errorf("realtime headers: %v", res.Header)
	}
}

// Invite codes can't be guessed: after ten wrong ones an account has to wait.
func TestInviteCodesCannotBeGuessed(t *testing.T) {
	srv := server(t, nil, Config{AllowSignup: true})
	alice := signUp(t, srv.URL, "Alice")
	house := alice.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Home"})
	eve := signUp(t, srv.URL, "Eve")
	for i := 0; i < 10; i++ {
		eve.must(404, "POST", "/api/hearth/join", map[string]any{"code": fmt.Sprintf("WRONG%d", i)})
	}
	// Even the right code waits now.
	eve.must(429, "POST", "/api/hearth/join", map[string]any{"code": house["invite_code"]})
	// Others are not held up.
	bob := signUp(t, srv.URL, "Bob")
	bob.must(200, "POST", "/api/hearth/join", map[string]any{"code": house["invite_code"]})
}

// getJSON decodes a GET's answer into v.
func (c *client) getJSON(path string, v any) {
	c.t.Helper()
	req, _ := http.NewRequest("GET", c.base+path, nil)
	req.Header.Set("Authorization", c.token)
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		c.t.Fatal(err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		b, _ := io.ReadAll(resp.Body)
		c.t.Fatalf("GET %s: %d %s", path, resp.StatusCode, b)
	}
	if err := json.NewDecoder(resp.Body).Decode(v); err != nil {
		c.t.Fatal(err)
	}
}
