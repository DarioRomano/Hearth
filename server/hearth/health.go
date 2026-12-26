package hearth

import (
	"sort"
	"strings"
	"unicode"

	"github.com/pocketbase/pocketbase/core"
)

// A rough, friendly health rating for a recipe, worked out from its title,
// tags, ingredients and method. It's a nudge, not nutrition science: what it
// counts is what most dietary advice agrees on (more vegetables, beans,
// whole grains and fish; less deep-frying, processed meat, red meat, cream
// and sugar). The household can set a recipe's rating by hand, which wins.

const (
	healthEveryday  = "everyday"  // good to have most days
	healthSometimes = "sometimes" // fine now and then
	healthTreat     = "treat"     // a treat
)

// Health is a recipe's rating with the reasons for it, in a few words each.
type Health struct {
	Level  string   `json:"level"`
	Good   []string `json:"good,omitempty"`
	Watch  []string `json:"watch,omitempty"`
	Manual bool     `json:"manual,omitempty"`

	// What the week's hints count.
	RedMeat bool `json:"redMeat,omitempty"`
	Fish    bool `json:"fish,omitempty"`
	Legumes bool `json:"legumes,omitempty"`
	// Score orders alternatives: higher is lighter.
	Score int `json:"score"`
	// signals is what was found, for tips and for finding similar recipes.
	signals map[string]bool
}

// Words to look for; English first, then German, French and Italian where
// they differ. A word of four letters or fewer must match a whole word
// (so "ham" isn't found in "shallot"); longer ones match inside words too
// (German "Rinderhackfleisch").
var (
	vegWords = []string{
		"spinach", "kale", "broccoli", "carrot", "courgette", "zucchini", "tomato", "cabbage", "cauliflower",
		"lettuce", "salad", "cucumber", "aubergine", "eggplant", "peas", "green bean", "asparagus", "mushroom",
		"leek", "celery", "beetroot", "squash", "pumpkin", "sweet potato", "chard", "rocket", "arugula", "fennel",
		"bok choy", "pak choi", "sprouts", "bell pepper", "red pepper", "green pepper", "yellow pepper", "capsicum",
		"sweetcorn", "corn on the cob", "radish", "artichoke", "okra", "watercress", "parsnip", "turnip",
		"spinat", "brokkoli", "karotte", "möhre", "tomate", "blumenkohl", "kohl", "gurke", "erbsen", "spargel",
		"pilz", "champignon", "lauch", "sellerie", "rote bete", "kürbis", "süßkartoffel", "mangold", "fenchel",
		"epinard", "carotte", "chou", "poireau", "courge", "spinaci", "carota", "melanzan", "funghi", "piselli",
	}
	legumeWords = []string{
		"lentil", "chickpea", "kidney bean", "black bean", "white bean", "butter bean", "cannellini", "borlotti",
		"pinto", "beans", "hummus", "houmous", "tofu", "tempeh", "edamame", "split pea", "dal", "dhal",
		"linsen", "kichererbse", "bohnen", "lentille", "pois chiche", "lenticchie", "ceci", "fagioli",
	}
	wholegrainWords = []string{
		"brown rice", "wholemeal", "whole wheat", "wholewheat", "wholegrain", "whole grain", "oats", "oatmeal",
		"porridge", "quinoa", "bulgur", "bulghur", "barley", "buckwheat", "freekeh", "vollkorn", "haferflocken",
		"graupen", "buchweizen", "complet", "integrale",
	}
	fishWords = []string{
		"salmon", "cod", "tuna", "mackerel", "sardine", "trout", "haddock", "hake", "pollock", "sea bass",
		"seabass", "prawn", "shrimp", "mussel", "fish", "lachs", "kabeljau", "thunfisch", "makrele", "forelle",
		"fisch", "garnele", "saumon", "poisson", "salmone", "pesce", "tonno",
	}
	redMeatWords = []string{
		"beef", "steak", "beef mince", "pork mince", "lamb mince", "minced meat", "lamb", "pork", "veal",
		"venison", "brisket", "rinder", "hackfleisch", "schwein", "lamm", "kalb", "boeuf", "bœuf", "porc", "agneau",
		"manzo", "maiale", "agnello",
	}
	processedWords = []string{
		"bacon", "sausage", "salami", "chorizo", "pepperoni", "ham", "hot dog", "frankfurter", "pancetta",
		"prosciutto", "speck", "wurst", "würstchen", "schinken", "lardons", "saucisse", "jambon", "salsiccia",
	}
	friedWords = []string{
		"deep-fry", "deep fry", "deep-fried", "deep fried", "deep fat", "tempura", "fritter", "battered",
		"frittiert", "frittieren", "fritteuse", "friture", "fritto",
	}
	// Only in the title or tags: "chips" in the ingredients is more likely chocolate.
	friedTitleWords = []string{"fried", "fries", "chips", "pommes", "schnitzel", "fish and chips"}
	sweetWords      = []string{
		"cake", "cookie", "brownie", "muffin", "cupcake", "tart", "pudding", "ice cream", "donut", "doughnut",
		"waffle", "crumble", "cheesecake", "fudge", "dessert", "kuchen", "torte", "kekse", "gâteau", "gateau",
		"dolce", "tiramisu",
	}
	richWords = []string{
		"double cream", "heavy cream", "whipping cream", "single cream", "sour cream", "crème fraîche",
		"creme fraiche", "mascarpone", "cream cheese", "sahne", "schmand", "panna",
	}
	heavyWords = []string{
		"pizza", "burger", "puff pastry", "shortcrust", "pastry", "mayonnaise", "mayo", "lasagne", "lasagna",
		"mac and cheese", "macaroni cheese", "carbonara", "nachos", "blätterteig", "pâte feuilletée",
	}
	cheeseWords = []string{
		"cheese", "cheddar", "parmesan", "mozzarella", "gruyère", "gruyere", "pecorino", "feta", "halloumi",
		"brie", "camembert", "gouda", "emmental", "käse", "fromage", "formaggio", "parmigiano",
	}
	sugarWords = []string{"sugar", "syrup", "honey", "zucker", "sucre", "zucchero"}
)

func words(s string) []string {
	return strings.FieldsFunc(strings.ToLower(s), func(r rune) bool { return !unicode.IsLetter(r) && r != '-' })
}

// has reports whether text holds a word from the list.
func has(text string, ws []string, list []string) bool {
	for _, w := range list {
		if strings.Contains(w, " ") || len([]rune(w)) > 4 {
			if strings.Contains(text, w) {
				return true
			}
			continue
		}
		for _, t := range ws {
			if t == w || t == w+"s" || t == w+"es" {
				return true
			}
		}
	}
	return false
}

// count says how many of the texts hold a word from the list.
func count(texts []string, list []string) int {
	n := 0
	for _, t := range texts {
		if has(t, words(t), list) {
			n++
		}
	}
	return n
}

// RateRecipe works out a recipe's health rating.
func RateRecipe(title string, tags []string, ings []Ingredient, steps []string, manual string) Health {
	names := make([]string, 0, len(ings))
	for _, i := range ings {
		names = append(names, strings.ToLower(i.Name))
	}
	title = strings.ToLower(title)
	tagText := strings.ToLower(strings.Join(tags, " "))
	all := strings.Join(append(append([]string{title, tagText}, names...), strings.ToLower(strings.Join(steps, " "))), " \n ")
	allWords := words(all)
	inTitleOrTags := title + " " + tagText
	twWords := words(inTitleOrTags)

	s := map[string]bool{}
	veg := count(names, vegWords)
	if veg == 0 && has(title, words(title), vegWords) {
		veg = 1
	}
	s["legumes"] = has(all, allWords, legumeWords)
	s["wholegrain"] = has(all, allWords, wholegrainWords)
	s["fish"] = has(strings.Join(append(names, title), " "), words(strings.Join(append(names, title), " ")), fishWords)
	s["veggie"] = has(tagText, words(tagText), []string{"vegetarian", "vegan", "salad", "veggie", "plant-based"})
	s["redMeat"] = count(append(names, title), redMeatWords) > 0
	s["processed"] = count(append(names, title), processedWords) > 0
	s["fried"] = has(all, allWords, friedWords) || has(inTitleOrTags, twWords, friedTitleWords)
	s["sweet"] = has(inTitleOrTags, twWords, sweetWords) || has(tagText, words(tagText), []string{"dessert", "baking", "sweet"})
	rich := count(names, richWords)
	cheese := count(names, cheeseWords)
	s["rich"] = rich > 0 || cheese >= 2
	s["cream"] = rich > 0
	s["cheesy"] = cheese >= 2
	s["heavy"] = has(inTitleOrTags, twWords, heavyWords) || count(names, heavyWords) > 0
	s["sugar"] = count(names, sugarWords) > 0

	score := min(veg, 4)
	if s["legumes"] {
		score += 2
	}
	if s["wholegrain"] {
		score++
	}
	if s["fish"] {
		score += 2
	}
	if s["veggie"] {
		score++
	}
	if s["redMeat"] {
		score -= 2
	}
	if s["processed"] {
		score -= 2
	}
	if s["fried"] {
		score -= 3
	}
	if s["sweet"] {
		score -= 3
	}
	score -= min(rich, 2)
	if cheese >= 2 {
		score--
	}
	if s["heavy"] {
		score -= 2
	}
	if s["sugar"] && !s["sweet"] {
		score--
	}

	h := Health{Score: score, RedMeat: s["redMeat"], Fish: s["fish"], Legumes: s["legumes"], signals: s}
	switch {
	case s["sweet"] || s["fried"] || score <= -4:
		h.Level = healthTreat
	case score >= 2:
		h.Level = healthEveryday
	default:
		h.Level = healthSometimes
	}
	if veg >= 3 {
		h.Good = append(h.Good, "lots of vegetables")
	} else if veg > 0 {
		h.Good = append(h.Good, "some vegetables")
	}
	for _, g := range []struct{ key, text string }{{"legumes", "beans or lentils"}, {"wholegrain", "whole grains"}, {"fish", "fish"}} {
		if s[g.key] {
			h.Good = append(h.Good, g.text)
		}
	}
	for _, w := range []struct{ key, text string }{
		{"fried", "deep-fried"}, {"sweet", "sweet"}, {"processed", "processed meat"}, {"redMeat", "red meat"},
		{"rich", "rich (cream or cheese)"}, {"heavy", "heavy"},
	} {
		if s[w.key] {
			h.Watch = append(h.Watch, w.text)
		}
	}
	if manual == healthEveryday || manual == healthSometimes || manual == healthTreat {
		h.Level, h.Manual = manual, true
	}
	return h
}

// rate rates a recipe record.
func rate(r *core.Record) Health {
	var ings []Ingredient
	_ = r.UnmarshalJSONField("ingredients", &ings)
	var steps, tags []string
	_ = r.UnmarshalJSONField("steps", &steps)
	_ = r.UnmarshalJSONField("tags", &tags)
	return RateRecipe(r.GetString("title"), tags, ings, steps, r.GetString("health"))
}

// lighterTips are ways to make a dish lighter, for what was found in it.
func lighterTips(h Health) []string {
	var tips []string
	add := func(key, tip string) {
		if h.signals[key] {
			tips = append(tips, tip)
		}
	}
	add("fried", "Bake or air-fry it instead of deep-frying.")
	add("processed", "Swap the sausage or bacon for chicken or beans; smoked paprika keeps the smoky taste.")
	add("redMeat", "Make it half meat, half lentils or mushrooms.")
	add("cream", "Use yoghurt or half the cream.")
	add("cheesy", "Go easy on the cheese: a strong one goes further, so less does.")
	add("heavy", "Have a big salad or greens with it, and a smaller portion.")
	add("sweet", "A smaller slice, or fruit for afters.")
	return tips
}

// similarity says how alike two recipes are, for suggesting a lighter one
// in place of another: shared tags count most, then shared main ingredients.
func similarity(a, b *core.Record) int {
	var at, bt []string
	_ = a.UnmarshalJSONField("tags", &at)
	_ = b.UnmarshalJSONField("tags", &bt)
	skip := map[string]bool{"quick": true, "easy": true, "vegetarian": true, "vegan": true}
	n := 0
	for _, x := range at {
		for _, y := range bt {
			if x == y && !skip[x] {
				n += 2
			}
		}
	}
	main := func(r *core.Record) map[string]bool {
		var ings []Ingredient
		_ = r.UnmarshalJSONField("ingredients", &ings)
		out := map[string]bool{}
		for _, i := range ings {
			for _, w := range words(i.Name) {
				if len(w) > 3 {
					out[w] = true
				}
			}
		}
		return out
	}
	am, bm := main(a), main(b)
	for w := range am {
		if bm[w] {
			n++
		}
	}
	return n
}

// lighterThan suggests up to three recipes from the book in place of one:
// everyday ones first, the most alike first, none already planned.
func lighterThan(r *core.Record, h Health, book []*core.Record, rates map[string]Health, planned map[string]bool) []Alternative {
	type cand struct {
		r   *core.Record
		sim int
	}
	var cs []cand
	for _, b := range book {
		if b.Id == r.Id || planned[b.Id] {
			continue
		}
		bh := rates[b.Id]
		if levelRank(bh.Level) <= levelRank(h.Level) && bh.Score <= h.Score {
			continue
		}
		if bh.Level == healthTreat || !forDinner(b) {
			continue
		}
		cs = append(cs, cand{b, similarity(r, b)})
	}
	sort.SliceStable(cs, func(i, j int) bool {
		hi, hj := rates[cs[i].r.Id], rates[cs[j].r.Id]
		if levelRank(hi.Level) != levelRank(hj.Level) {
			return levelRank(hi.Level) < levelRank(hj.Level)
		}
		if cs[i].sim != cs[j].sim {
			return cs[i].sim > cs[j].sim
		}
		return hi.Score > hj.Score
	})
	var out []Alternative
	for _, c := range cs {
		if len(out) == 3 {
			break
		}
		out = append(out, alternative(c.r, rates[c.r.Id], c.sim > 0))
	}
	return out
}

func levelRank(level string) int {
	switch level {
	case healthEveryday:
		return 0
	case healthSometimes:
		return 1
	}
	return 2
}

// Alternative is a recipe suggested instead of another.
type Alternative struct {
	Recipe string `json:"recipe"`
	Title  string `json:"title"`
	Level  string `json:"level"`
	Why    string `json:"why"`
	// Favourite: the household gave it a thumbs up (ideas only).
	Favourite bool `json:"favourite,omitempty"`
}

func alternative(r *core.Record, h Health, alike bool) Alternative {
	why := "an everyday meal from your book"
	if h.Level == healthSometimes {
		why = "lighter, from your book"
	}
	if alike {
		why = "similar, and lighter"
		if h.Level == healthEveryday {
			why = "similar, and an everyday meal"
		}
	}
	if len(h.Good) > 0 {
		why += ": " + strings.Join(h.Good, ", ")
	}
	return Alternative{Recipe: r.Id, Title: r.GetString("title"), Level: h.Level, Why: why}
}

// forDinner leaves out what isn't a main meal: desserts, bakes, drinks, and
// breakfasts not also tagged as a lunch or dinner.
func forDinner(r *core.Record) bool {
	var tags []string
	_ = r.UnmarshalJSONField("tags", &tags)
	main, breakfast := false, false
	for _, t := range tags {
		switch strings.ToLower(t) {
		case "dessert", "baking", "sweet", "snack", "drink", "drinks", "cake":
			return false
		case "breakfast", "brunch":
			breakfast = true
		case "dinner", "lunch", "main", "supper":
			main = true
		}
	}
	return main || !breakfast
}
