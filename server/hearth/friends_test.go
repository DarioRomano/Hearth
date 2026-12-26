package hearth

import (
	"bytes"
	"encoding/json"
	"image"
	"image/png"
	"io"
	"mime/multipart"
	"net/http"
	"strings"
	"testing"
	"time"

	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/tools/types"
)

// friendList reads GET /friends, which answers with an array.
func friendList(c *client) []Friend {
	c.t.Helper()
	req, _ := http.NewRequest("GET", c.base+"/api/hearth/friends", nil)
	req.Header.Set("Authorization", c.token)
	res, err := http.DefaultClient.Do(req)
	if err != nil {
		c.t.Fatal(err)
	}
	defer res.Body.Close()
	var out []Friend
	if err := json.NewDecoder(res.Body).Decode(&out); err != nil || res.StatusCode != 200 {
		c.t.Fatalf("friends: %d %v", res.StatusCode, err)
	}
	return out
}

func newHousehold(c *client, name string) string {
	return c.must(200, "POST", "/api/hearth/household", map[string]any{"name": name})["id"].(string)
}

func connect(one, other *client) {
	one.t.Helper()
	code := one.must(200, "POST", "/api/hearth/friends/code", nil)["code"].(string)
	other.must(200, "POST", "/api/hearth/friends/connect", map[string]any{"code": code})
}

func recipeWithPhoto(t *testing.T, c *client, hid string) (id string, photo []byte) {
	t.Helper()
	var img, body bytes.Buffer
	_ = png.Encode(&img, image.NewGray(image.Rect(0, 0, 8, 8)))
	w := multipart.NewWriter(&body)
	for k, v := range map[string]string{
		"household": hid, "created_by": c.id, "title": "Nonna's lasagne", "servings": "6", "health": "treat",
		"ingredients": `[{"quantity":"500 g","name":"mince"}]`, "steps": `["Layer.","Bake."]`, "tags": `["dinner"]`,
	} {
		_ = w.WriteField(k, v)
	}
	part, _ := w.CreateFormFile("photo", "lasagne.png")
	_, _ = part.Write(img.Bytes())
	_ = w.Close()
	req, _ := http.NewRequest("POST", c.base+"/api/collections/recipes/records", &body)
	req.Header.Set("Content-Type", w.FormDataContentType())
	req.Header.Set("Authorization", c.token)
	status, out := c.send(req)
	if status != 200 {
		t.Fatalf("recipe with photo: %d %v", status, out)
	}
	return out["id"].(string), img.Bytes()
}

func TestSwapRecipes(t *testing.T) {
	srv := server(t, nil, Config{AllowSignup: true})
	dario, luca, mia := signUp(t, srv.URL, "Dario"), signUp(t, srv.URL, "Luca"), signUp(t, srv.URL, "Mia")
	home, away := newHousehold(dario, "Home"), newHousehold(luca, "Away")
	newHousehold(mia, "Elsewhere")
	recipe, photo := recipeWithPhoto(t, dario, home)
	send := "/api/hearth/recipes/" + recipe + "/send"

	// Not before they're connected.
	dario.must(404, "POST", send, map[string]any{"to": away})

	code := dario.must(200, "POST", "/api/hearth/friends/code", nil)["code"].(string)
	dario.must(400, "POST", "/api/hearth/friends/connect", map[string]any{"code": code})
	luca.must(404, "POST", "/api/hearth/friends/connect", map[string]any{"code": "WRONGONE"})
	// It isn't an invite code: it never lets anyone in.
	mia.must(204, "POST", "/api/hearth/leave", nil)
	mia.must(404, "POST", "/api/hearth/join", map[string]any{"code": code})
	newHousehold(mia, "Elsewhere")
	luca.must(200, "POST", "/api/hearth/friends/connect", map[string]any{"code": strings.ToLower(code)})
	// Once only.
	mia.must(404, "POST", "/api/hearth/friends/connect", map[string]any{"code": code})

	if f := friendList(dario); len(f) != 1 || f[0].ID != away || f[0].Name != "Away" || strings.Join(f[0].People, ",") != "Luca" {
		t.Errorf("dario's friends = %+v", f)
	}
	if f := friendList(luca); len(f) != 1 || f[0].ID != home {
		t.Errorf("luca's friends = %+v", f)
	}
	if f := friendList(mia); len(f) != 0 {
		t.Errorf("mia's friends = %+v", f)
	}

	// Connected isn't joined: nothing of the other household can be read.
	luca.deny("GET", "/api/collections/households/records/"+home, nil)
	luca.deny("GET", "/api/collections/recipes/records/"+recipe, nil)
	if n := len(luca.items("/api/collections/recipes/records")); n != 0 {
		t.Errorf("luca sees %d of dario's recipes", n)
	}

	// Sending: only one's own recipes; sending again replaces the copy.
	luca.must(404, "POST", send, map[string]any{"to": away})
	dario.must(204, "POST", send, map[string]any{"to": away})
	dario.must(200, "PATCH", "/api/collections/recipes/records/"+recipe, map[string]any{"title": "Nonna's real lasagne"})
	dario.must(204, "POST", send, map[string]any{"to": away})
	waiting := luca.items("/api/collections/sent_recipes/records")
	if len(waiting) != 1 || waiting[0]["title"] != "Nonna's real lasagne" || waiting[0]["from_name"] != "Home" || waiting[0]["sender"] != "Dario" {
		t.Fatalf("waiting = %v", waiting)
	}
	sent := waiting[0]["id"].(string)
	for _, c := range []*client{dario, mia} {
		if n := len(c.items("/api/collections/sent_recipes/records")); n != 0 {
			t.Errorf("%s sees %d recipes sent to luca", c.id, n)
		}
		c.deny("DELETE", "/api/collections/sent_recipes/records/"+sent, nil)
		c.must(404, "POST", "/api/hearth/sent/"+sent+"/keep", nil)
	}
	luca.deny("POST", "/api/collections/sent_recipes/records", map[string]any{"household": home, "title": "Spam"})

	// Keeping it makes it Luca's own, photo included, and not in Dario's hands any more.
	kept := luca.must(200, "POST", "/api/hearth/sent/"+sent+"/keep", nil)
	if kept["household"] != away || kept["created_by"] != luca.id || kept["source"] != "Dario" || kept["servings"] != "6" ||
		kept["health"] != "" || len(kept["steps"].([]any)) != 2 || len(kept["ingredients"].([]any)) != 1 {
		t.Errorf("kept = %v", kept)
	}
	luca.must(404, "POST", "/api/hearth/sent/"+sent+"/keep", nil)
	if n := len(luca.items("/api/collections/recipes/records")); n != 1 {
		t.Errorf("luca has %d recipes", n)
	}
	dario.must(204, "DELETE", "/api/collections/recipes/records/"+recipe, nil)
	res, err := http.Get(srv.URL + "/api/files/recipes/" + kept["id"].(string) + "/" + kept["photo"].(string))
	if err != nil {
		t.Fatal(err)
	}
	defer res.Body.Close()
	if got, _ := io.ReadAll(res.Body); res.StatusCode != 200 || !bytes.Equal(got, photo) {
		t.Errorf("the kept photo: status %d, %d bytes, want %d", res.StatusCode, len(got), len(photo))
	}

	// And back the other way; it can be turned down.
	luca.must(204, "POST", "/api/hearth/recipes/"+kept["id"].(string)+"/send", map[string]any{"to": home})
	back := dario.items("/api/collections/sent_recipes/records")
	if len(back) != 1 {
		t.Fatalf("back = %v", back)
	}
	dario.must(204, "DELETE", "/api/collections/sent_recipes/records/"+back[0]["id"].(string), nil)

	// Disconnecting takes back what's waiting, and keeps what was kept.
	luca.must(204, "POST", "/api/hearth/recipes/"+kept["id"].(string)+"/send", map[string]any{"to": home})
	mia.must(404, "POST", "/api/hearth/friends/"+home+"/disconnect", nil)
	dario.must(204, "POST", "/api/hearth/friends/"+away+"/disconnect", nil)
	if n := len(dario.items("/api/collections/sent_recipes/records")) + len(friendList(luca)) + len(friendList(dario)); n != 0 {
		t.Errorf("%d things left after disconnecting", n)
	}
	luca.must(404, "POST", "/api/hearth/recipes/"+kept["id"].(string)+"/send", map[string]any{"to": home})
	luca.must(200, "GET", "/api/collections/recipes/records/"+kept["id"].(string), nil)
}

// A connected household mustn't be able to work out the other's invite code
// (or anything else) by filtering on it through the records they share.
func TestFriendsCantProbeEachOther(t *testing.T) {
	srv := server(t, nil, Config{AllowSignup: true})
	dario, luca := signUp(t, srv.URL, "Dario"), signUp(t, srv.URL, "Luca")
	home, away := newHousehold(dario, "Home"), newHousehold(luca, "Away")
	connect(dario, luca)
	recipe, _ := recipeWithPhoto(t, dario, home)
	dario.must(204, "POST", "/api/hearth/recipes/"+recipe+"/send", map[string]any{"to": away})

	for path, filters := range map[string][]string{
		"friendships":  {`a.invite_code != ""`, `b.invite_code != ""`, `a.name != ""`, `a.users_via_household.email != ""`},
		"sent_recipes": {`from_household.invite_code != ""`, `household.friendships_via_a.b.invite_code != ""`, `household.friendships_via_b.a.invite_code != ""`, `recipe != ""`},
		"households": {`friend_code != ""`, `friendships_via_a.b.invite_code != ""`, `friendships_via_b.a.invite_code != ""`,
			`sent_recipes_via_household.from_household.invite_code != ""`},
	} {
		for _, f := range filters {
			status, out := luca.do("GET", "/api/collections/"+path+"/records?filter="+urlq(f), nil)
			if items, _ := out["items"].([]any); status == 200 && len(items) > 0 {
				t.Errorf("%s can be filtered by %s", path, f)
			}
		}
	}
	for _, r := range luca.items("/api/collections/friendships/records?expand=a,b") {
		raw, _ := json.Marshal(r)
		if r["a"] != nil || r["b"] != nil || strings.Contains(string(raw), home) {
			t.Errorf("friendship shows %v", r)
		}
	}
	// The code is only shown when it's made, and can't be set by hand.
	made := dario.must(200, "POST", "/api/hearth/friends/code", nil)["code"]
	if h := dario.must(200, "GET", "/api/collections/households/records/"+home, nil); h["friend_code"] != nil {
		t.Errorf("household shows its code: %v", h)
	}
	dario.must(200, "PATCH", "/api/collections/households/records/"+home, map[string]any{"name": "Our home", "friend_code": "AAAAAAAA"})
	luca.must(404, "POST", "/api/hearth/friends/connect", map[string]any{"code": "AAAAAAAA"})
	luca.must(200, "POST", "/api/hearth/friends/connect", map[string]any{"code": made})
}

func TestFriendCodeRunsOut(t *testing.T) {
	app, srv := serverWithApp(t, func(scanKey) recognizer { return nil }, Config{AllowSignup: true})
	dario, luca := signUp(t, srv.URL, "Dario"), signUp(t, srv.URL, "Luca")
	home := newHousehold(dario, "Home")
	newHousehold(luca, "Away")
	code := dario.must(200, "POST", "/api/hearth/friends/code", nil)["code"].(string)
	var h *core.Record
	h, err := app.FindRecordById("households", home)
	if err != nil {
		t.Fatal(err)
	}
	past, _ := types.ParseDateTime(time.Now().Add(-time.Minute))
	h.Set("friend_code_until", past)
	if err := app.Save(h); err != nil {
		t.Fatal(err)
	}
	luca.must(404, "POST", "/api/hearth/friends/connect", map[string]any{"code": code})
	// Guessing is cut short.
	for range 9 {
		luca.must(404, "POST", "/api/hearth/friends/connect", map[string]any{"code": "WRONGONE"})
	}
	fresh := dario.must(200, "POST", "/api/hearth/friends/code", nil)["code"].(string)
	luca.must(429, "POST", "/api/hearth/friends/connect", map[string]any{"code": fresh})
}
