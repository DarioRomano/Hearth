package hearth

import (
	"io"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"
	"time"
)

func (c *client) news(query string) ([]map[string]any, string) {
	c.t.Helper()
	r := c.must(200, "GET", "/api/hearth/news"+query, nil)
	out := []map[string]any{}
	for _, n := range r["news"].([]any) {
		out = append(out, n.(map[string]any))
	}
	return out, r["cursor"].(string)
}

func after(cursor string) string { return "?after=" + url.QueryEscape(cursor) }

// Two households on one server: each phone gets its own household's news and
// never the other's, whatever it asks for.
func TestNewsStaysInTheHousehold(t *testing.T) {
	app, srv := serverWithApp(t, nil, Config{AllowSignup: true})
	alice, bob, mallory := signUp(t, srv.URL, "Alice"), signUp(t, srv.URL, "Bob"), signUp(t, srv.URL, "Mallory")
	alice.must(400, "GET", "/api/hearth/news", nil) // no household yet
	house := alice.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Home"})
	bob.must(200, "POST", "/api/hearth/join", map[string]any{"code": house["invite_code"]})
	mallory.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Elsewhere"})
	(&client{t: t, base: srv.URL}).must(401, "GET", "/api/hearth/news", nil)

	// Nobody listens yet.
	r := bob.must(200, "POST", "/api/hearth/at-shop", map[string]any{})
	if r["sent"] != false || !strings.Contains(r["why"].(string), "Android app") {
		t.Errorf("at the shop with nobody listening: %v", r)
	}

	// A phone that starts listening isn't told what came before.
	got, aliceAt := alice.news("")
	if len(got) != 0 {
		t.Errorf("old news on the first look: %v", got)
	}
	_, bobAt := bob.news("")
	_, malloryAt := mallory.news("")

	if r := bob.must(200, "POST", "/api/hearth/at-shop", map[string]any{}); r["sent"] != true {
		t.Errorf("at the shop: %v", r)
	}
	bob.must(200, "POST", "/api/hearth/pantry/flag", map[string]any{"name": "Crème fraîche"})

	got, next := alice.news(after(aliceAt))
	if len(got) != 2 || got[0]["title"] != "Bob is at the shop" || got[0]["kind"] != "shop" ||
		got[1]["title"] != "Crème fraîche ran out" || got[1]["open"] != "pantry" {
		t.Fatalf("Alice's news: %v", got)
	}
	if again, _ := alice.news(after(next)); len(again) != 0 {
		t.Errorf("told twice: %v", again)
	}
	// Bob did it, so he isn't told.
	if got, _ := bob.news(after(bobAt)); len(got) != 0 {
		t.Errorf("Bob's own news: %v", got)
	}
	// Another household gets nothing, with its own cursor, Alice's, or a made-up one.
	hid := house["id"].(string)
	for _, c := range []string{malloryAt, aliceAt, hid + ":0", ":0", "nonsense"} {
		if got, next := mallory.news(after(c)); len(got) != 0 || strings.HasPrefix(next, hid) {
			t.Errorf("Mallory with %q: %v, %s", c, got, next)
		}
	}
	// Nor through PocketBase's own API.
	for _, col := range []string{"news", "news_phones"} {
		if code, r := mallory.do("GET", "/api/collections/"+col+"/records", nil); code == 200 {
			t.Errorf("%s can be read: %v", col, r)
		}
	}

	// Leaving ends it; joining another household starts afresh there.
	bob.must(204, "POST", "/api/hearth/leave", nil)
	bob.must(400, "GET", "/api/hearth/news"+after(bobAt), nil)
	bob.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Bob's"})
	if got, _ := bob.news(after(bobAt)); len(got) != 0 {
		t.Errorf("after moving out: %v", got)
	}

	// Old news is dropped, and numbers keep growing past what was cleared.
	clearOldNews(app, time.Now().AddDate(0, 0, 2))
	if n, _ := lastNews(app, hid); n != 0 {
		t.Errorf("not cleared, last %d", n)
	}
	sendNews(app, hid, News{Title: "Tomorrow: Bins out", Tags: "calendar", Keep: time.Hour})
	sendNews(app, hid, News{Title: "Over already", Tags: "shopping_cart", Keep: -time.Hour})
	if got, _ := alice.news(after(next)); len(got) != 1 || got[0]["title"] != "Tomorrow: Bins out" {
		t.Errorf("after clearing: %v", got)
	}

	// Alice turns it off: nobody is listening for Carol's sake.
	if !phonesListening(app, hid, "someone else") {
		t.Error("Alice's phone listens")
	}
	alice.must(204, "POST", "/api/hearth/news/off", nil)
	if phonesListening(app, hid, "someone else") {
		t.Error("Alice's phone was turned off")
	}
}

// An open request is answered the moment there's news, is kept alive until
// then, and isn't woken for another household's.
func TestNewsWhileWaiting(t *testing.T) {
	old := newsBeat
	newsBeat = 50 * time.Millisecond
	defer func() { newsBeat = old }()
	app, srv := serverWithApp(t, nil, Config{AllowSignup: true})
	alice, mallory := signUp(t, srv.URL, "Alice"), signUp(t, srv.URL, "Mallory")
	house := alice.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Home"})
	other := mallory.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Elsewhere"})
	_, at := alice.news("")

	start := time.Now()
	if got, next := alice.news(after(at) + "&wait=1"); len(got) != 0 || next != at || time.Since(start) < 900*time.Millisecond {
		t.Errorf("quiet wait: %v, %s after %s", got, next, time.Since(start))
	}

	req, _ := http.NewRequest("GET", srv.URL+BasePath+"/api/hearth/news"+after(at)+"&wait=30", nil)
	req.Header.Set("Authorization", alice.token)
	start = time.Now()
	res, err := http.DefaultClient.Do(req) // returns with the first beat
	if err != nil {
		t.Fatal(err)
	}
	defer res.Body.Close()
	if res.Header.Get("X-Accel-Buffering") != "no" {
		t.Error("nginx would hold the answer back")
	}
	beats := make([]byte, 3)
	if _, err := io.ReadFull(res.Body, beats); err != nil || string(beats) != "   " {
		t.Fatalf("beats %q, %v", beats, err)
	}
	sendNews(app, other["id"].(string), News{Title: "Not for Alice"})
	time.Sleep(200 * time.Millisecond)
	sendNews(app, house["id"].(string), News{Title: "For Alice"})
	rest, err := io.ReadAll(res.Body)
	if err != nil || !strings.Contains(string(rest), "For Alice") || strings.Contains(string(rest), "Not for") {
		t.Errorf("answer %q, %v", rest, err)
	}
	if took := time.Since(start); took > 10*time.Second {
		t.Errorf("answered after %s", took)
	}
}

// One ntfy topic can't keep households apart, so only the first one uses it.
func TestNtfyIsTheFirstHouseholdsOnly(t *testing.T) {
	titles := make(chan string, 10)
	ntfy := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { titles <- r.URL.Query().Get("title") }))
	defer ntfy.Close()
	app, srv := serverWithApp(t, nil, Config{AllowSignup: true, NtfyURL: ntfy.URL + "/hearth"})
	alice, mallory := signUp(t, srv.URL, "Alice"), signUp(t, srv.URL, "Mallory")
	first := alice.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Home"})["id"].(string)
	time.Sleep(5 * time.Millisecond) // "created" counts milliseconds
	second := mallory.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Elsewhere"})["id"].(string)
	if sendNews(app, second, News{Title: "Theirs"}) {
		t.Error("the second household's news went somewhere")
	}
	if !sendNews(app, first, News{Title: "Ours"}) {
		t.Error("the first household's news went nowhere")
	}
	select {
	case got := <-titles:
		if got != "Home: Ours" {
			t.Errorf("ntfy got %q", got)
		}
	case <-time.After(5 * time.Second):
		t.Error("ntfy got nothing")
	}
}
