package hearth

import (
	"strings"
	"testing"
	"time"

	"github.com/pocketbase/pocketbase/core"
)

func TestRecipeMemory(t *testing.T) {
	app, srv := serverWithApp(t, func(scanKey) recognizer { return nil }, Config{AllowSignup: true})
	alice := signUp(t, srv.URL, "Alice")
	bob := signUp(t, srv.URL, "Bob")
	eve := signUp(t, srv.URL, "Eve")
	house := alice.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Home"})
	hid := house["id"].(string)
	bob.must(200, "POST", "/api/hearth/join", map[string]any{"code": house["invite_code"]})
	eve.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Elsewhere"})
	recipe := func(title string, ingredients ...string) string {
		var is []map[string]string
		for _, n := range ingredients {
			is = append(is, map[string]string{"quantity": "", "name": n})
		}
		return alice.must(200, "POST", "/api/collections/recipes/records", map[string]any{
			"household": hid, "title": title, "tags": []string{"dinner"}, "ingredients": is, "created_by": alice.id,
		})["id"].(string)
	}
	dal := recipe("Lentil dal", "red lentils", "spinach", "tomatoes")
	soup := recipe("Carrot soup", "carrots", "onion", "celery")
	salmon := recipe("Salmon traybake", "salmon", "broccoli", "cherry tomatoes")
	ragu := recipe("Ragù", "beef mince", "spaghetti", "tomatoes", "carrot")
	today := time.Now().Format(dayFormat)
	memoryOf := func(id string) map[string]any {
		m, _ := alice.must(200, "GET", "/api/hearth/memory", nil)[id].(map[string]any)
		return m
	}

	// Cooking it is remembered at once; the thumb and note can follow, and
	// saying it again the same day doesn't count twice.
	if r := alice.must(200, "POST", "/api/hearth/recipes/"+dal+"/cooked", map[string]any{}); r["points"] != 15.0 {
		t.Fatalf("cooked: %v", r)
	}
	if r := alice.must(200, "POST", "/api/hearth/recipes/"+dal+"/cooked", map[string]any{"verdict": "up", "note": " less salt next time "}); r["already"] != true {
		t.Fatalf("cooked again: %v", r)
	}
	alice.must(200, "POST", "/api/hearth/recipes/"+dal+"/cooked", nil) // an older app: the note stays
	bob.must(200, "POST", "/api/hearth/recipes/"+dal+"/cooked", map[string]any{"note": "more chilli"})
	m := memoryOf(dal)
	if m["last"] != today || m["times"] != 1.0 || len(m["up"].([]any)) != 1 || m["favourite"] != true {
		t.Fatalf("memory: %v", m)
	}
	entries := bob.must(200, "GET", "/api/collections/cookings/records", nil)["items"].([]any)
	mine, notes := "", map[string]bool{}
	for _, x := range entries {
		c := x.(map[string]any)
		notes[c["note"].(string)] = true
		if c["user"] == alice.id {
			mine = c["id"].(string)
		}
	}
	if len(entries) != 2 || !notes["less salt next time"] || !notes["more chilli"] {
		t.Fatalf("entries: %v", entries)
	}

	// Your own note is yours to change, and nothing else about the entry.
	alice.must(200, "PATCH", "/api/collections/cookings/records/"+mine, map[string]any{"note": "half the salt"})
	alice.deny("PATCH", "/api/collections/cookings/records/"+mine, map[string]any{"day": "2020-01-01"})
	bob.deny("PATCH", "/api/collections/cookings/records/"+mine, map[string]any{"note": "x"})
	bob.deny("POST", "/api/collections/cookings/records", map[string]any{"household": hid, "recipe": soup, "user": bob.id, "day": today})
	bob.deny("POST", "/api/collections/recipe_ratings/records", map[string]any{"household": hid, "recipe": soup, "user": alice.id, "verdict": "down"})

	// Another household sees and changes none of it.
	eve.deny("GET", "/api/collections/cookings/records/"+mine, nil)
	eve.deny("DELETE", "/api/collections/cookings/records/"+mine, nil)
	eve.must(404, "POST", "/api/hearth/recipes/"+dal+"/rate", map[string]any{"verdict": "down"})
	eve.must(404, "POST", "/api/hearth/recipes/"+dal+"/cooked", nil)
	if all := eve.must(200, "GET", "/api/hearth/memory", nil); len(all) != 0 {
		t.Fatalf("eve sees %v", all)
	}

	// Thumbs: one each; a tie is no favourite, and it can be taken back.
	bob.must(200, "POST", "/api/hearth/recipes/"+dal+"/rate", map[string]any{"verdict": "down"})
	if m := memoryOf(dal); m["favourite"] != false || len(m["down"].([]any)) != 1 {
		t.Fatalf("a tie: %v", m)
	}
	bob.must(200, "POST", "/api/hearth/recipes/"+dal+"/rate", map[string]any{"verdict": "up"})
	if m := memoryOf(dal); len(m["up"].([]any)) != 2 || len(m["down"].([]any)) != 0 {
		t.Fatalf("changed: %v", m)
	}
	bob.must(200, "POST", "/api/hearth/recipes/"+dal+"/rate", map[string]any{"verdict": ""})
	if m := memoryOf(dal); len(m["up"].([]any)) != 1 {
		t.Fatalf("taken back: %v", m)
	}
	bob.must(400, "POST", "/api/hearth/recipes/"+dal+"/rate", map[string]any{"verdict": "meh"})
	bob.must(400, "POST", "/api/hearth/recipes/"+dal+"/cooked", map[string]any{"note": strings.Repeat("x", 1001)})

	// The plan: a favourite comes first even when others are healthier, what
	// nobody liked is left out, and one had days ago waits its turn.
	alice.must(200, "POST", "/api/hearth/recipes/"+ragu+"/rate", map[string]any{"verdict": "up"})
	alice.must(200, "POST", "/api/hearth/recipes/"+salmon+"/rate", map[string]any{"verdict": "down"})
	ideas := alice.must(200, "GET", "/api/hearth/plan", nil)["ideas"].([]any)
	var order []string
	for _, i := range ideas {
		order = append(order, i.(map[string]any)["recipe"].(string))
	}
	if strings.Join(order, " ") != strings.Join([]string{ragu, soup, dal}, " ") {
		t.Fatalf("ideas: %v", ideas)
	}
	if first := ideas[0].(map[string]any); first["favourite"] != true {
		t.Fatalf("first idea: %v", first)
	}
	if last := ideas[2].(map[string]any); !strings.Contains(last["why"].(string), "last made today") {
		t.Fatalf("last idea: %v", last)
	}

	// Someone who leaves takes their thumbs with them, but the diary stays.
	bob.must(200, "POST", "/api/hearth/recipes/"+soup+"/rate", map[string]any{"verdict": "up"})
	bob.must(204, "POST", "/api/hearth/leave", nil)
	if m := memoryOf(soup); m != nil {
		t.Fatalf("bob's thumb still counts: %v", m)
	}

	// What was cooked before Hearth kept track comes from the game's log.
	c, _ := app.FindCollectionByNameOrId("activity")
	old := core.NewRecord(c)
	old.Set("household", hid)
	old.Set("user", alice.id)
	old.Set("kind", kindCooked)
	old.Set("label", "Carrot soup")
	old.SetRaw("created", time.Now().AddDate(0, 0, -30))
	if err := app.Save(old); err != nil {
		t.Fatal(err)
	}
	for range 2 {
		if err := rememberPastCookings(app); err != nil {
			t.Fatal(err)
		}
	}
	if m := memoryOf(soup); m["last"] != time.Now().AddDate(0, 0, -30).Format(dayFormat) || m["times"] != 1.0 {
		t.Fatalf("from the log: %v", m)
	}

	// Deleting a recipe takes its memory along.
	alice.must(204, "DELETE", "/api/collections/recipes/records/"+dal, nil)
	if n, _ := app.CountRecords("cookings"); n != 1 {
		t.Fatalf("%d entries left, want 1", n)
	}
}

func TestAgoInWords(t *testing.T) {
	now := time.Date(2026, 12, 25, 1, 0, 0, 0, time.Local)
	for day, want := range map[string]string{
		"2026-12-25": "today", "2026-12-24": "yesterday", "2026-12-12": "13 days ago", "2026-12-11": "2 weeks ago",
		"2026-10-20": "2 months ago", "2025-12-01": "over a year ago", "2024-01-01": "2 years ago",
	} {
		if got := agoInWords(day, now); got != want {
			t.Errorf("%s: %q, want %q", day, got, want)
		}
	}
}
