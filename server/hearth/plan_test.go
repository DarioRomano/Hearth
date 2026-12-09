package hearth

import (
	"strings"
	"testing"
	"time"
)

func ings(names ...string) []Ingredient {
	out := make([]Ingredient, len(names))
	for i, n := range names {
		out[i] = Ingredient{Name: n}
	}
	return out
}

func TestRatings(t *testing.T) {
	cases := []struct {
		name  string
		title string
		tags  []string
		ings  []Ingredient
		steps []string
		want  string
	}{
		{"veg curry", "Chickpea and spinach curry", []string{"dinner", "indian", "vegan"},
			ings("chickpeas", "spinach", "tomatoes", "onion", "brown rice"), nil, healthEveryday},
		{"salmon traybake", "Salmon traybake", []string{"dinner", "fish"},
			ings("salmon fillets", "broccoli", "cherry tomatoes", "lemon"), nil, healthEveryday},
		{"stir fry", "Chicken stir-fry", []string{"dinner", "quick"},
			ings("chicken breast", "red pepper", "broccoli", "carrot", "soy sauce"), []string{"Stir-fry the chicken."}, healthEveryday},
		{"bolognese", "Spaghetti bolognese", []string{"dinner", "italian"},
			ings("beef mince", "spaghetti", "tomatoes", "carrot", "garlic, minced"), nil, healthSometimes},
		{"carbonara", "Spaghetti carbonara", []string{"dinner", "italian"},
			ings("spaghetti", "pancetta", "eggs", "pecorino", "parmesan"), nil, healthTreat},
		{"fish and chips", "Fish and chips", []string{"dinner"},
			ings("cod", "flour", "beer", "potatoes"), []string{"Deep-fry the battered fish."}, healthTreat},
		{"brownies", "Brownies", []string{"dessert", "baking"}, ings("butter", "sugar", "dark chocolate", "eggs"), nil, healthTreat},
		// Words inside other words don't count: shallots aren't ham, minced garlic isn't mince, lemon rind isn't beef.
		{"no false meat", "Lemon pasta", []string{"dinner"}, ings("pasta", "shallots", "garlic, minced", "lemon rind", "courgette", "peas"), nil, healthEveryday},
		{"german", "Linsensuppe", []string{"suppe"}, ings("Linsen", "Karotten", "Lauch", "Sellerie"), nil, healthEveryday},
	}
	for _, c := range cases {
		h := RateRecipe(c.title, c.tags, c.ings, c.steps, "")
		if h.Level != c.want {
			t.Errorf("%s: %s (score %d, good %v, watch %v), want %s", c.name, h.Level, h.Score, h.Good, h.Watch, c.want)
		}
	}
	// The household's own rating wins.
	if h := RateRecipe("Brownies", []string{"dessert"}, nil, nil, healthSometimes); h.Level != healthSometimes || !h.Manual {
		t.Errorf("manual: %+v", h)
	}
	h := RateRecipe("Carbonara", nil, ings("pancetta", "double cream", "parmesan"), nil, "")
	if tips := strings.Join(lighterTips(h), " "); !strings.Contains(tips, "bacon") || !strings.Contains(tips, "yoghurt") || strings.Contains(tips, "cheese") {
		t.Errorf("tips: %s", tips)
	}
}

func TestMealPlanning(t *testing.T) {
	srv := server(t, nil, Config{AllowSignup: true})
	alice := signUp(t, srv.URL, "Alice")
	bob := signUp(t, srv.URL, "Bob")
	eve := signUp(t, srv.URL, "Eve")
	house := alice.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Home"})
	hid := house["id"].(string)
	bob.must(200, "POST", "/api/hearth/join", map[string]any{"code": house["invite_code"]})
	eve.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Elsewhere"})

	recipe := func(title string, tags []string, ingredients ...string) string {
		var is []map[string]string
		for _, n := range ingredients {
			is = append(is, map[string]string{"quantity": "", "name": n})
		}
		r := alice.must(200, "POST", "/api/collections/recipes/records", map[string]any{
			"household": hid, "title": title, "tags": tags, "ingredients": is, "created_by": alice.id,
		})
		return r["id"].(string)
	}
	pizza := recipe("Pepperoni pizza", []string{"dinner", "italian"}, "pizza dough", "pepperoni", "mozzarella", "parmesan")
	carbonara := recipe("Spaghetti carbonara", []string{"dinner", "italian", "pasta"}, "spaghetti", "pancetta", "pecorino", "parmesan")
	burger := recipe("Cheeseburgers", []string{"dinner"}, "beef mince", "burger buns", "cheddar", "mayonnaise")
	lentil := recipe("Lentil ragù", []string{"dinner", "italian", "pasta"}, "red lentils", "spaghetti", "tomatoes", "carrot", "celery")
	salmon := recipe("Salmon traybake", []string{"dinner", "fish"}, "salmon", "broccoli", "cherry tomatoes")

	monday := weekStart(time.Now()).AddDate(0, 0, 7) // next week
	day := func(i int) string { return monday.AddDate(0, 0, i).Format(dayFormat) }
	suggest := func(c *client, d int, recipe, title string) string {
		body := map[string]any{"household": hid, "day": day(d), "title": title, "added_by": c.id}
		if recipe != "" {
			body["recipe"] = recipe
		}
		return c.must(200, "POST", "/api/collections/meals/records", body)["id"].(string)
	}
	// Ideas for Monday from both; Bob's gets more votes, so the day goes with it.
	mon1 := suggest(alice, 0, pizza, "Pepperoni pizza")
	mon2 := suggest(bob, 0, lentil, "Lentil ragù")
	vote := func(c *client, meal string) {
		c.must(200, "POST", "/api/collections/meal_votes/records", map[string]any{"household": hid, "meal": meal, "user": c.id})
	}
	vote(alice, mon2)
	vote(bob, mon2)
	vote(alice, mon1)
	alice.deny("POST", "/api/collections/meal_votes/records", map[string]any{"household": hid, "meal": mon2, "user": alice.id}) // once
	alice.deny("POST", "/api/collections/meal_votes/records", map[string]any{"household": hid, "meal": mon2, "user": bob.id})   // for herself only

	plan := alice.must(200, "GET", "/api/hearth/plan?from="+day(0), nil)
	days := plan["days"].([]any)
	if len(days) != 7 || days[0].(map[string]any)["chosen"] != mon2 {
		t.Fatalf("monday: %v", days[0])
	}
	// Picking settles it, even against the votes; picking another unpicks it.
	alice.must(200, "POST", "/api/hearth/plan/pick", map[string]any{"meal": mon1})
	alice.must(200, "POST", "/api/hearth/plan/pick", map[string]any{"meal": mon2})
	plan = alice.must(200, "GET", "/api/hearth/plan?from="+day(0), nil)
	picked := 0
	for _, m := range plan["days"].([]any)[0].(map[string]any)["meals"].([]any) {
		if m.(map[string]any)["picked"] == true {
			picked++
		}
	}
	if picked != 1 || plan["days"].([]any)[0].(map[string]any)["chosen"] != mon2 {
		t.Fatalf("one picked meal a day: %v", plan["days"].([]any)[0])
	}
	// Nobody picks by editing the record, or plans for another household.
	bob.deny("PATCH", "/api/collections/meals/records/"+mon1, map[string]any{"picked": true})
	eve.deny("GET", "/api/collections/meals/records/"+mon1, nil)
	eve.deny("POST", "/api/collections/meals/records", map[string]any{"household": hid, "day": day(1), "title": "x", "added_by": eve.id})
	eve.must(404, "POST", "/api/hearth/plan/pick", map[string]any{"meal": mon1})

	// A heavy week: the plan says so, and suggests the lentil ragù for the carbonara.
	pickDay := func(d int, recipe, title string) {
		alice.must(200, "POST", "/api/hearth/plan/pick", map[string]any{"meal": suggest(alice, d, recipe, title)})
	}
	pickDay(1, carbonara, "Spaghetti carbonara")
	pickDay(2, pizza, "Pepperoni pizza")
	pickDay(3, burger, "Cheeseburgers")
	pickDay(4, "", "Takeaway")
	plan = alice.must(200, "GET", "/api/hearth/plan?from="+day(0), nil)
	sum := plan["summary"].(map[string]any)
	if sum["planned"] != 5.0 || sum["treat"] != 3.0 || sum["unrated"] != 1.0 || sum["everyday"] != 1.0 {
		t.Fatalf("summary %v", sum)
	}
	hints := plan["hints"].([]any)
	if len(hints) == 0 {
		t.Fatal("no hints for a week of treats")
	}
	h := hints[0].(map[string]any)
	if h["id"] != "treats" || !strings.HasPrefix(h["text"].(string), "Three treat meals") || len(h["tips"].([]any)) == 0 {
		t.Fatalf("hint %v", h)
	}
	alts := h["alternatives"].([]any)
	if len(alts) == 0 || alts[0].(map[string]any)["recipe"] == lentil {
		// The lentil ragù is planned already (Monday), so it isn't offered again; the salmon is.
		t.Fatalf("alternatives %v", alts)
	}
	if alts[0].(map[string]any)["recipe"] != salmon {
		t.Fatalf("alternatives %v", alts)
	}
	for _, i := range plan["ideas"].([]any) {
		if r := i.(map[string]any)["recipe"]; r == pizza || r == lentil {
			t.Fatalf("ideas offer a treat or a planned meal: %v", plan["ideas"])
		}
	}

	// Ratings for the recipe book, with the household's own word winning.
	health := alice.must(200, "GET", "/api/hearth/health", nil)
	if health[salmon].(map[string]any)["level"] != healthEveryday || health[pizza].(map[string]any)["level"] != healthTreat {
		t.Fatalf("health %v", health)
	}
	alice.must(200, "PATCH", "/api/collections/recipes/records/"+pizza, map[string]any{"health": "sometimes"})
	if l := alice.must(200, "GET", "/api/hearth/health", nil)[pizza].(map[string]any)["level"]; l != healthSometimes {
		t.Fatalf("manual rating: %v", l)
	}

	// The week's shopping goes onto a list, merged, with what it's for.
	list := alice.must(200, "POST", "/api/collections/lists/records", map[string]any{"household": hid, "name": "Weekly", "owner": alice.id, "shared": true})["id"].(string)
	out := bob.must(200, "POST", "/api/hearth/plan/shop", map[string]any{"from": day(0), "list": list})
	if out["meals"] != 4.0 {
		t.Fatalf("shop: %v", out)
	}
	items := alice.must(200, "GET", "/api/collections/items/records?perPage=100&filter="+urlq(`list = "`+list+`"`), nil)["items"].([]any)
	var spaghetti map[string]any
	for _, it := range items {
		if it.(map[string]any)["name"] == "spaghetti" {
			if spaghetti != nil {
				t.Fatal("spaghetti twice: not merged")
			}
			spaghetti = it.(map[string]any)
		}
	}
	if spaghetti == nil || !strings.Contains(spaghetti["recipe_title"].(string), "Lentil") || !strings.Contains(spaghetti["recipe_title"].(string), "carbonara") {
		t.Fatalf("spaghetti: %v", spaghetti)
	}

	// Picking counts for the game, once per meal.
	game := alice.must(200, "GET", "/api/hearth/game", nil)
	n := 0
	for _, f := range game["feed"].([]any) {
		if k := f.(map[string]any)["kind"]; k == kindPicked || k == kindPickedEveryday {
			n++
		}
	}
	if n != 6 {
		t.Fatalf("%d picks in the feed, want 6 (two Monday meals, four more days)", n)
	}
}
