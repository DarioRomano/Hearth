package hearth

import (
	"bytes"
	"context"
	"net/http"
	"net/url"
	"sort"
	"strings"
	"time"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/migrations"
	"github.com/pocketbase/pocketbase/tools/router"
	"github.com/pocketbase/pocketbase/tools/types"
)

// More for shopping and cooking: items sorted by aisle, quick-add from what
// the household often buys, recipes from what's at home, a recipe from a
// web link, "I'm at the shop", news through ntfy (news.go has the app's own),
// and a recap of last week (in the game, and so on the TV).

func init() {
	migrations.Register(func(app core.App) error {
		items, err := app.FindCollectionByNameOrId("items")
		if err != nil {
			return err
		}
		items.Fields.Add(&core.TextField{Name: "aisle", Max: 40})
		if err := app.Save(items); err != nil {
			return err
		}
		// What's on the lists already gets its aisle too.
		all, err := app.FindAllRecords("items")
		if err != nil {
			return err
		}
		for _, it := range all {
			it.Set("aisle", Aisle(it.GetString("name")))
			if err := app.SaveNoValidate(it); err != nil {
				return err
			}
		}

		households, err := app.FindCollectionByNameOrId("households")
		if err != nil {
			return err
		}
		frequent := core.NewBaseCollection("frequent")
		frequent.Fields.Add(
			&core.RelationField{Name: "household", CollectionId: households.Id, MaxSelect: 1, Required: true, CascadeDelete: true},
			&core.TextField{Name: "key", Required: true, Max: 200},
			&core.TextField{Name: "name", Required: true, Max: 200},
			&core.NumberField{Name: "count", OnlyInt: true},
			&core.DateField{Name: "last"},
		)
		frequent.AddIndex("idx_frequent_key", true, "household, key", "")
		// Kept by the server from what goes onto shared lists; read through /api/hearth/frequent.
		frequent.ListRule = types.Pointer(ruleMember)
		frequent.ViewRule = types.Pointer(ruleMember)
		frequent.DeleteRule = types.Pointer(ruleMember)
		if err := app.Save(frequent); err != nil {
			return err
		}

		settings, err := app.FindCollectionByNameOrId("settings")
		if err != nil {
			return err
		}
		settings.Fields.Add(&core.TextField{Name: "ntfy_url", Hidden: true,
			Help: "Sends news to phones through ntfy (\"Alex is at the shop\", something ran out, tonight's dinner). " +
				"A topic address such as https://ntfy.sh/our-hearth-7f3k; subscribe to it in the ntfy app."})
		return app.Save(settings)
	}, func(app core.App) error {
		if c, err := app.FindCollectionByNameOrId("frequent"); err == nil {
			if err := app.Delete(c); err != nil {
				return err
			}
		}
		for name, field := range map[string]string{"items": "aisle", "settings": "ntfy_url"} {
			if c, err := app.FindCollectionByNameOrId(name); err == nil {
				c.Fields.RemoveByName(field)
				if err := app.Save(c); err != nil {
					return err
				}
			}
		}
		return nil
	}, "1766304000_hearth_more.go")
}

// ntfyFromEnv is HEARTH_NTFY_URL; the admin page's setting wins over it.
var ntfyFromEnv string

func registerMoreHooks(app core.App, cfg Config) {
	ntfyFromEnv = cfg.NtfyURL
	// Every item knows its aisle, from its name.
	app.OnRecordCreate("items").BindFunc(func(e *core.RecordEvent) error {
		e.Record.Set("aisle", Aisle(e.Record.GetString("name")))
		return e.Next()
	})
	app.OnRecordUpdate("items").BindFunc(func(e *core.RecordEvent) error {
		if e.Record.GetString("name") != e.Record.Original().GetString("name") || e.Record.GetString("aisle") == "" {
			e.Record.Set("aisle", Aisle(e.Record.GetString("name")))
		}
		return e.Next()
	})
	// What goes onto shared lists is remembered for quick adding. Private
	// lists stay private: their items are not.
	app.OnRecordAfterCreateSuccess("items").BindFunc(func(e *core.RecordEvent) error {
		if list, err := e.App.FindRecordById("lists", e.Record.GetString("list")); err == nil && list.GetBool("shared") {
			remember(e.App, list.GetString("household"), e.Record.GetString("name"))
		}
		return e.Next()
	})
}

func registerMore(auth *router.RouterGroup[*core.RequestEvent]) {
	auth.GET("/frequent", frequentItems)
	auth.GET("/use-up", useUp)
	auth.POST("/import", importRecipe)
	auth.POST("/at-shop", atShop)
}

func remember(app core.App, hid, name string) {
	key := Key(name)
	if key == "" {
		return
	}
	r, err := app.FindFirstRecordByFilter("frequent", "household = {:h} && key = {:k}", dbx.Params{"h": hid, "k": key})
	if err != nil {
		col, cerr := app.FindCollectionByNameOrId("frequent")
		if cerr != nil {
			return
		}
		r = core.NewRecord(col)
		r.Set("household", hid)
		r.Set("key", key)
	}
	r.Set("name", strings.TrimSpace(name))
	r.Set("count", r.GetInt("count")+1)
	r.Set("last", types.NowDateTime())
	if err := app.Save(r); err != nil {
		app.Logger().Warn("frequent: not saved", "error", err)
	}
}

// FrequentItem is something the household often buys.
type FrequentItem struct {
	Name  string `json:"name"`
	Aisle string `json:"aisle"`
}

// frequentItems: what the household buys most, best first, leaving out
// what's on the list (?list=) and not yet bought.
func frequentItems(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	open := map[string]bool{}
	if id := e.Request.URL.Query().Get("list"); id != "" {
		if list, err := e.App.FindRecordById("lists", id); err == nil && list.GetString("household") == hid {
			items, _ := e.App.FindAllRecords("items", dbx.HashExp{"list": id})
			for _, it := range items {
				if !it.GetBool("checked") {
					open[Key(it.GetString("name"))] = true
				}
			}
		}
	}
	records, err := e.App.FindAllRecords("frequent", dbx.HashExp{"household": hid})
	if err != nil {
		return e.InternalServerError("Couldn't read what you often buy.", err)
	}
	now := time.Now()
	score := func(r *core.Record) float64 {
		// Often and lately: a thing bought ten times last year counts less
		// than one bought five times this month.
		days := now.Sub(r.GetDateTime("last").Time()).Hours() / 24
		return float64(r.GetInt("count")) / (1 + days/30)
	}
	sort.Slice(records, func(i, j int) bool { return score(records[i]) > score(records[j]) })
	out := []FrequentItem{}
	for _, r := range records {
		if r.GetInt("count") < 2 || open[r.GetString("key")] {
			continue
		}
		out = append(out, FrequentItem{Name: r.GetString("name"), Aisle: Aisle(r.GetString("name"))})
		if len(out) == 12 {
			break
		}
	}
	return e.JSON(http.StatusOK, out)
}

// UseUpRecipe is a recipe that uses what's at home.
type UseUpRecipe struct {
	ID      string   `json:"id"`
	Title   string   `json:"title"`
	Uses    []string `json:"uses"`
	Missing []string `json:"missing"`
}

// useUp ranks the household's recipes by how much of what's at home they
// use (?have=a,b,c), and says what else each needs.
func useUp(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	var have []string
	for _, h := range strings.Split(e.Request.URL.Query().Get("have"), ",") {
		if k := Key(h); k != "" {
			have = append(have, k)
		}
	}
	if len(have) == 0 {
		return e.BadRequestError("Say what you have, like \"spinach, eggs\".", nil)
	}
	recipes, err := e.App.FindAllRecords("recipes", dbx.HashExp{"household": hid})
	if err != nil {
		return e.InternalServerError("Couldn't read the recipes.", err)
	}
	return e.JSON(http.StatusOK, RankUseUp(recipes, have))
}

// RankUseUp: recipes using at least one thing from have, those using most first.
func RankUseUp(recipes []*core.Record, have []string) []UseUpRecipe {
	matches := func(ingredient string) bool {
		k := " " + Key(ingredient) + " "
		for _, h := range have {
			if strings.Contains(k, " "+h+" ") || strings.Contains(" "+h+" ", k) {
				return true
			}
		}
		return false
	}
	out := []UseUpRecipe{}
	for _, r := range recipes {
		var ings []Ingredient
		_ = r.UnmarshalJSONField("ingredients", &ings)
		u := UseUpRecipe{ID: r.Id, Title: r.GetString("title"), Uses: []string{}, Missing: []string{}}
		for _, i := range ings {
			if strings.TrimSpace(i.Name) == "" {
				continue
			}
			if matches(i.Name) {
				u.Uses = append(u.Uses, i.Name)
			} else if !staple(i.Name) {
				u.Missing = append(u.Missing, i.Name)
			}
		}
		if len(u.Uses) > 0 {
			out = append(out, u)
		}
	}
	sort.SliceStable(out, func(i, j int) bool {
		if len(out[i].Uses) != len(out[j].Uses) {
			return len(out[i].Uses) > len(out[j].Uses)
		}
		return len(out[i].Missing) < len(out[j].Missing)
	})
	if len(out) > 15 {
		out = out[:15]
	}
	return out
}

// staple: things nearly every kitchen has, left out of what a recipe still needs.
func staple(name string) bool {
	switch Key(name) {
	case "salt", "pepper", "black pepper", "salt and pepper", "water", "oil", "olive oil", "vegetable oil", "sugar":
		return true
	}
	return false
}

// atShop tells the household someone is at the shop, so they can add what's
// missing while there's still time.
func atShop(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	var body struct {
		List string `json:"list"`
	}
	_ = e.BindBody(&body)
	listName := ""
	if body.List != "" {
		if l, err := e.App.FindRecordById("lists", body.List); err == nil && l.GetString("household") == hid && l.GetBool("shared") {
			listName = l.GetString("name")
		}
	}
	if !shopNews.allowed(e.Auth.Id) {
		return e.JSON(http.StatusOK, map[string]any{"sent": false, "why": "You said so a moment ago."})
	}
	msg := "Need anything? Add it in Hearth now."
	if listName != "" {
		msg = "Need anything? Add it to " + listName + " in Hearth now."
	}
	news := News{By: e.Auth.Id, Title: nameOf(e.Auth) + " is at the shop", Body: msg, Tags: "shopping_cart", Open: "lists", Keep: 2 * time.Hour}
	if listName != "" {
		news.Open = "list/" + body.List
	}
	if !sendNews(e.App, hid, news) {
		return e.JSON(http.StatusOK, map[string]any{"sent": false, "why": "Nobody else gets notifications yet. They can turn them on in the Android app, under Household."})
	}
	shopNews.failed(e.Auth.Id)
	return e.JSON(http.StatusOK, map[string]any{"sent": true})
}

// dinnerNews: "dinner tonight" at most every quarter of an hour per household.
var dinnerNews = &tries{max: 1, window: 15 * time.Minute, failures: map[string][]time.Time{}}

// shopNews: "at the shop" at most once every ten minutes per person.
var shopNews = &tries{max: 1, window: 10 * time.Minute, failures: map[string][]time.Time{}}

func nameOf(user *core.Record) string {
	if n := strings.TrimSpace(user.GetString("name")); n != "" {
		return n
	}
	return strings.SplitN(user.Email(), "@", 2)[0]
}

// ntfyURL is the topic news goes to: the admin page's, or HEARTH_NTFY_URL.
func ntfyURL(app core.App) string {
	if r, err := app.FindFirstRecordByFilter("settings", "id != ''"); err == nil {
		if u := strings.TrimSpace(r.GetString("ntfy_url")); u != "" {
			return u
		}
	}
	return ntfyFromEnv
}

// sendNtfy sends news through ntfy too, in the background; false when that
// isn't set up. A topic is read by everyone who knows it, so only the server's
// first household uses it: another household's news is not for them.
func sendNtfy(app core.App, hid string, n News) bool {
	title, message, tags := n.Title, n.Body, n.Tags
	topic := ntfyURL(app)
	if !strings.HasPrefix(topic, "http://") && !strings.HasPrefix(topic, "https://") {
		return false
	}
	if first, err := app.FindRecordsByFilter("households", "id != ''", "created", 1, 0); err != nil || len(first) != 1 || first[0].Id != hid {
		return false
	}
	if h, err := app.FindRecordById("households", hid); err == nil && h.GetString("name") != "" {
		title = h.GetString("name") + ": " + title
	}
	// Title and tags go in the address: headers can't carry "Käse" or "Crème
	// fraîche" reliably, the address (encoded) can.
	u, err := url.Parse(topic)
	if err != nil {
		return false
	}
	q := u.Query()
	q.Set("title", title)
	q.Set("tags", tags)
	u.RawQuery = q.Encode()
	go func() {
		ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
		defer cancel()
		req, err := http.NewRequestWithContext(ctx, http.MethodPost, u.String(), bytes.NewReader([]byte(message)))
		if err != nil {
			return
		}
		resp, err := http.DefaultClient.Do(req)
		if err != nil {
			app.Logger().Warn("ntfy: not sent", "error", err)
			return
		}
		resp.Body.Close()
		if resp.StatusCode >= 300 {
			app.Logger().Warn("ntfy: not sent", "status", resp.StatusCode)
		}
	}()
	return true
}

// Recap is how last week went, for the household and the TV.
type Recap struct {
	Week       string `json:"week"` // "the week of 7 Dec"
	Dinners    int    `json:"dinners"`
	Everyday   int    `json:"everyday"`
	Treats     int    `json:"treats"`
	Healthiest string `json:"healthiest,omitempty"`
	Cooked     int    `json:"cooked"`
	Bought     int    `json:"bought"`
	RanOut     int    `json:"ranOut"`
	Points     int    `json:"points"`
	Paws       int    `json:"paws"`
	Star       string `json:"star,omitempty"` // who earned the most
	StarPoints int    `json:"starPoints,omitempty"`
}

// recapFor works out last week (the one before now's) from the log and the plan.
func recapFor(app core.App, hid string, names map[string]string, events []event, now time.Time) *Recap {
	from := weekStart(now).AddDate(0, 0, -7)
	to := from.AddDate(0, 0, 7)
	r := &Recap{Week: weekLabel(from)}
	by := map[string]int{}
	seen := false
	for _, ev := range events {
		if ev.At.Before(from) || !ev.At.Before(to) {
			continue
		}
		seen = true
		r.Points += ev.Points
		r.Paws += ev.Paws
		by[ev.User] += ev.Points
		switch ev.Kind {
		case kindCooked:
			r.Cooked++
		case kindBought, kindRestocked:
			r.Bought++
		case kindFlagged:
			r.RanOut++
		}
	}
	meals, _ := app.FindAllRecords("meals", dbx.NewExp("household = {:h} AND picked = true AND day >= {:from} AND day < {:to}",
		dbx.Params{"h": hid, "from": from.Format(dayFormat), "to": to.Format(dayFormat)}))
	for _, m := range meals {
		seen = true
		r.Dinners++
		level := ""
		if rec, err := app.FindRecordById("recipes", m.GetString("recipe")); err == nil {
			level = rate(rec).Level
		}
		switch level {
		case healthEveryday:
			r.Everyday++
			if r.Healthiest == "" {
				r.Healthiest = m.GetString("title")
			}
		case healthTreat:
			r.Treats++
		}
	}
	if !seen {
		return nil
	}
	for uid, p := range by {
		if name := names[uid]; name != "" && (p > r.StarPoints || (p == r.StarPoints && name < r.Star)) {
			r.Star, r.StarPoints = name, p
		}
	}
	return r
}
