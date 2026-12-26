package hearth

import (
	"bytes"
	"encoding/binary"
	"fmt"
	"hash/crc32"
	"io"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/pocketbase/pocketbase/core"
)

func TestAisles(t *testing.T) {
	for name, want := range map[string]string{
		"Bananas": "Fruit & veg", "2 red onions": "Fruit & veg", "sourdough loaf": "Bakery", "Semi-skimmed milk": "Dairy & eggs",
		"free range eggs": "Dairy & eggs", "chicken thighs": "Meat & fish", "tomato sauce": "Cupboard", "ice cream": "Frozen",
		"frozen peas": "Frozen", "milk chocolate": "Snacks & sweets", "toilet paper": "Household", "toothpaste": "Personal care",
		"orange juice": "Drinks", "peanut butter": "Cupboard", "birthday card": "Other",
	} {
		if got := Aisle(name); got != want {
			t.Errorf("Aisle(%q) = %q, want %q", name, got, want)
		}
	}
}

func TestParseIngredientLine(t *testing.T) {
	for line, want := range map[string]Ingredient{
		"2 cups plain flour":    {"2 cups", "plain flour"},
		"1½ tbsp olive oil":     {"1½ tbsp", "olive oil"},
		"200g butter, softened": {"200g", "butter, softened"},
		"3-4 cloves garlic":     {"3-4 cloves", "garlic"},
		"a pinch of salt":       {"a pinch", "salt"},
		"1/2 tsp ground cumin":  {"1/2 tsp", "ground cumin"},
		"Fresh basil, to serve": {"", "Fresh basil, to serve"},
		"4 eggs":                {"4", "eggs"},
	} {
		if got := ParseIngredientLine(line); got != want {
			t.Errorf("%q: got %+v, want %+v", line, got, want)
		}
	}
}

const recipePage = `<!doctype html><html><head><title>Best dal</title>
<script type="application/ld+json">{"@context":"https://schema.org","@type":"WebSite","name":"Food blog"}</script>
<script type="application/ld+json">
{"@context":"https://schema.org","@graph":[{"@type":"Organization","name":"Blog"},
 {"@type":["Recipe"],"name":"Red lentil dal","description":"<p>A weeknight &amp; cosy dal.</p>",
  "image":[{"@type":"ImageObject","url":"/img/dal.jpg"}],"recipeYield":["4","4 servings"],
  "recipeIngredient":["250g red lentils","1 tbsp oil","2 cloves garlic, crushed","Salt"],
  "recipeInstructions":[{"@type":"HowToSection","name":"Dal","itemListElement":[
     {"@type":"HowToStep","text":"Rinse the lentils."},{"@type":"HowToStep","text":"Simmer for 20 minutes."}]},
     {"@type":"HowToStep","text":"Season and serve."}],
  "recipeCategory":"Dinner","recipeCuisine":["Indian"],"keywords":"lentils, vegan, quick"}]}
</script></head><body>…</body></html>`

func TestRecipeFromPage(t *testing.T) {
	base, _ := url.Parse("https://food.example/dal/")
	r, image := RecipeFromPage([]byte(recipePage), base)
	if r == nil {
		t.Fatal("no recipe")
	}
	if r.Title != "Red lentil dal" || r.Description != "A weeknight & cosy dal." || r.Servings != "4 servings" {
		t.Errorf("%+v", r)
	}
	if len(r.Ingredients) != 4 || r.Ingredients[0] != (Ingredient{"250g", "red lentils"}) || r.Ingredients[3].Name != "Salt" {
		t.Errorf("ingredients %+v", r.Ingredients)
	}
	if strings.Join(r.Steps, "|") != "Rinse the lentils.|Simmer for 20 minutes.|Season and serve." {
		t.Errorf("steps %q", r.Steps)
	}
	if strings.Join(r.Tags, ",") != "dinner,indian,lentils,vegan,quick" {
		t.Errorf("tags %q", r.Tags)
	}
	if image != "https://food.example/img/dal.jpg" {
		t.Errorf("image %q", image)
	}
	if r, _ := RecipeFromPage([]byte(`<html><p>Just a blog post</p></html>`), base); r != nil {
		t.Error("a page without a recipe")
	}
	// Instructions as one block of text.
	page := `<script type="application/ld+json">{"@type":"Recipe","name":"Toast","recipeIngredient":["bread"],"recipeInstructions":"Toast it.\nButter it."}</script>`
	if r, _ := RecipeFromPage([]byte(page), base); r == nil || len(r.Steps) != 2 {
		t.Errorf("text instructions: %+v", r)
	}
}

func TestImportRefusesTheHomeNetwork(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) { io.WriteString(w, recipePage) }))
	defer srv.Close()
	if _, _, err := fetch(t.Context(), srv.URL, 1<<20); err == nil || !strings.Contains(err.Error(), "private network") {
		t.Fatalf("fetched %s: %v", srv.URL, err)
	}
}

// The new routes, end to end: aisles, quick add, use it up, a recipe from a
// link, at the shop, and last week's recap.
func TestShoppingAndCookingExtras(t *testing.T) {
	// ntfy, standing in.
	var mu sync.Mutex
	var news []string
	ntfy := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		b, _ := io.ReadAll(r.Body)
		mu.Lock()
		news = append(news, r.URL.Query().Get("title")+" | "+string(b))
		mu.Unlock()
	}))
	defer ntfy.Close()
	// The recipe site, reached without the home-network check.
	site := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/img/dal.jpg" {
			w.WriteHeader(404)
			return
		}
		io.WriteString(w, recipePage)
	}))
	defer site.Close()
	old := importClient
	importClient = site.Client()
	defer func() { importClient = old }()

	app, srv := serverWithApp(t, nil, Config{AllowSignup: true, NtfyURL: ntfy.URL + "/hearth"})
	alice := signUp(t, srv.URL, "Alice")
	bob := signUp(t, srv.URL, "Bob")
	house := alice.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Home"})
	hid := house["id"].(string)
	bob.must(200, "POST", "/api/hearth/join", map[string]any{"code": house["invite_code"]})
	weekly := alice.must(200, "POST", "/api/collections/lists/records", map[string]any{"household": hid, "owner": alice.id, "name": "Weekly", "shared": true})["id"].(string)
	secret := alice.must(200, "POST", "/api/collections/lists/records", map[string]any{"household": hid, "owner": alice.id, "name": "Gifts", "shared": false})["id"].(string)

	// Aisles, from the name, through either way of adding.
	alice.must(204, "POST", "/api/hearth/lists/"+weekly+"/add", map[string]any{"ingredients": []any{map[string]any{"name": "milk"}, map[string]any{"name": "bananas"}}})
	alice.must(200, "POST", "/api/collections/items/records", map[string]any{"list": weekly, "name": "Bread"})
	aisles := map[string]string{}
	for _, it := range alice.items("/api/collections/items/records") {
		aisles[it["name"].(string)] = it["aisle"].(string)
	}
	if aisles["milk"] != "Dairy & eggs" || aisles["bananas"] != "Fruit & veg" || aisles["Bread"] != "Bakery" {
		t.Errorf("aisles %v", aisles)
	}

	// Quick add: things bought twice or more, not what's on the list now,
	// and nothing from a private list.
	for i := 0; i < 2; i++ {
		alice.must(204, "POST", "/api/hearth/lists/"+secret+"/add", map[string]any{"ingredients": []any{map[string]any{"name": "perfume"}}})
		for _, it := range alice.items("/api/collections/items/records?filter=" + urlq(`list="`+weekly+`"`)) {
			alice.must(204, "DELETE", "/api/collections/items/records/"+it["id"].(string), nil)
		}
		alice.must(204, "POST", "/api/hearth/lists/"+weekly+"/add", map[string]any{"ingredients": []any{map[string]any{"name": "milk"}, map[string]any{"name": "coffee"}}})
	}
	alice.must(204, "POST", "/api/hearth/lists/"+weekly+"/add", map[string]any{"ingredients": []any{map[string]any{"name": "eggs"}}})
	var quick []FrequentItem
	alice.getJSON("/api/hearth/frequent", &quick)
	var got []string
	for _, q := range quick {
		got = append(got, q.Name)
	}
	if names := fmt.Sprint(got); !strings.Contains(names, "milk") || !strings.Contains(names, "coffee") || strings.Contains(names, "perfume") || strings.Contains(names, "eggs") {
		t.Errorf("frequent %v", quick)
	}
	alice.getJSON("/api/hearth/frequent?list="+weekly, &quick)
	if len(quick) != 0 {
		t.Errorf("milk and coffee are on the list already: %v", quick)
	}

	// Use it up.
	alice.must(200, "POST", "/api/collections/recipes/records", map[string]any{"household": hid, "title": "Spinach omelette", "created_by": alice.id,
		"ingredients": []map[string]string{{"name": "eggs"}, {"name": "spinach"}, {"name": "salt"}, {"name": "feta"}}})
	alice.must(200, "POST", "/api/collections/recipes/records", map[string]any{"household": hid, "title": "Pancakes", "created_by": alice.id,
		"ingredients": []map[string]string{{"name": "eggs"}, {"name": "flour"}, {"name": "milk"}}})
	var ideas []UseUpRecipe
	alice.getJSON("/api/hearth/use-up?have="+url.QueryEscape("Spinach, egg"), &ideas)
	if len(ideas) != 2 || ideas[0].Title != "Spinach omelette" || fmt.Sprint(ideas[0].Missing) != "[feta]" {
		t.Errorf("use up %+v", ideas)
	}

	// A recipe from a link (the picture isn't there: no photo, still a recipe).
	r := alice.must(200, "POST", "/api/hearth/import", map[string]any{"url": site.URL + "/dal"})
	if r["title"] != "Red lentil dal" || len(r["ingredients"].([]any)) != 4 || r["source"] != "link" {
		t.Errorf("import %v", r)
	}
	alice.must(400, "POST", "/api/hearth/import", map[string]any{"url": "file:///etc/passwd"})

	// At the shop: the others hear of it, once every ten minutes at most.
	if r := bob.must(200, "POST", "/api/hearth/at-shop", map[string]any{"list": weekly}); r["sent"] != true {
		t.Errorf("at shop %v", r)
	}
	if r := bob.must(200, "POST", "/api/hearth/at-shop", map[string]any{"list": weekly}); r["sent"] != false {
		t.Errorf("at shop twice %v", r)
	}
	bob.must(200, "POST", "/api/hearth/pantry/flag", map[string]any{"name": "Crème fraîche"})
	deadline := time.Now().Add(5 * time.Second)
	for {
		mu.Lock()
		got := strings.Join(news, "\n")
		mu.Unlock()
		if strings.Contains(got, "Home: Bob is at the shop | Need anything? Add it to Weekly in Hearth now.") && strings.Contains(got, "Home: Crème fraîche ran out") {
			break
		}
		if time.Now().After(deadline) {
			t.Fatalf("news: %q", got)
		}
		time.Sleep(50 * time.Millisecond)
	}

	// Last week's recap, in the game.
	g := alice.must(200, "GET", "/api/hearth/game", nil)
	if g["recap"] != nil {
		t.Errorf("no recap before a week has passed: %v", g["recap"])
	}
	lastWeek := weekStart(time.Now()).AddDate(0, 0, -5)
	col, _ := app.FindCollectionByNameOrId("activity")
	for _, p := range []struct {
		user string
		pts  int
	}{{alice.id, 4}, {bob.id, 9}} {
		rec := core.NewRecord(col)
		rec.Set("household", hid)
		rec.Set("user", p.user)
		rec.Set("kind", kindCooked)
		rec.Set("points", p.pts)
		if err := app.Save(rec); err != nil {
			t.Fatal(err)
		}
		if _, err := app.DB().NewQuery("UPDATE activity SET created = {:at} WHERE id = {:id}").Bind(map[string]any{"at": lastWeek.UTC().Format("2006-01-02 15:04:05.000Z"), "id": rec.Id}).Execute(); err != nil {
			t.Fatal(err)
		}
	}
	recap := alice.must(200, "GET", "/api/hearth/game", nil)["recap"].(map[string]any)
	if recap["cooked"] != 2.0 || recap["points"] != 13.0 || recap["star"] != "Bob" {
		t.Errorf("recap %v", recap)
	}
}

// A small file that claims a gigantic picture is turned away before decoding.
func TestHugePictureRefused(t *testing.T) {
	// A PNG whose header says 60000 x 60000; what follows hardly matters.
	var buf bytes.Buffer
	buf.WriteString("\x89PNG\r\n\x1a\n")
	ihdr := []byte("IHDR\x00\x00\xea\x60\x00\x00\xea\x60\x08\x02\x00\x00\x00")
	binary.Write(&buf, binary.BigEndian, uint32(len(ihdr)-4))
	buf.Write(ihdr)
	binary.Write(&buf, binary.BigEndian, crc32.ChecksumIEEE(ihdr))
	buf.Write(make([]byte, 64))
	if _, err := prepareImage(&buf, maxEdge); err == nil || !strings.Contains(err.Error(), "too large") {
		t.Fatalf("got %v", err)
	}
}

func TestStapleEmoji(t *testing.T) {
	for name, want := range map[string]string{
		"Olive oil": "🫒", "oat milk": "🥛", "eggs": "🥚", "Cat food": "🐱", "toilet paper": "🧻", "coffee beans": "☕",
		"Coffee": "☕", "chopped tomatoes": "🥫", "basmati rice": "🍚", "kitchen foil": "🧽", "birthday candles": "🕯️",
		"gift wrap": "🎁", "screws": "🛒", "Tortilla wraps": "🫓", "green tea": "🫖",
	} {
		if got := Emoji(name); got != want {
			t.Errorf("Emoji(%q) = %q, want %q", name, got, want)
		}
	}
}

// A new staple gets an emoji; anyone in the household can pick another.
func TestStapleEmojiThroughTheAPI(t *testing.T) {
	srv := server(t, nil, Config{AllowSignup: true})
	alice := signUp(t, srv.URL, "Alice")
	alice.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Home"})
	item := alice.must(200, "POST", "/api/hearth/pantry/flag", map[string]any{"name": "Olive oil"})
	if item["icon"] != "🫒" {
		t.Fatalf("flagged %v", item)
	}
	staple := alice.must(200, "POST", "/api/hearth/pantry/staple", map[string]any{"name": "Cat food"})
	if staple["icon"] != "🐱" {
		t.Fatalf("staple %v", staple)
	}
	r := alice.must(200, "PATCH", "/api/collections/pantry/records/"+staple["id"].(string), map[string]any{"icon": "🐟"})
	if r["icon"] != "🐟" {
		t.Errorf("changed %v", r)
	}
	alice.must(400, "PATCH", "/api/collections/pantry/records/"+staple["id"].(string), map[string]any{"icon": strings.Repeat("x", 40)})
}
