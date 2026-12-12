package hearth

import (
	"encoding/json"
	"net/http"
	"strings"
	"testing"
	"time"
)

func TestLevels(t *testing.T) {
	for _, c := range []struct{ xp, level, from, to int }{
		{0, 1, 0, 30}, {29, 1, 0, 30}, {30, 2, 30, 90}, {90, 3, 90, 180}, {299, 4, 180, 300}, {300, 5, 300, 450},
	} {
		l, from, to := levelFor(c.xp)
		if l != c.level || from != c.from || to != c.to {
			t.Errorf("levelFor(%d) = %d %d %d, want %d %d %d", c.xp, l, from, to, c.level, c.from, c.to)
		}
	}
	if titleFor(1) != "Kitten" || titleFor(99) != "Top cat" {
		t.Error("titles")
	}
}

func TestQuestsAreStableAndVaried(t *testing.T) {
	week := weekStart(time.Date(2026, 12, 9, 15, 0, 0, 0, time.UTC))
	if week.Weekday() != time.Monday || week.Day() != 7 {
		t.Fatalf("week starts %v", week)
	}
	a, b := questsFor("house1", week, false), questsFor("house1", week, false)
	if len(a) != 3 {
		t.Fatalf("%d quests", len(a))
	}
	seen := map[string]bool{}
	for i := range a {
		if a[i].ID != b[i].ID {
			t.Error("quests change between calls")
		}
		if seen[a[i].ID] {
			t.Error("same quest twice")
		}
		seen[a[i].ID] = true
		if a[i].NeedsTV {
			t.Error("TV quest offered without a TV")
		}
	}
	differs := false
	for w := 1; w < 8 && !differs; w++ {
		other := questsFor("house1", week.AddDate(0, 0, 7*w), false)
		differs = other[0].ID != a[0].ID || other[1].ID != a[1].ID
	}
	if !differs {
		t.Error("the same quests every week")
	}
}

func TestBuildGame(t *testing.T) {
	now := time.Date(2026, 12, 9, 15, 0, 0, 0, time.UTC) // Wednesday
	// A week where "basket" (25 ticks) and "paws" (3 each) would both be done.
	quests := questsFor("h", weekStart(now), false)
	var events []event
	day := func(d int) time.Time { return weekStart(now).AddDate(0, 0, d).Add(10 * time.Hour) }
	for i := 0; i < 30; i++ {
		u := "a"
		if i%2 == 0 {
			u = "b"
		}
		events = append(events, event{User: u, Kind: kindBought, Points: 2, At: day(i % 3)})
	}
	events = append(events,
		event{User: "a", Kind: kindBongo, Points: 1, At: now.Add(-time.Hour)},
		event{User: "a", Kind: kindBongo, Points: 1, At: now.Add(-time.Hour)},
		event{User: "a", Kind: kindBongo, Points: 1, At: now.Add(-time.Hour)},
		event{User: "", Kind: kindTVQuiz, Points: 2, At: now.Add(-time.Hour)},
	)
	g := buildGame("h", "Home", map[string]string{"a": "Alex", "b": "Sam"}, []string{"a", "b"}, events, false, now)

	if len(g.Members) != 2 || g.Members[0].Name != "Alex" || g.Members[0].WeekPoints != 33 || g.Members[1].WeekPoints != 30 {
		t.Fatalf("members %+v", g.Members)
	}
	if g.Members[0].Streak != 0 && g.Members[0].BestStreak < 3 {
		t.Errorf("streaks %+v", g.Members[0])
	}
	if g.Members[0].Days[0]+g.Members[0].Days[1]+g.Members[0].Days[2] != 33 {
		t.Errorf("days %v", g.Members[0].Days)
	}
	for i, q := range g.Quests {
		if q.ID != quests[i].ID {
			t.Fatal("quests differ")
		}
		switch q.ID {
		case "basket", "paws":
			if !q.Done {
				t.Errorf("%s not done: %+v", q.ID, q)
			}
		}
	}
	treats := g.Pets[petHaku].Treats + g.Pets[petMilo].Treats
	if treats != treatsFor(g.Quests) {
		t.Errorf("treats %d, quests %+v", treats, g.Quests)
	}
	if g.Pets[petHaku].Mood != "bongoed" || g.Pets[petHaku].Fan != "Alex" {
		t.Errorf("haku %+v", g.Pets[petHaku])
	}
	if g.Feed[0].Who != "The TV" || len(g.Feed) != 15 {
		t.Errorf("feed %+v", g.Feed[0])
	}
	found := false
	for _, a := range g.Achievements {
		if a.ID == "first-tick" {
			found = len(a.By) == 2
		}
	}
	if !found {
		t.Error("first-tick not earned by both")
	}
	night := buildGame("h", "Home", nil, nil, nil, false, time.Date(2026, 12, 9, 2, 0, 0, 0, time.UTC))
	if night.Pets[petMilo].Mood != "asleep" || len(night.Quests) != 3 {
		t.Errorf("night %+v", night.Pets[petMilo])
	}
}

func treatsFor(qs []Quest) int {
	n := 0
	for _, q := range qs {
		if q.Done {
			n += len(q.Pets)
		}
	}
	return n
}

func TestGameAPI(t *testing.T) {
	srv := server(t, nil, Config{AllowSignup: true})
	alice := signUp(t, srv.URL, "Alice")
	bob := signUp(t, srv.URL, "Bob")
	mallory := signUp(t, srv.URL, "Mallory")
	house := alice.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Home"})
	bob.must(200, "POST", "/api/hearth/join", map[string]any{"code": house["invite_code"]})
	mallory.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Elsewhere"})
	hid := house["id"].(string)

	shared := alice.must(200, "POST", "/api/collections/lists/records", map[string]any{"household": hid, "owner": alice.id, "name": "Weekly", "shared": true})
	secret := alice.must(200, "POST", "/api/collections/lists/records", map[string]any{"household": hid, "owner": alice.id, "name": "Surprise for Bob", "shared": false})
	alice.must(204, "POST", "/api/hearth/lists/"+shared["id"].(string)+"/add", map[string]any{"ingredients": []any{map[string]any{"name": "milk"}, map[string]any{"name": "eggs"}}})
	alice.must(204, "POST", "/api/hearth/lists/"+secret["id"].(string)+"/add", map[string]any{"ingredients": []any{map[string]any{"name": "chef's knife"}}})
	for _, it := range bob.items("/api/collections/items/records") {
		bob.must(200, "PATCH", "/api/collections/items/records/"+it["id"].(string), map[string]any{"checked": true})
	}
	knife := alice.items("/api/collections/items/records?filter=" + urlq(`name="chef's knife"`))[0]
	alice.must(200, "PATCH", "/api/collections/items/records/"+knife["id"].(string), map[string]any{"checked": true})
	// Ticking again (unticked first) counts again; editing a ticked item doesn't.
	alice.must(200, "PATCH", "/api/collections/items/records/"+knife["id"].(string), map[string]any{"quantity": "1"})

	bob.must(200, "POST", "/api/hearth/pantry/flag", map[string]any{"name": "coffee"})
	bob.must(200, "POST", "/api/hearth/pantry/flag", map[string]any{"name": "coffee"}) // already out: no points
	alice.must(200, "POST", "/api/hearth/pantry/bought", map[string]any{"name": "coffee"})
	recipe := alice.must(200, "POST", "/api/collections/recipes/records", map[string]any{"household": hid, "created_by": alice.id, "title": "Dal"})
	if r := bob.must(200, "POST", "/api/hearth/recipes/"+recipe["id"].(string)+"/cooked", nil); r["points"] != float64(15) {
		t.Errorf("cooked %v", r)
	}
	if r := alice.must(200, "POST", "/api/hearth/recipes/"+recipe["id"].(string)+"/cooked", nil); r["already"] != true {
		t.Errorf("cooked twice %v", r)
	}
	mallory.deny("POST", "/api/hearth/recipes/"+recipe["id"].(string)+"/cooked", nil)
	for i := 0; i < 7; i++ {
		alice.must(200, "POST", "/api/hearth/pets/haku", nil)
	}
	bob.must(200, "POST", "/api/hearth/pets/milo", nil)
	alice.must(404, "POST", "/api/hearth/pets/garfield", nil)

	g := decodeGame(t, alice.must(200, "GET", "/api/hearth/game", nil))
	points := map[string]int{}
	for _, m := range g.Members {
		points[m.Name] = m.XP
	}
	// Alice: added 2 + 1, list 2+2, ticked knife 2, restocked 5, recipe 10, petting 5 (of 7)
	// Bob: ticked 2 shared items 4, flagged 3, cooked 15, cuddle 1
	if points["Alice"] != 29 || points["Bob"] != 23 {
		t.Errorf("points %v", points)
	}
	feed, _ := json.Marshal(g.Feed)
	if strings.Contains(string(feed), "knife") || strings.Contains(string(feed), "Surprise") {
		t.Errorf("private things in the feed: %s", feed)
	}
	if !strings.Contains(string(feed), "a private list") || !strings.Contains(string(feed), "milk") {
		t.Errorf("feed %s", feed)
	}
	if g.Pets[petHaku].Fan != "Alice" || g.TV {
		t.Errorf("game %+v", g.Pets)
	}
	if n := len(mallory.items("/api/collections/activity/records")); n != 1 && n != 0 {
		t.Errorf("mallory sees %d activities", n)
	}
	for _, a := range mallory.items("/api/collections/activity/records") {
		if a["household"] == hid {
			t.Error("mallory sees Alice's activity")
		}
	}
	mallory.deny("POST", "/api/collections/activity/records", map[string]any{"household": hid, "kind": kindCooked, "points": 1000})

	// The TV dashboard.
	tv := &client{t: t, base: srv.URL}
	tv.must(401, "GET", "/api/hearth/dashboard", nil)
	tok := bob.must(200, "POST", "/api/hearth/dashboard-token", nil)["token"].(string)
	tv.token = "Bearer " + tok
	dash := decodeGame(t, tv.must(200, "GET", "/api/hearth/dashboard", nil))
	if dash.Household != "Home" || !dash.TV || len(dash.Members) != 2 {
		t.Errorf("dashboard %+v", dash)
	}
	tv.must(200, "POST", "/api/hearth/dashboard/event", map[string]any{"kind": "tv_quiz", "label": "Which year?"})
	tv.must(400, "POST", "/api/hearth/dashboard/event", map[string]any{"kind": "cooked"})
	if g := decodeGame(t, alice.must(200, "GET", "/api/hearth/game", nil)); g.Feed[0].Who != "The TV" || g.TotalPoints == 0 {
		t.Errorf("tv event %+v", g.Feed[0])
	}
	h := alice.must(200, "GET", "/api/collections/households/records/"+hid, nil)
	if _, ok := h["dashboard_token"]; ok {
		t.Error("token readable through the API")
	}
	alice.must(200, "POST", "/api/hearth/dashboard-token", map[string]any{"off": true})
	tv.must(401, "GET", "/api/hearth/dashboard", nil)
	if code, _ := tv.do("GET", "/api/hearth/dashboard", nil); code != http.StatusUnauthorized {
		t.Error("old token still works")
	}

	// Theme and cats preferences are the user's own.
	alice.must(200, "PATCH", "/api/collections/users/records/"+alice.id, map[string]any{"theme": "strawberry", "hide_pets": true})
	bob.deny("PATCH", "/api/collections/users/records/"+alice.id, map[string]any{"theme": "ledger"})
}

func decodeGame(t *testing.T, m map[string]any) Game {
	t.Helper()
	b, _ := json.Marshal(m)
	var g Game
	if err := json.Unmarshal(b, &g); err != nil {
		t.Fatal(err)
	}
	return g
}

// Ticking the same item on and off, or flagging and restocking the same
// thing over and over, earns its points once a day.
func TestPointsOncePerThing(t *testing.T) {
	srv := server(t, nil, Config{AllowSignup: true})
	alice := signUp(t, srv.URL, "Alice")
	house := alice.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Home"})
	hid := house["id"].(string)
	list := alice.must(200, "POST", "/api/collections/lists/records", map[string]any{"household": hid, "owner": alice.id, "name": "Weekly", "shared": true})
	alice.must(204, "POST", "/api/hearth/lists/"+list["id"].(string)+"/add", map[string]any{"ingredients": []any{map[string]any{"name": "milk"}, map[string]any{"name": "eggs"}}})
	items := alice.items("/api/collections/items/records")
	for i := 0; i < 3; i++ {
		alice.must(200, "PATCH", "/api/collections/items/records/"+items[0]["id"].(string), map[string]any{"checked": true})
		alice.must(200, "PATCH", "/api/collections/items/records/"+items[0]["id"].(string), map[string]any{"checked": false})
	}
	alice.must(200, "PATCH", "/api/collections/items/records/"+items[1]["id"].(string), map[string]any{"checked": true})
	for i := 0; i < 3; i++ {
		alice.must(200, "POST", "/api/hearth/pantry/flag", map[string]any{"name": "coffee"})
		alice.must(200, "POST", "/api/hearth/pantry/bought", map[string]any{"name": "coffee"})
	}
	count := map[string]int{}
	for _, a := range alice.items("/api/collections/activity/records?perPage=200") {
		count[a["kind"].(string)]++
		if _, shown := a["ref"]; shown {
			t.Error("what an award was for is not shown")
		}
	}
	if count[kindBought] != 2 || count[kindFlagged] != 1 || count[kindRestocked] != 1 {
		t.Errorf("awards %v, want 2 ticked (one per item), 1 flagged, 1 restocked", count)
	}
}
