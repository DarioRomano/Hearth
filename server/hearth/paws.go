package hearth

import (
	"fmt"
	"net/http"
	"time"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/migrations"
	"github.com/pocketbase/pocketbase/tools/router"
	"github.com/pocketbase/pocketbase/tools/types"
)

// Paw points: earned by planning healthy meals together, spent in the cats'
// shop on outfits and toys. They're a separate pot from the leaderboard's
// points (spending never costs anyone a level), and they belong to the
// household: everyone earns them, anyone can spend them.
//
// What earns them (all written to the activity log with a "paws" amount):
//   - picking an everyday dinner (3) or a now-and-then one (1); treats earn none
//   - swapping a lighter recipe in, from a hint on the plan (5, three times a week)
//   - cooking an everyday recipe (3)
//   - a balanced week: five dinners picked, at most one treat, three everyday (15)
//   - fish and beans in the same week (5)

const (
	kindSwapped      = "swapped"       // swapped a lighter recipe into the plan
	kindBalancedWeek = "balanced_week" // the week's plan came out balanced
	kindFishBeans    = "fish_beans"    // fish and beans in the same week
	kindShopped      = "shopped"       // bought something for the cats
)

var pawsFor = map[string]int{kindPickedEveryday: 3, kindPicked: 1, kindSwapped: 5, kindBalancedWeek: 15, kindFishBeans: 5}

// pawsForCookingEveryday is what cooking an everyday recipe adds.
const pawsForCookingEveryday = 3

// swapsPaidPerWeek is how many swaps a week earn paw points.
const swapsPaidPerWeek = 3

// ShopItem is something to buy for the cats.
type ShopItem struct {
	ID    string `json:"id"`
	Kind  string `json:"kind"` // "outfit" or "toy"
	Name  string `json:"name"`
	Desc  string `json:"desc"`
	Price int    `json:"price"`
	// Unlocks: owned without buying once this quest toy is unlocked.
	Unlocks string `json:"-"`

	Owned  bool   `json:"owned"`
	WornBy string `json:"wornBy,omitempty"` // "haku", "milo" or ""
}

// The ids match the pictures in web/src/pixelcats.ts (OUTFITS and SHOP_TOYS).
var shopItems = []ShopItem{
	{ID: "bowtie", Kind: "outfit", Name: "Plum bow tie", Desc: "For a cat of taste. Milo insists.", Price: 40},
	{ID: "bandana", Kind: "outfit", Name: "Red bandana", Desc: "Polka dots and a bit of swagger.", Price: 30},
	{ID: "bell", Kind: "outfit", Name: "Bell collar", Desc: "Jingles. Sneaking up on Haku gets harder.", Price: 25},
	{ID: "flowers", Kind: "outfit", Name: "Flower crown", Desc: "Picked fresh from the windowsill.", Price: 35},
	{ID: "beret", Kind: "outfit", Name: "Beret", Desc: "Très chic. Mostly worn while judging.", Price: 45},
	{ID: "glasses", Kind: "outfit", Name: "Reading glasses", Desc: "For studying the recipe book closely.", Price: 50},
	{ID: "scarf", Kind: "outfit", Name: "Winter scarf", Desc: "Knitted, slightly chewed.", Price: 35},
	{ID: "crown", Kind: "outfit", Name: "Tiny crown", Desc: "Royalty. Free once Haku has earned his crown with treats.", Price: 120, Unlocks: "crown"},
	{ID: "yarn", Kind: "toy", Name: "Ball of yarn", Desc: "Will be unravelled across the hallway.", Price: 20},
	{ID: "mouse", Kind: "toy", Name: "Toy mouse", Desc: "Lavender, squeaky, much loved.", Price: 15},
	{ID: "fish", Kind: "toy", Name: "Fish plushie", Desc: "The only fish Haku won't steal from Milo.", Price: 25},
	{ID: "box", Kind: "toy", Name: "Cardboard box", Desc: "The best toy, and they know it.", Price: 30},
}

func shopItem(id string) (ShopItem, bool) {
	for _, it := range shopItems {
		if it.ID == id {
			return it, true
		}
	}
	return ShopItem{}, false
}

// Wardrobe is what each cat has on and plays with.
type Wardrobe map[string]struct {
	Outfit string `json:"outfit"`
	Toy    string `json:"toy"`
}

// Paws is the household's pot.
type Paws struct {
	Balance int `json:"balance"`
	Earned  int `json:"earned"`
	Spent   int `json:"spent"`
	Week    int `json:"week"` // earned this week
}

func init() {
	migrations.Register(func(app core.App) error {
		activity, err := app.FindCollectionByNameOrId("activity")
		if err != nil {
			return err
		}
		activity.Fields.Add(&core.NumberField{Name: "paws", OnlyInt: true})
		if err := app.Save(activity); err != nil {
			return err
		}
		households, err := app.FindCollectionByNameOrId("households")
		if err != nil {
			return err
		}
		users, err := app.FindCollectionByNameOrId("users")
		if err != nil {
			return err
		}
		households.Fields.Add(&core.JSONField{Name: "wardrobe", MaxSize: 2000})
		// The wardrobe changes through /api/hearth/shop/wear only.
		households.UpdateRule = types.Pointer(`id = @request.auth.household && @request.body.invite_code:isset = false && @request.body.wardrobe:isset = false`)
		if err := app.Save(households); err != nil {
			return err
		}
		purchases := core.NewBaseCollection("purchases")
		purchases.Fields.Add(
			&core.RelationField{Name: "household", CollectionId: households.Id, MaxSelect: 1, Required: true, CascadeDelete: true},
			&core.TextField{Name: "item", Required: true, Max: 40},
			&core.RelationField{Name: "user", CollectionId: users.Id, MaxSelect: 1},
			&core.NumberField{Name: "price", OnlyInt: true},
			&core.AutodateField{Name: "created", OnCreate: true},
		)
		// Bought through /api/hearth/shop/buy only.
		purchases.ListRule = types.Pointer(ruleMember)
		purchases.ViewRule = types.Pointer(ruleMember)
		return app.Save(purchases)
	}, func(app core.App) error {
		if c, err := app.FindCollectionByNameOrId("purchases"); err == nil {
			if err := app.Delete(c); err != nil {
				return err
			}
		}
		return nil
	}, "1766044800_hearth_paws.go")
}

// awardPaws logs something that earns paw points (and points, if any).
// awardPaws awards points and paw points; ref, if given, notes what for (see fair.go).
func awardPaws(app core.App, household, user, kind string, points, paws int, label string, ref ...string) {
	col, err := app.FindCollectionByNameOrId("activity")
	if err != nil {
		return
	}
	r := core.NewRecord(col)
	r.Set("household", household)
	r.Set("user", user)
	r.Set("kind", kind)
	r.Set("points", points)
	r.Set("paws", paws)
	if len(label) > 200 {
		label = label[:200]
	}
	r.Set("label", label)
	if len(ref) > 0 {
		r.Set("ref", ref[0])
	}
	if err := app.Save(r); err != nil {
		app.Logger().Warn("activity: not saved", "kind", kind, "error", err)
	}
}

func registerShop(auth *router.RouterGroup[*core.RequestEvent]) {
	auth.POST("/shop/buy", buyItem)
	auth.POST("/shop/wear", wearItem)
}

// loadShop works out the pot, the shop and the wardrobe for the game.
func loadShop(app core.App, household *core.Record, toyUnlocked map[string]bool, now time.Time) (Paws, []ShopItem, Wardrobe, error) {
	hid := household.Id
	var p Paws
	week := weekStart(now).UTC().Format("2006-01-02 15:04:05")
	acts, err := app.FindAllRecords("activity", dbx.And(dbx.HashExp{"household": hid}, dbx.NewExp("paws != 0")))
	if err != nil {
		return p, nil, nil, err
	}
	for _, a := range acts {
		p.Earned += a.GetInt("paws")
		if a.GetString("created") >= week {
			p.Week += a.GetInt("paws")
		}
	}
	bought, err := app.FindAllRecords("purchases", dbx.HashExp{"household": hid})
	if err != nil {
		return p, nil, nil, err
	}
	owned := map[string]bool{}
	for _, b := range bought {
		p.Spent += b.GetInt("price")
		owned[b.GetString("item")] = true
	}
	p.Balance = p.Earned - p.Spent
	wardrobe := Wardrobe{}
	_ = household.UnmarshalJSONField("wardrobe", &wardrobe)
	items := make([]ShopItem, 0, len(shopItems))
	for _, it := range shopItems {
		it.Owned = owned[it.ID] || (it.Unlocks != "" && toyUnlocked[it.Unlocks])
		for _, cat := range []string{petHaku, petMilo} {
			if w := wardrobe[cat]; w.Outfit == it.ID || w.Toy == it.ID {
				it.WornBy = cat
			}
		}
		items = append(items, it)
	}
	return p, items, wardrobe, nil
}

func buyItem(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	var body struct {
		Item string `json:"item"`
	}
	if err := e.BindBody(&body); err != nil {
		return e.BadRequestError("Invalid body.", err)
	}
	item, ok := shopItem(body.Item)
	if !ok {
		return e.NotFoundError("The shop doesn't have that.", nil)
	}
	game, err := loadGame(e.App, hid, time.Now())
	if err != nil {
		return e.InternalServerError("Couldn't open the shop.", err)
	}
	for _, it := range game.Shop {
		if it.ID == item.ID && it.Owned {
			return e.BadRequestError("The cats have that already.", nil)
		}
	}
	if game.Paws.Balance < item.Price {
		return e.BadRequestError(fmt.Sprintf("That's %d paw points; the cats have %d. Plan a few healthy dinners!", item.Price, game.Paws.Balance), nil)
	}
	col, err := e.App.FindCollectionByNameOrId("purchases")
	if err != nil {
		return err
	}
	r := core.NewRecord(col)
	r.Set("household", hid)
	r.Set("item", item.ID)
	r.Set("user", e.Auth.Id)
	r.Set("price", item.Price)
	if err := e.App.Save(r); err != nil {
		return e.InternalServerError("Couldn't buy it.", err)
	}
	award(e.App, hid, e.Auth.Id, kindShopped, 0, item.Name)
	return e.JSON(http.StatusOK, map[string]int{"balance": game.Paws.Balance - item.Price})
}

// wearItem puts an outfit on a cat or gives it a favourite toy; an empty
// item takes it off (or away). An outfit or toy moves from the other cat.
func wearItem(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	var body struct {
		Cat  string `json:"cat"`
		Item string `json:"item"`
		Kind string `json:"kind"` // what to take off when item is ""
	}
	if err := e.BindBody(&body); err != nil {
		return e.BadRequestError("Invalid body.", err)
	}
	if body.Cat != petHaku && body.Cat != petMilo {
		return e.BadRequestError("Haku or Milo?", nil)
	}
	kind := body.Kind
	if body.Item != "" {
		game, err := loadGame(e.App, hid, time.Now())
		if err != nil {
			return e.InternalServerError("Couldn't open the wardrobe.", err)
		}
		found := false
		for _, it := range game.Shop {
			if it.ID == body.Item && it.Owned {
				found, kind = true, it.Kind
			}
		}
		if !found {
			return e.BadRequestError("Buy it in the shop first.", nil)
		}
	}
	if kind != "outfit" && kind != "toy" {
		return e.BadRequestError("An outfit or a toy?", nil)
	}
	household, err := e.App.FindRecordById("households", hid)
	if err != nil {
		return err
	}
	w := Wardrobe{}
	_ = household.UnmarshalJSONField("wardrobe", &w)
	for _, cat := range []string{petHaku, petMilo} {
		c := w[cat]
		switch {
		case cat == body.Cat && kind == "outfit":
			c.Outfit = body.Item
		case cat == body.Cat:
			c.Toy = body.Item
		case kind == "outfit" && c.Outfit == body.Item:
			c.Outfit = ""
		case kind == "toy" && c.Toy == body.Item:
			c.Toy = ""
		}
		w[cat] = c
	}
	household.Set("wardrobe", w)
	if err := e.App.Save(household); err != nil {
		return e.InternalServerError("Couldn't change it.", err)
	}
	return e.JSON(http.StatusOK, w)
}

// awardedThisWeek reports whether a once-a-week bonus was given for the week starting at week.
func awardedThisWeek(app core.App, hid, kind string, week time.Time) bool {
	_, err := app.FindFirstRecordByFilter("activity", "household = {:h} && kind = {:k} && label = {:l}",
		dbx.Params{"h": hid, "k": kind, "l": weekLabel(week)})
	return err == nil
}

func weekLabel(week time.Time) string { return "the week of " + week.Format("2 Jan") }

// planBonuses gives the once-a-week bonuses the plan for a week has just
// earned; returns what was given, for saying so.
func planBonuses(app core.App, hid, uid string, week time.Time) []string {
	plan, err := buildPlan(app, hid, week)
	if err != nil {
		return nil
	}
	var given []string
	picked, fish, beans := 0, false, false
	var s PlanSummary
	for _, d := range plan.Days {
		for _, m := range d.Meals {
			if !m.Picked {
				continue
			}
			picked++
			if m.Health == nil {
				continue
			}
			switch m.Health.Level {
			case healthEveryday:
				s.Everyday++
			case healthTreat:
				s.Treat++
			}
			fish = fish || m.Health.Fish
			beans = beans || m.Health.Legumes
		}
	}
	if picked >= 5 && s.Treat <= 1 && s.Everyday >= 3 && !awardedThisWeek(app, hid, kindBalancedWeek, week) {
		awardPaws(app, hid, uid, kindBalancedWeek, 10, pawsFor[kindBalancedWeek], weekLabel(week))
		given = append(given, fmt.Sprintf("A balanced week! +%d paw points", pawsFor[kindBalancedWeek]))
	}
	if fish && beans && !awardedThisWeek(app, hid, kindFishBeans, week) {
		awardPaws(app, hid, uid, kindFishBeans, 3, pawsFor[kindFishBeans], weekLabel(week))
		given = append(given, fmt.Sprintf("Fish and beans this week: +%d paw points", pawsFor[kindFishBeans]))
	}
	return given
}

// WeekGoals is how the week's plan is doing on the bonuses.
type WeekGoals struct {
	Picked        int    `json:"picked"`
	Treats        int    `json:"treats"`
	Everyday      int    `json:"everyday"`
	Balanced      bool   `json:"balanced"` // the bonus was given
	Fish          bool   `json:"fish"`
	Beans         bool   `json:"beans"`
	FishBeans     bool   `json:"fishBeans"` // the bonus was given
	BalancedPaws  int    `json:"balancedPaws"`
	FishBeansPaws int    `json:"fishBeansPaws"`
	SwapsLeft     int    `json:"swapsLeft"`
	SwapPaws      int    `json:"swapPaws"`
	EverydayPaws  int    `json:"everydayPaws"`
	SometimesPaws int    `json:"sometimesPaws"`
	CookedPaws    int    `json:"cookedPaws"`
	BalancedNeeds string `json:"balancedNeeds"`
}

func weekGoals(app core.App, hid string, plan *Plan, from time.Time) WeekGoals {
	g := WeekGoals{
		BalancedPaws: pawsFor[kindBalancedWeek], FishBeansPaws: pawsFor[kindFishBeans], SwapPaws: pawsFor[kindSwapped],
		EverydayPaws: pawsFor[kindPickedEveryday], SometimesPaws: pawsFor[kindPicked], CookedPaws: pawsForCookingEveryday,
		BalancedNeeds: "5 dinners picked, at most 1 treat, at least 3 everyday",
	}
	for _, d := range plan.Days {
		for _, m := range d.Meals {
			if !m.Picked {
				continue
			}
			g.Picked++
			if m.Health != nil {
				g.Treats += btoi(m.Health.Level == healthTreat)
				g.Everyday += btoi(m.Health.Level == healthEveryday)
				g.Fish = g.Fish || m.Health.Fish
				g.Beans = g.Beans || m.Health.Legumes
			}
		}
	}
	g.Balanced = awardedThisWeek(app, hid, kindBalancedWeek, from)
	g.FishBeans = awardedThisWeek(app, hid, kindFishBeans, from)
	g.SwapsLeft = max(0, swapsPaidPerWeek-countSince(app, hid, kindSwapped, weekStart(time.Now())))
	return g
}

func btoi(b bool) int {
	if b {
		return 1
	}
	return 0
}

// countSince is how often kind was logged since t, by anyone in the household.
func countSince(app core.App, hid, kind string, t time.Time) int {
	rs, err := app.FindAllRecords("activity", dbx.And(
		dbx.HashExp{"household": hid, "kind": kind},
		dbx.NewExp("created >= {:t}", dbx.Params{"t": t.UTC().Format("2006-01-02 15:04:05")}),
	))
	if err != nil {
		return 0
	}
	return len(rs)
}

// swapMeal puts a lighter recipe on the plan in place of a meal (picking it),
// as suggested by a hint.
func swapMeal(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	var body struct {
		Instead string `json:"instead"`
		Recipe  string `json:"recipe"`
		Day     string `json:"day"` // for a hint with no meal to replace: the open day
	}
	if err := e.BindBody(&body); err != nil {
		return e.BadRequestError("Invalid body.", err)
	}
	recipe, err := e.App.FindRecordById("recipes", body.Recipe)
	if err != nil || recipe.GetString("household") != hid {
		return e.NotFoundError("Recipe not found.", nil)
	}
	day := body.Day
	lighter := true
	if body.Instead != "" {
		old, err := e.App.FindRecordById("meals", body.Instead)
		if err != nil || old.GetString("household") != hid {
			return e.NotFoundError("That meal isn't on the plan any more.", nil)
		}
		day = old.GetString("day")
		if r, err := e.App.FindRecordById("recipes", old.GetString("recipe")); err == nil {
			lighter = levelRank(rate(recipe).Level) < levelRank(rate(r).Level) || rate(recipe).Score > rate(r).Score
		}
	}
	if _, err := time.Parse(dayFormat, day); err != nil {
		return e.BadRequestError("Which day?", nil)
	}
	col, err := e.App.FindCollectionByNameOrId("meals")
	if err != nil {
		return err
	}
	m := core.NewRecord(col)
	m.Set("household", hid)
	m.Set("day", day)
	m.Set("recipe", recipe.Id)
	m.Set("title", recipe.GetString("title"))
	m.Set("added_by", e.Auth.Id)
	if err := e.App.Save(m); err != nil {
		return e.InternalServerError("Couldn't put it on the plan.", err)
	}
	out, err := pick(e.App, hid, e.Auth.Id, m, true)
	if err != nil {
		return e.InternalServerError("Couldn't pick it.", err)
	}
	if lighter && rate(recipe).Level != healthTreat && countSince(e.App, hid, kindSwapped, weekStart(time.Now())) < swapsPaidPerWeek {
		awardPaws(e.App, hid, e.Auth.Id, kindSwapped, 2, pawsFor[kindSwapped], recipe.GetString("title"))
		out.Paws += pawsFor[kindSwapped]
	}
	out.Meal = m.Id
	return e.JSON(http.StatusOK, out)
}

// PickResult says what picking earned.
type PickResult struct {
	Meal    string   `json:"meal,omitempty"`
	Points  int      `json:"points"`
	Paws    int      `json:"paws"`
	Bonuses []string `json:"bonuses"`
}
