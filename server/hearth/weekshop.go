package hearth

import (
	"fmt"
	"math"
	"net/http"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"
)

// "Shop for the week": what the dinners on the plan need, worked out for who
// is home (the calendar knows who's away), without what the household keeps in
// stock or put on the list before. The apps show it for checking first
// (POST /plan/shop/preview), then send back what was ticked (POST /plan/shop).

// ShopMeal is a dinner the shopping is for.
type ShopMeal struct {
	ID     string `json:"id"`
	Date   string `json:"date"`
	Title  string `json:"title"`
	Recipe string `json:"recipe"`
	// Serves is how many the recipe is written for; 0 when it doesn't say,
	// and then its amounts are left as written.
	Serves int `json:"serves"`
	// People is how many to shop for; 0 leaves the dinner out.
	People int `json:"people"`
	// Home is how many of the household are home that evening, Away who isn't.
	Home int      `json:"home"`
	Away []string `json:"away"`
}

// What the preview says about an ingredient. Only "buy" starts ticked.
const (
	shopBuy    = "buy"
	shopHome   = "home"   // a staple in stock
	shopListed = "listed" // put on the list for the same recipe before
)

// WeekItem is one thing the week needs, added up over its dinners.
type WeekItem struct {
	Key      string   `json:"key"`
	Name     string   `json:"name"`
	Quantity string   `json:"quantity"`
	Aisle    string   `json:"aisle"`
	Recipes  []string `json:"recipes"`
	State    string   `json:"state"`
}

// WeekShop is the week's shopping, for checking before it goes on a list.
type WeekShop struct {
	Meals []ShopMeal `json:"meals"`
	Items []WeekItem `json:"items"`
}

type weekShopBody struct {
	From string `json:"from"`
	List string `json:"list"`
	// Days limits it to some days (2026-12-08...); all of the week when empty.
	Days []string `json:"days"`
	// People says how many to shop for, by meal id, where it isn't who's home.
	People map[string]int `json:"people"`
	// Items is what was ticked in the preview. Without it (older apps),
	// everything the preview would tick is added.
	Items *[]WeekItem `json:"items"`
}

const maxDiners = 40

// ownList finds a list the signed-in person may add to.
func ownList(e *core.RequestEvent, hid, id string) (*core.Record, error) {
	list, err := e.App.FindRecordById("lists", id)
	if err != nil || list.GetString("household") != hid ||
		(!list.GetBool("shared") && list.GetString("owner") != e.Auth.Id) {
		return nil, e.NotFoundError("List not found.", nil)
	}
	return list, nil
}

// previewShop works the week's shopping out without adding anything. The list
// may be left out, for one that isn't made yet.
func previewShop(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	var body weekShopBody
	if err := e.BindBody(&body); err != nil {
		return e.BadRequestError("Invalid body.", err)
	}
	from, err := weekFrom(body.From)
	if err != nil {
		return e.BadRequestError(err.Error(), nil)
	}
	if body.List != "" {
		if _, err := ownList(e, hid, body.List); err != nil {
			return err
		}
	}
	week, err := weekShop(e.App, hid, from, body, time.Now())
	if err != nil {
		return e.InternalServerError("Couldn't work out the shopping.", err)
	}
	return e.JSON(http.StatusOK, week)
}

// shopPlan puts the week's shopping on a list, merged with what's on it already.
func shopPlan(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	var body weekShopBody
	if err := e.BindBody(&body); err != nil {
		return e.BadRequestError("Invalid body.", err)
	}
	from, err := weekFrom(body.From)
	if err != nil {
		return e.BadRequestError(err.Error(), nil)
	}
	list, err := ownList(e, hid, body.List)
	if err != nil {
		return err
	}
	var items []WeekItem
	if body.Items != nil {
		items = *body.Items
		if len(items) > 500 {
			return e.BadRequestError("That's too much for one list.", nil)
		}
	} else {
		week, err := weekShop(e.App, hid, from, body, time.Now())
		if err != nil {
			return e.InternalServerError("Couldn't work out the shopping.", err)
		}
		for _, it := range week.Items {
			if it.State == shopBuy {
				items = append(items, it)
			}
		}
	}
	var add []recipeIngredient
	recipes := map[string]bool{}
	for _, it := range items {
		if Key(it.Name) == "" {
			continue
		}
		add = append(add, recipeIngredient{Ingredient{Name: it.Name, Quantity: it.Quantity}, strings.Join(it.Recipes, ", ")})
		for _, r := range it.Recipes {
			recipes[r] = true
		}
	}
	if len(add) > 0 {
		if err := e.App.RunInTransaction(func(tx core.App) error { return mergeAllIntoList(tx, list, add, e.Auth.Id) }); err != nil {
			return e.InternalServerError("Couldn't add to the list.", err)
		}
		awardOnce(e.App, hid, e.Auth.Id, kindAdded, 5, fmt.Sprintf("the week's shopping (%d meals)", len(recipes)), "week:"+from.Format(dayFormat))
	}
	return e.JSON(http.StatusOK, map[string]int{"meals": len(recipes), "items": len(add)})
}

// weekShop works out what the week's dinners need from today on: dinners
// already eaten need no shopping.
func weekShop(app core.App, hid string, from time.Time, body weekShopBody, now time.Time) (*WeekShop, error) {
	plan, err := buildPlan(app, hid, from)
	if err != nil {
		return nil, err
	}
	events, err := calendarDays(app, hid, from, from.AddDate(0, 0, 7), false)
	if err != nil {
		return nil, err
	}
	away := AwayOn(events)
	users, err := app.FindAllRecords("users", dbx.HashExp{"household": hid})
	if err != nil {
		return nil, err
	}
	pantry, err := app.FindAllRecords("pantry", dbx.HashExp{"household": hid, "out_of_stock": false})
	if err != nil {
		return nil, err
	}
	stocked := map[string]bool{}
	for _, p := range pantry {
		stocked[p.GetString("key")] = true
	}
	listed := func(key, recipe string) bool { return false }
	if body.List != "" {
		if listed, err = listedFor(app, body.List, now); err != nil {
			return nil, err
		}
	}
	only := map[string]bool{}
	for _, d := range body.Days {
		only[d] = true
	}

	out := &WeekShop{Meals: []ShopMeal{}, Items: []WeekItem{}}
	var needs []need
	today := now.In(time.Local).Format(dayFormat)
	for _, d := range plan.Days {
		m := d.chosenMeal()
		if m == nil || m.Recipe == "" || d.Date < today || (len(only) > 0 && !only[d.Date]) {
			continue
		}
		r, err := app.FindRecordById("recipes", m.Recipe)
		if err != nil {
			continue
		}
		var ings []Ingredient
		_ = r.UnmarshalJSONField("ingredients", &ings)
		if len(ings) == 0 {
			continue
		}
		meal := ShopMeal{ID: m.ID, Date: d.Date, Title: r.GetString("title"), Recipe: m.Recipe, Serves: peopleServed(r.GetString("servings")), Away: []string{}}
		gone := map[string]bool{}
		for _, n := range away[d.Date] {
			gone[n] = true
		}
		for _, u := range users {
			if n := nameOf(u); gone["Everyone"] || gone[n] {
				meal.Away = append(meal.Away, n)
			} else {
				meal.Home++
			}
		}
		sort.Strings(meal.Away)
		meal.People = meal.Home
		if n, ok := body.People[m.ID]; ok {
			meal.People = max(0, min(n, maxDiners))
		}
		out.Meals = append(out.Meals, meal)
		if meal.People == 0 {
			continue
		}
		factor := 1.0
		if meal.Serves > 0 {
			factor = float64(meal.People) / float64(meal.Serves)
		}
		for _, ing := range ings {
			needs = append(needs, need{ing, factor, meal.Title})
		}
	}
	out.Items = addUp(needs, stocked, listed)
	return out, nil
}

func (d PlanDay) chosenMeal() *PlanMeal {
	for i := range d.Meals {
		if d.Meals[i].ID == d.Chosen {
			return &d.Meals[i]
		}
	}
	return nil
}

// listedFor tells whether something was put on the list for a recipe before,
// so shopping for the week twice doesn't buy it twice. Things ticked off count
// for a week: after that they're from an earlier shop nobody cleared away.
func listedFor(app core.App, list string, now time.Time) (func(key, recipe string) bool, error) {
	items, err := app.FindAllRecords("items", dbx.HashExp{"list": list})
	if err != nil {
		return nil, err
	}
	titles := map[string]string{}
	for _, it := range items {
		if it.GetBool("checked") && now.Sub(it.GetDateTime("updated").Time()) > 7*24*time.Hour {
			continue
		}
		titles[Key(it.GetString("name"))] += ", " + it.GetString("recipe_title") + ", "
	}
	return func(key, recipe string) bool { return strings.Contains(titles[key], ", "+recipe+", ") }, nil
}

// need is an ingredient of one dinner, and how much of it to cook.
type need struct {
	Ingredient
	factor float64
	recipe string
}

// addUp adds the dinners' ingredients up into one row each. What is on the
// list already for one dinner is left out of the amount for the others.
func addUp(needs []need, stocked map[string]bool, listed func(key, recipe string) bool) []WeekItem {
	type row struct {
		WeekItem
		open, done []string // amounts still to buy, and those on the list already
		from       []string // the recipes the open amounts are for
	}
	rows := map[string]*row{}
	var order []string
	for _, n := range needs {
		name := buyName(n.Name)
		key := Key(name)
		if key == "" {
			continue
		}
		r := rows[key]
		if r == nil {
			r = &row{WeekItem: WeekItem{Key: key, Name: name, Aisle: Aisle(name), Recipes: []string{}}}
			rows[key] = r
			order = append(order, key)
		}
		if !contains(r.Recipes, n.recipe) {
			r.Recipes = append(r.Recipes, n.recipe)
		}
		amount := ScaleQuantity(strings.TrimSpace(n.Quantity), n.factor)
		if listed(key, n.recipe) {
			r.done = append(r.done, amount)
			continue
		}
		r.open = append(r.open, amount)
		if !contains(r.from, n.recipe) {
			r.from = append(r.from, n.recipe)
		}
	}
	out := make([]WeekItem, 0, len(order))
	for _, key := range order {
		r := rows[key]
		it := r.WeekItem
		amounts := r.open
		switch {
		case stocked[key] || fromTheTap[key]:
			it.State, amounts = shopHome, append(r.open, r.done...)
		case len(r.open) == 0:
			it.State, amounts = shopListed, r.done
		default:
			it.State, it.Recipes = shopBuy, r.from
		}
		it.Quantity = shorten(sumQuantities(amounts), 100)
		out = append(out, it)
	}
	return out
}

func contains(all []string, s string) bool {
	for _, x := range all {
		if x == s {
			return true
		}
	}
	return false
}

// shorten keeps a text within what its field holds.
func shorten(s string, n int) string {
	if utf8.RuneCountInString(s) <= n {
		return s
	}
	return strings.TrimSpace(string([]rune(s)[:n-1])) + "…"
}

// fromTheTap is never bought for a recipe.
var fromTheTap = map[string]bool{}

func init() {
	for _, w := range []string{"water", "tap water", "cold water", "warm water", "lukewarm water", "hot water", "boiling water", "iced water", "ice water", "pasta water", "cooking water"} {
		fromTheTap[Key(w)] = true
	}
}

// How to prepare something isn't what to buy: "garlic, finely chopped" is garlic.
var prepWords = map[string]bool{}

func init() {
	for _, w := range strings.Fields(`chopped minced diced sliced grated peeled crushed cubed halved quartered trimmed torn picked
		washed rinsed drained deseeded cored pitted beaten whisked softened melted cooled zested juiced shredded sifted
		finely roughly thinly thickly coarsely freshly lightly and or to taste serve serving garnish for optional
		at room temperature cut into chunks cubes slices strips pieces wedges rings plus extra as needed`) {
		prepWords[w] = true
	}
}

var bracketed = regexp.MustCompile(`^(.*\S)\s*\(([^()]*)\)$`)

// buyName is an ingredient's name without how to prepare it. Anything else
// after the comma stays, as it says what to buy ("tomatoes, tinned").
func buyName(name string) string {
	name = strings.TrimSpace(name)
	for {
		head, tail := name, ""
		if m := bracketed.FindStringSubmatch(name); m != nil {
			head, tail = m[1], m[2]
		} else if i := strings.LastIndex(name, ","); i > 0 {
			head, tail = name[:i], name[i+1:]
		}
		words := strings.Fields(nonWord.ReplaceAllString(strings.ToLower(tail), " "))
		if len(words) == 0 || Key(head) == "" {
			return strings.TrimRight(name, " ,")
		}
		for _, w := range words {
			if !prepWords[w] {
				return name
			}
		}
		name = strings.TrimSpace(head)
	}
}

// peopleServed reads how many people a recipe is for ("4", "Serves 4-6",
// "2 people"); 0 when it doesn't say, or counts something else ("12 pancakes").
func peopleServed(text string) int {
	m := servesPeople.FindStringSubmatch(strings.ToLower(strings.TrimSpace(text)))
	if m == nil {
		return 0
	}
	n, _ := strconv.Atoi(m[1])
	return n
}

var servesPeople = regexp.MustCompile(`^(?:(?:serves|feeds|for|servings?|serving size|portions?|für|per)\s*:?\s*)?(?:about |around |approx\.? |ca\.? )?(\d{1,3})` +
	`(?:\s*(?:-|–|to|or|bis|o)\s*\d{1,3})?\s*(?:servings?|serves|people|persons?|portions?|adults?|personen|person|portionen|persone|persona|porzioni|porzione)?\.?$`)

// Amounts, scaled and written the way the apps do it on a recipe's page
// (web/src/lib/cooking.ts, data/Cooking.kt).

var fractions = map[rune]float64{'¼': 0.25, '½': 0.5, '¾': 0.75, '⅓': 1.0 / 3, '⅔': 2.0 / 3, '⅛': 0.125, '⅜': 0.375, '⅝': 0.625, '⅞': 0.875}

const amountPattern = `\d+\s+\d+/\d+|\d+/\d+|\d*[¼½¾⅓⅔⅛⅜⅝⅞]|\d+(?:[.,]\d+)?`

var (
	anyAmount = regexp.MustCompile(amountPattern)
	// "2 x 400g" and "1 (400g) tin": the size of the pack stays as it is.
	packs = regexp.MustCompile(`^(?:` + amountPattern + `)(?:\s*[x×]\s*\d|\s*\()`)
	// One amount and its unit: "200g", "1½ tbsp", "3".
	oneAmount = regexp.MustCompile(`^(` + amountPattern + `)\s*(\pL*)\.?$`)
)

func amountValue(s string) (float64, bool) {
	s = strings.TrimSpace(s)
	if whole, frac, ok := strings.Cut(s, " "); ok {
		w, _ := strconv.ParseFloat(whole, 64)
		f, ok := amountValue(frac)
		return w + f, ok
	}
	if a, b, ok := strings.Cut(s, "/"); ok {
		x, _ := strconv.ParseFloat(a, 64)
		y, _ := strconv.ParseFloat(b, 64)
		return x / y, y != 0
	}
	last, size := utf8.DecodeLastRuneInString(s)
	if f, ok := fractions[last]; ok {
		w, _ := strconv.ParseFloat(s[:len(s)-size], 64)
		return w + f, true
	}
	n, err := strconv.ParseFloat(strings.Replace(s, ",", ".", 1), 64)
	return n, err == nil
}

func formatAmount(n float64) string {
	if n >= 10 {
		return strconv.Itoa(int(math.Round(n)))
	}
	whole := math.Floor(n)
	rest := n - whole
	for _, f := range []struct {
		of float64
		s  string
	}{{0.25, "¼"}, {1.0 / 3, "⅓"}, {0.5, "½"}, {2.0 / 3, "⅔"}, {0.75, "¾"}} {
		if math.Abs(rest-f.of) < 0.04 {
			if whole > 0 {
				return strconv.Itoa(int(whole)) + f.s
			}
			return f.s
		}
	}
	switch {
	case rest > 0.96:
		return strconv.Itoa(int(whole) + 1)
	case rest < 0.04 && whole > 0:
		return strconv.Itoa(int(whole))
	}
	return strconv.FormatFloat(math.Max(0.1, math.Round(n*10)/10), 'f', -1, 64)
}

// ScaleQuantity scales every amount in a quantity: ("200g", 1.5) is "300g",
// ("1-2 tbsp", 2) is "2-4 tbsp". Of "2 x 400g", only how many.
func ScaleQuantity(q string, factor float64) string {
	if q == "" || factor == 1 || factor <= 0 || math.IsInf(factor, 0) || math.IsNaN(factor) {
		return q
	}
	first := packs.MatchString(q)
	n := 0
	return anyAmount.ReplaceAllStringFunc(q, func(s string) string {
		n++
		v, ok := amountValue(s)
		if !ok || (first && n > 1) {
			return s
		}
		return formatAmount(v * factor)
	})
}

// Things sold whole: half an onion or a tin and a half means buying the next one up.
var wholeUnits = map[string]bool{}

func init() {
	for _, w := range strings.Fields("tin can jar pack packet bunch head bulb clove large medium small x") {
		wholeUnits[w] = true
	}
}

// countOf writes a unit for how many there are: 1 tin, 2 tins.
func countOf(text, unit string, n float64) string {
	switch unit {
	case "", "large", "medium", "small", "x":
		return text
	}
	switch {
	case n == 1:
		return singular(text)
	case strings.ToLower(text) != unit: // plural already
		return text
	case strings.HasSuffix(text, "ch"):
		return text + "es"
	}
	return text + "s"
}

// sumQuantities adds amounts up: same units become one amount ("200 g" and
// "300 g" are "500 g"), others stay side by side ("2 + 100 g").
func sumQuantities(amounts []string) string {
	type part struct {
		text, unit string // text: as written; unit: normalised
		n          float64
		number     bool
		spaced     bool
	}
	var parts []part
	for _, a := range amounts {
		a = strings.TrimSpace(a)
		if a == "" {
			continue
		}
		m := oneAmount.FindStringSubmatch(a)
		p := part{text: a}
		if m != nil {
			if n, ok := amountValue(m[1]); ok {
				p = part{text: m[2], unit: Key(m[2]), n: n, number: true, spaced: m[2] != "" && strings.Contains(strings.TrimPrefix(a, m[1]), " ")}
			}
		}
		merged := false
		for i := range parts {
			if q := &parts[i]; q.number && p.number && q.unit == p.unit {
				q.n += p.n
				q.spaced = q.spaced || p.spaced
				if len(p.text) > len(q.text) {
					q.text = p.text // "clove" and "cloves"
				}
				merged = true
				break
			}
		}
		if !merged {
			parts = append(parts, p)
		}
	}
	out := make([]string, len(parts))
	for i, p := range parts {
		if !p.number {
			out[i] = p.text
			continue
		}
		if p.unit == "" || wholeUnits[p.unit] {
			p.n = math.Ceil(p.n - 0.05)
			p.n = math.Max(1, p.n)
			p.text = countOf(p.text, p.unit, p.n)
		}
		space := ""
		if p.spaced {
			space = " "
		}
		out[i] = formatAmount(p.n) + space + p.text
	}
	return strings.Join(out, " + ")
}
