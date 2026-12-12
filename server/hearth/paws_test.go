package hearth

import (
	"strings"
	"testing"
	"time"
)

// Healthy planning fills the cats' pot; the pot buys outfits and toys,
// which the cats then wear.
func TestPawPoints(t *testing.T) {
	srv := server(t, nil, Config{AllowSignup: true})
	alice := signUp(t, srv.URL, "Alice")
	bob := signUp(t, srv.URL, "Bob")
	house := alice.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Home"})
	hid := house["id"].(string)
	bob.must(200, "POST", "/api/hearth/join", map[string]any{"code": house["invite_code"]})

	recipe := func(title string, tags []string, ingredients ...string) string {
		var is []map[string]string
		for _, n := range ingredients {
			is = append(is, map[string]string{"quantity": "", "name": n})
		}
		return alice.must(200, "POST", "/api/collections/recipes/records", map[string]any{
			"household": hid, "title": title, "tags": tags, "ingredients": is, "created_by": alice.id,
		})["id"].(string)
	}
	salmon := recipe("Salmon traybake", []string{"dinner", "fish"}, "salmon", "broccoli", "cherry tomatoes")
	dal := recipe("Lentil dal", []string{"dinner", "vegan"}, "red lentils", "spinach", "tomatoes")
	stirfry := recipe("Veg stir-fry", []string{"dinner"}, "broccoli", "carrot", "red pepper", "brown rice")
	soup := recipe("Minestrone", []string{"dinner", "soup"}, "cannellini beans", "carrot", "celery", "courgette")
	bolognese := recipe("Spaghetti bolognese", []string{"dinner"}, "beef mince", "spaghetti", "tomatoes")
	pizza := recipe("Pepperoni pizza", []string{"dinner"}, "pizza dough", "pepperoni", "mozzarella", "parmesan")

	monday := weekStart(time.Now())
	day := func(i int) string { return monday.AddDate(0, 0, i).Format(dayFormat) }
	suggest := func(d int, recipe, title string) string {
		return alice.must(200, "POST", "/api/collections/meals/records", map[string]any{
			"household": hid, "day": day(d), "title": title, "recipe": recipe, "added_by": alice.id,
		})["id"].(string)
	}
	pickIt := func(c *client, id string) map[string]any {
		return c.must(200, "POST", "/api/hearth/plan/pick", map[string]any{"meal": id})
	}
	pawsNow := func() float64 {
		return alice.must(200, "GET", "/api/hearth/game", nil)["paws"].(map[string]any)["balance"].(float64)
	}

	// An everyday dinner earns 3, a now-and-then one 1, a treat none; and only the first time.
	first := suggest(0, salmon, "Salmon traybake")
	if r := pickIt(bob, first); r["paws"] != 3.0 {
		t.Fatalf("everyday: %v", r)
	}
	// Another everyday dinner for the same day, picked instead, earns nothing more.
	other := suggest(0, stirfry, "Veg stir-fry")
	if r := pickIt(bob, other); r["paws"] != 0.0 || r["points"] != 0.0 {
		t.Fatalf("second everyday dinner on one day: %v", r)
	}
	alice.must(204, "DELETE", "/api/collections/meals/records/"+other, nil)
	pickIt(bob, first)
	m := suggest(1, bolognese, "Spaghetti bolognese")
	if r := pickIt(alice, m); r["paws"] != 1.0 {
		t.Fatalf("now and then: %v", r)
	}
	bob.must(200, "POST", "/api/hearth/plan/pick", map[string]any{"meal": m, "picked": false})
	if r := pickIt(alice, m); r["paws"] != 0.0 {
		t.Fatalf("picked twice: %v", r)
	}
	pz := suggest(2, pizza, "Pepperoni pizza")
	if r := pickIt(alice, pz); r["paws"] != 0.0 {
		t.Fatalf("treat: %v", r)
	}
	if got := pawsNow(); got != 4 {
		t.Fatalf("pot: %v, want 4", got)
	}

	// The plan says how the week is doing on its bonuses.
	goals := alice.must(200, "GET", "/api/hearth/plan?from="+day(0), nil)["goals"].(map[string]any)
	if goals["picked"] != 3.0 || goals["treats"] != 1.0 || goals["fish"] != true || goals["beans"] != false || goals["balanced"] != false {
		t.Fatalf("goals %v", goals)
	}

	// Swapping the pizza for something lighter, from a hint: 5 more, and its own 3.
	r := alice.must(200, "POST", "/api/hearth/plan/swap", map[string]any{"instead": pz, "recipe": stirfry})
	if r["paws"] != 8.0 || r["meal"] == "" {
		t.Fatalf("swap: %v", r)
	}
	// Beans with the fish: a bonus. Five picked, one treat at most, three everyday: the balanced week.
	r = pickIt(alice, suggest(3, dal, "Lentil dal"))
	if !strings.Contains(strings.Join(anyStrings(r["bonuses"]), " "), "Fish and beans") {
		t.Fatalf("fish and beans: %v", r)
	}
	r = pickIt(alice, suggest(4, soup, "Minestrone"))
	if !strings.Contains(strings.Join(anyStrings(r["bonuses"]), " "), "balanced week") {
		t.Fatalf("balanced: %v", r)
	}
	// 4 + 8 + 3 + 5 (fish and beans) + 3 + 15 (balanced)
	if got := pawsNow(); got != 38 {
		t.Fatalf("pot: %v, want 38", got)
	}
	// Once a week each.
	if r := pickIt(bob, suggest(5, salmon, "Salmon again")); len(anyStrings(r["bonuses"])) != 0 {
		t.Fatalf("bonus twice: %v", r)
	}

	// Cooking an everyday recipe adds 3.
	if r := bob.must(200, "POST", "/api/hearth/recipes/"+dal+"/cooked", nil); r["paws"] != 3.0 {
		t.Fatalf("cooked: %v", r)
	}
	if got := pawsNow(); got != 44 {
		t.Fatalf("pot: %v, want 44", got)
	}

	// The shop: too dear, then bought; not twice; and not by editing records.
	alice.must(400, "POST", "/api/hearth/shop/buy", map[string]any{"item": "crown"})
	bob.must(200, "POST", "/api/hearth/shop/buy", map[string]any{"item": "bowtie"})
	alice.must(400, "POST", "/api/hearth/shop/buy", map[string]any{"item": "bowtie"})
	alice.must(404, "POST", "/api/hearth/shop/buy", map[string]any{"item": "jetpack"})
	alice.deny("POST", "/api/collections/purchases/records", map[string]any{"household": hid, "item": "beret", "price": 0})
	if got := pawsNow(); got != 4 {
		t.Fatalf("pot after the bow tie: %v, want 4", got)
	}

	// Milo wears it; giving it to Haku takes it off Milo.
	alice.must(400, "POST", "/api/hearth/shop/wear", map[string]any{"cat": "milo", "item": "beret"})
	alice.must(200, "POST", "/api/hearth/shop/wear", map[string]any{"cat": "milo", "item": "bowtie"})
	g := alice.must(200, "GET", "/api/hearth/game", nil)
	if w := g["wardrobe"].(map[string]any)["milo"].(map[string]any); w["outfit"] != "bowtie" {
		t.Fatalf("wardrobe %v", g["wardrobe"])
	}
	alice.must(200, "POST", "/api/hearth/shop/wear", map[string]any{"cat": "haku", "item": "bowtie"})
	w := alice.must(200, "GET", "/api/hearth/game", nil)["wardrobe"].(map[string]any)
	if w["milo"].(map[string]any)["outfit"] != "" || w["haku"].(map[string]any)["outfit"] != "bowtie" {
		t.Fatalf("moved: %v", w)
	}
	alice.must(200, "POST", "/api/hearth/shop/wear", map[string]any{"cat": "haku", "item": "", "kind": "outfit"})
	alice.deny("PATCH", "/api/collections/households/records/"+hid, map[string]any{"wardrobe": map[string]any{"haku": map[string]string{"outfit": "crown"}}})

	// What's for sale, and who's wearing what, comes with the game.
	for _, it := range alice.must(200, "GET", "/api/hearth/game", nil)["shop"].([]any) {
		item := it.(map[string]any)
		if item["id"] == "bowtie" && (item["owned"] != true || item["wornBy"] != nil) {
			t.Fatalf("bow tie %v", item)
		}
		if item["id"] == "crown" && item["owned"] == true {
			t.Fatalf("crown free without treats: %v", item)
		}
	}
}

func anyStrings(v any) []string {
	var out []string
	if xs, ok := v.([]any); ok {
		for _, x := range xs {
			out = append(out, x.(string))
		}
	}
	return out
}
