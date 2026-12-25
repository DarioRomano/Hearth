package hearth

import (
	"testing"
	"time"
)

func TestScaleAndSum(t *testing.T) {
	for _, c := range []struct {
		q    string
		by   float64
		want string
	}{
		// The same as the apps do (web/src/lib/cooking.test.ts).
		{"200g", 1.5, "300g"}, {"1/2 tsp", 2, "1 tsp"}, {"1½ cups", 2, "3 cups"}, {"1-2 tbsp", 2, "2-4 tbsp"},
		{"3 cloves", 0.5, "1½ cloves"}, {"1 1/2 cups", 2, "3 cups"}, {"400 ml", 0.75, "300 ml"}, {"a pinch", 2, "a pinch"},
		{"2", 1, "2"}, {"0,5 l", 3, "1½ l"},
		// The pack's size stays; and a little is never nothing.
		{"2 x 400g", 0.5, "1 x 400g"}, {"1 (400g) tin", 2, "2 (400g) tin"}, {"200 g (7 oz)", 2, "400 g (14 oz)"}, {"⅛ tsp", 0.25, "0.1 tsp"},
	} {
		if got := ScaleQuantity(c.q, c.by); got != c.want {
			t.Errorf("%q by %v: %q, want %q", c.q, c.by, got, c.want)
		}
	}
	for _, c := range []struct {
		in   []string
		want string
	}{
		{[]string{"200 g", "300g"}, "500 g"}, {[]string{"1", "½"}, "2"}, {[]string{"½"}, "1"}, {[]string{"1 clove", "2 cloves"}, "3 cloves"},
		{[]string{"½ tsp", "¼ tsp"}, "¾ tsp"}, {[]string{"1½ tins"}, "2 tins"}, {[]string{"½ tins"}, "1 tin"}, {[]string{"1 bunch", "1 bunch"}, "2 bunches"}, {[]string{"3¼ cloves"}, "4 cloves"}, {[]string{"1½ Tin"}, "2 Tins"}, {[]string{"2", "100 g", "1"}, "3 + 100 g"},
		{[]string{"", "a pinch"}, "a pinch"}, {[]string{"1-2", "1"}, "1-2 + 1"}, {nil, ""},
	} {
		if got := sumQuantities(c.in); got != c.want {
			t.Errorf("%q: %q, want %q", c.in, got, c.want)
		}
	}
}

func TestBuyNameAndServings(t *testing.T) {
	for in, want := range map[string]string{
		"garlic, finely chopped": "garlic", "parmesan (grated), to serve": "parmesan", "tomatoes, tinned": "tomatoes, tinned",
		"onions": "onions", "butter (at room temperature)": "butter", "chicken (boneless)": "chicken (boneless)", "salt, to taste": "salt",
		", chopped": ", chopped",
	} {
		if got := buyName(in); got != want {
			t.Errorf("%q: %q, want %q", in, got, want)
		}
	}
	for in, want := range map[string]int{
		"4": 4, "Serves 4-6": 4, "2 people": 2, "4 Portionen": 4, "per 4 persone": 4, "12 pancakes": 0, "": 0, "1 loaf": 0, "4 servings": 4, "Makes 24": 0,
	} {
		if got := peopleServed(in); got != want {
			t.Errorf("%q: %d, want %d", in, got, want)
		}
	}
}

func TestShopForTheWeek(t *testing.T) {
	srv := server(t, nil, Config{AllowSignup: true})
	alice := signUp(t, srv.URL, "Alice")
	bob := signUp(t, srv.URL, "Bob")
	eve := signUp(t, srv.URL, "Eve")
	house := alice.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Home"})
	hid := house["id"].(string)
	bob.must(200, "POST", "/api/hearth/join", map[string]any{"code": house["invite_code"]})
	eve.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Elsewhere"})

	monday := weekStart(time.Now()).AddDate(0, 0, 7) // next week
	day := func(i int) string { return monday.AddDate(0, 0, i).Format(dayFormat) }
	dinner := func(date, title, serves string, ings ...Ingredient) string {
		r := alice.must(200, "POST", "/api/collections/recipes/records", map[string]any{
			"household": hid, "title": title, "servings": serves, "ingredients": ings, "created_by": alice.id,
		})
		return alice.must(200, "POST", "/api/collections/meals/records", map[string]any{
			"household": hid, "day": date, "title": title, "added_by": alice.id, "recipe": r["id"],
		})["id"].(string)
	}
	soup := dinner(day(0), "Soup", "4", Ingredient{"2", "onions, chopped"}, Ingredient{"1 l", "water"}, Ingredient{"400 g", "lentils"}, Ingredient{"2 tbsp", "olive oil"})
	curry := dinner(day(1), "Curry", "2", Ingredient{"1", "onion"}, Ingredient{"200 g", "rice"}, Ingredient{"1 tin", "chickpeas"})
	bread := dinner(day(2), "Focaccia", "1 loaf", Ingredient{"500 g", "flour"}, Ingredient{"3 tbsp", "olive oil"})
	dinner(day(3), "Roast", "4", Ingredient{"1", "chicken"})
	dinner(weekStart(time.Now()).AddDate(0, 0, -1).Format(dayFormat), "Eaten", "2", Ingredient{"1", "fish"})

	// Olive oil is at home; rice was, but ran out. Bob is away on Tuesday, both on Thursday.
	alice.must(200, "POST", "/api/hearth/pantry/staple", map[string]any{"name": "Olive oil"})
	alice.must(200, "POST", "/api/hearth/pantry/flag", map[string]any{"name": "Rice"})
	away := func(date string, who ...string) {
		alice.must(200, "POST", "/api/collections/events/records", map[string]any{
			"household": hid, "title": "Trip", "start": date + " 00:00:00.000Z", "all_day": true, "away": true, "who": who, "created_by": alice.id,
		})
	}
	away(day(1), bob.id)
	away(day(3))
	list := alice.must(200, "POST", "/api/collections/lists/records", map[string]any{"household": hid, "name": "Weekly", "owner": alice.id, "shared": true})["id"].(string)

	preview := func(body map[string]any) (map[string]map[string]any, map[string]map[string]any) {
		t.Helper()
		if body["from"] == nil {
			body["from"] = day(0)
		}
		out := bob.must(200, "POST", "/api/hearth/plan/shop/preview", body)
		meals, items := map[string]map[string]any{}, map[string]map[string]any{}
		for _, m := range out["meals"].([]any) {
			meals[m.(map[string]any)["title"].(string)] = m.(map[string]any)
		}
		for _, i := range out["items"].([]any) {
			items[i.(map[string]any)["key"].(string)] = i.(map[string]any)
		}
		return meals, items
	}
	want := func(items map[string]map[string]any, key, quantity, state string) {
		t.Helper()
		if i := items[key]; i == nil || i["quantity"] != quantity || i["state"] != state {
			t.Errorf("%s: %v, want %q %s", key, i, quantity, state)
		}
	}

	meals, items := preview(map[string]any{"list": list})
	if m := meals["Soup"]; m["people"] != 2.0 || m["serves"] != 4.0 || len(m["away"].([]any)) != 0 {
		t.Errorf("soup %v", m)
	}
	if m := meals["Curry"]; m["people"] != 1.0 || m["away"].([]any)[0] != "Bob" {
		t.Errorf("curry %v", m)
	}
	if m := meals["Focaccia"]; m["serves"] != 0.0 || m["people"] != 2.0 {
		t.Errorf("focaccia %v", m)
	}
	if m := meals["Roast"]; m["people"] != 0.0 || m["home"] != 0.0 {
		t.Errorf("roast %v", m)
	}
	want(items, "onion", "2", shopBuy) // half of 2, and half of 1: one and a half
	want(items, "lentil", "200 g", shopBuy)
	want(items, "rice", "100 g", shopBuy)
	want(items, "chickpea", "1 tin", shopBuy)
	want(items, "flour", "500 g", shopBuy) // doesn't say how many it serves
	want(items, "olive oil", "4 tbsp", shopHome)
	want(items, "water", "½ l", shopHome)
	if items["chicken"] != nil {
		t.Errorf("shops for a dinner nobody is home for: %v", items["chicken"])
	}
	if items["onion"]["name"] != "onions" || items["onion"]["aisle"] != "Fruit & veg" || len(items["onion"]["recipes"].([]any)) != 2 {
		t.Errorf("onion %v", items["onion"])
	}

	// Guests on Monday, nothing for the curry or the focaccia.
	_, items = preview(map[string]any{"people": map[string]int{soup: 6, curry: 0, bread: 0}})
	want(items, "onion", "3", shopBuy)
	want(items, "lentil", "600 g", shopBuy)
	if items["rice"] != nil || items["flour"] != nil {
		t.Errorf("left out dinners are shopped for: %v", items)
	}

	// Dinners before today need no shopping.
	if meals, _ := preview(map[string]any{"from": weekStart(time.Now()).AddDate(0, 0, -7).Format(dayFormat)}); len(meals) != 0 {
		t.Errorf("last week: %v", meals)
	}

	// Only what was ticked goes on, joined to what's there.
	alice.must(204, "POST", "/api/hearth/lists/"+list+"/add", map[string]any{"ingredients": []Ingredient{{"1", "onion"}}})
	out := bob.must(200, "POST", "/api/hearth/plan/shop", map[string]any{"from": day(0), "list": list, "items": []map[string]any{
		{"name": "onions", "quantity": "2", "recipes": []string{"Soup", "Curry"}}, {"name": "lentils", "quantity": "200 g", "recipes": []string{"Soup"}},
	}})
	if out["meals"] != 2.0 || out["items"] != 2.0 {
		t.Errorf("shop %v", out)
	}
	on := func() map[string]map[string]any {
		got := map[string]map[string]any{}
		for _, i := range alice.items("/api/collections/items/records?perPage=100&filter=" + urlq(`list = "`+list+`"`)) {
			got[Key(i["name"].(string))] = i
		}
		return got
	}
	got := on()
	if len(got) != 2 || got["onion"]["quantity"] != "1 + 2" || got["onion"]["recipe_title"] != "Soup, Curry" || got["lentil"]["quantity"] != "200 g" {
		t.Errorf("list %v", got)
	}
	// Next time those are known to be on it, ticked off or not; the rest still needs buying.
	alice.must(200, "PATCH", "/api/collections/items/records/"+got["lentil"]["id"].(string), map[string]any{"checked": true})
	_, items = preview(map[string]any{"list": list})
	want(items, "onion", "2", shopListed)
	want(items, "lentil", "200 g", shopListed)
	want(items, "rice", "100 g", shopBuy)

	// An app that doesn't preview gets what the preview would tick.
	bob.must(200, "POST", "/api/hearth/plan/shop", map[string]any{"from": day(0), "list": list})
	got = on()
	if len(got) != 5 || got["olive oil"] != nil || got["onion"]["quantity"] != "1 + 2" || got["rice"]["quantity"] != "100 g" {
		t.Errorf("without a preview: %v", got)
	}
	// Ticking nothing adds nothing.
	if out := bob.must(200, "POST", "/api/hearth/plan/shop", map[string]any{"from": day(0), "list": list, "items": []any{}}); out["items"] != 0.0 {
		t.Errorf("nothing: %v", out)
	}

	// Another household's list, and a private one, stay out of reach.
	secret := alice.must(200, "POST", "/api/collections/lists/records", map[string]any{"household": hid, "name": "Secret", "owner": alice.id, "shared": false})["id"]
	for _, path := range []string{"/api/hearth/plan/shop", "/api/hearth/plan/shop/preview"} {
		eve.must(404, "POST", path, map[string]any{"from": day(0), "list": list})
		bob.must(404, "POST", path, map[string]any{"from": day(0), "list": secret})
	}
}
