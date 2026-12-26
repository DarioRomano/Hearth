package hearth

import (
	"fmt"
	"net/http"
	"sort"
	"strings"
	"time"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/tools/router"
)

// Meal planning, together: anyone suggests dinners for the days ahead (the
// meals collection), everyone votes (meal_votes), and someone picks one per
// day (POST /plan/pick). GET /plan reads a week with everything worked out:
// each meal's health rating, how the week adds up, and gentle hints when it
// leans heavy, with lighter recipes from the household's own book.

const dayFormat = "2006-01-02"

// PlanMeal is one suggested or picked dinner.
type PlanMeal struct {
	ID      string   `json:"id"`
	Title   string   `json:"title"`
	Recipe  string   `json:"recipe,omitempty"`
	Note    string   `json:"note,omitempty"`
	AddedBy string   `json:"addedBy"`
	Picked  bool     `json:"picked"`
	Votes   []string `json:"votes"` // who voted for it
	Health  *Health  `json:"health,omitempty"`
}

// PlanDay is one day of the week.
type PlanDay struct {
	Date  string     `json:"date"`
	Meals []PlanMeal `json:"meals"`
	// Chosen is the meal the day is going with: the picked one, or else
	// the one with the most votes so far; "" when nothing is suggested.
	Chosen string `json:"chosen"`
	// Away is who is away that day, from the calendar.
	Away []string `json:"away,omitempty"`
}

// Hint is something about the week as planned: a nudge ("watch") or praise ("good").
type Hint struct {
	ID           string        `json:"id"`
	Tone         string        `json:"tone"`
	Text         string        `json:"text"`
	Meals        []string      `json:"meals,omitempty"` // the meals it is about
	Tips         []string      `json:"tips,omitempty"`
	Alternatives []Alternative `json:"alternatives,omitempty"`
	// Instead says which meal the alternatives would replace.
	Instead string `json:"instead,omitempty"`
}

// Plan is a week of meals.
type Plan struct {
	From    string      `json:"from"`
	Days    []PlanDay   `json:"days"`
	Summary PlanSummary `json:"summary"`
	Hints   []Hint      `json:"hints"`
	// Ideas are recipes from the book for days still open: everyday ones,
	// not planned this week. A few favourites come first, then those not had
	// for longest.
	Ideas []Alternative `json:"ideas"`
	// Goals is how the week is doing on the paw-point bonuses.
	Goals WeekGoals `json:"goals"`
}

// PlanSummary counts the week's chosen meals.
type PlanSummary struct {
	Planned   int `json:"planned"`
	Everyday  int `json:"everyday"`
	Sometimes int `json:"sometimes"`
	Treat     int `json:"treat"`
	RedMeat   int `json:"redMeat"`
	Fish      int `json:"fish"`
	Legumes   int `json:"legumes"`
	Unrated   int `json:"unrated"` // not from the book, so not rated
}

func registerPlan(auth *router.RouterGroup[*core.RequestEvent]) {
	auth.GET("/plan", readPlan)
	auth.POST("/plan/pick", pickMeal)
	auth.POST("/plan/swap", swapMeal)
	auth.POST("/plan/shop", shopPlan)
	auth.GET("/health", readHealth)
}

// weekFrom reads ?from=2026-12-07 (any day: the week starts there); this
// week's Monday by default.
func weekFrom(s string) (time.Time, error) {
	if s == "" {
		return weekStart(time.Now()), nil
	}
	t, err := time.ParseInLocation(dayFormat, s, time.Local)
	if err != nil {
		return time.Time{}, fmt.Errorf("from: use a date like 2026-12-07")
	}
	return t, nil
}

func readPlan(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	from, err := weekFrom(e.Request.URL.Query().Get("from"))
	if err != nil {
		return e.BadRequestError(err.Error(), nil)
	}
	plan, err := buildPlan(e.App, hid, from)
	if err != nil {
		return e.InternalServerError("Couldn't read the plan.", err)
	}
	// Who's away each day (from the calendar), so nobody plans for them.
	if days, err := calendarDays(e.App, hid, from, from.AddDate(0, 0, 7), false); err == nil {
		away := AwayOn(days)
		for i := range plan.Days {
			plan.Days[i].Away = away[plan.Days[i].Date]
		}
	}
	return e.JSON(http.StatusOK, plan)
}

// readHealth rates every recipe in the household's book.
func readHealth(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	book, err := e.App.FindAllRecords("recipes", dbx.HashExp{"household": hid})
	if err != nil {
		return err
	}
	out := make(map[string]Health, len(book))
	for _, r := range book {
		out[r.Id] = rate(r)
	}
	return e.JSON(http.StatusOK, out)
}

func buildPlan(app core.App, hid string, from time.Time) (*Plan, error) {
	to := from.AddDate(0, 0, 7)
	meals, err := app.FindAllRecords("meals", dbx.And(
		dbx.HashExp{"household": hid},
		dbx.NewExp("day >= {:from} AND day < {:to}", dbx.Params{"from": from.Format(dayFormat), "to": to.Format(dayFormat)}),
	))
	if err != nil {
		return nil, err
	}
	sort.SliceStable(meals, func(i, j int) bool { return meals[i].GetString("created") < meals[j].GetString("created") })
	votes := map[string][]string{}
	if len(meals) > 0 {
		vs, err := app.FindAllRecords("meal_votes", dbx.HashExp{"household": hid})
		if err != nil {
			return nil, err
		}
		for _, v := range vs {
			votes[v.GetString("meal")] = append(votes[v.GetString("meal")], v.GetString("user"))
		}
	}
	book, err := app.FindAllRecords("recipes", dbx.HashExp{"household": hid})
	if err != nil {
		return nil, err
	}
	recipes := map[string]*core.Record{}
	rates := map[string]Health{}
	for _, r := range book {
		recipes[r.Id] = r
		rates[r.Id] = rate(r)
	}

	memory, err := recipeMemory(app, hid)
	if err != nil {
		return nil, err
	}

	plan := &Plan{From: from.Format(dayFormat), Hints: []Hint{}, Ideas: []Alternative{}}
	planned := map[string]bool{}
	byID := map[string]PlanMeal{}
	for d := 0; d < 7; d++ {
		day := PlanDay{Date: from.AddDate(0, 0, d).Format(dayFormat), Meals: []PlanMeal{}}
		best, bestVotes := "", -1
		for _, m := range meals {
			if m.GetString("day") != day.Date {
				continue
			}
			pm := PlanMeal{
				ID: m.Id, Title: m.GetString("title"), Note: m.GetString("note"), AddedBy: m.GetString("added_by"),
				Picked: m.GetBool("picked"), Votes: append([]string{}, votes[m.Id]...),
			}
			if rid := m.GetString("recipe"); recipes[rid] != nil {
				h := rates[rid]
				pm.Recipe, pm.Health = rid, &h
				planned[rid] = true
			}
			day.Meals = append(day.Meals, pm)
			byID[pm.ID] = pm
			switch {
			case pm.Picked:
				best, bestVotes = pm.ID, 1<<30
			case len(pm.Votes) > bestVotes:
				best, bestVotes = pm.ID, len(pm.Votes)
			}
		}
		day.Chosen = best
		plan.Days = append(plan.Days, day)
	}

	// How the week adds up, by each day's chosen meal.
	s := &plan.Summary
	var chosen []PlanMeal
	for _, d := range plan.Days {
		if d.Chosen == "" {
			continue
		}
		m := byID[d.Chosen]
		chosen = append(chosen, m)
		s.Planned++
		if m.Health == nil {
			s.Unrated++
			continue
		}
		switch m.Health.Level {
		case healthEveryday:
			s.Everyday++
		case healthSometimes:
			s.Sometimes++
		default:
			s.Treat++
		}
		if m.Health.RedMeat {
			s.RedMeat++
		}
		if m.Health.Fish {
			s.Fish++
		}
		if m.Health.Legumes {
			s.Legumes++
		}
	}
	liked := withoutDisliked(book, memory)
	plan.Hints = weekHints(*s, chosen, recipes, rates, planned, liked)
	plan.Ideas = ideas(app, hid, liked, rates, planned, memory, from)
	plan.Goals = weekGoals(app, hid, plan, from)
	return plan, nil
}

// weekHints looks at the week as a whole. It says nothing until a few days
// are planned, and never more than three things.
func weekHints(s PlanSummary, chosen []PlanMeal, recipes map[string]*core.Record, rates map[string]Health, planned map[string]bool, book []*core.Record) []Hint {
	hints := []Hint{}
	if s.Planned < 3 {
		return hints
	}
	heaviest := func(pred func(Health) bool) (PlanMeal, bool) {
		var best PlanMeal
		found := false
		for _, m := range chosen {
			if m.Health != nil && pred(*m.Health) && (!found || m.Health.Score < best.Health.Score) {
				best, found = m, true
			}
		}
		return best, found
	}
	about := func(pred func(Health) bool) []string {
		var ids []string
		for _, m := range chosen {
			if m.Health != nil && pred(*m.Health) {
				ids = append(ids, m.ID)
			}
		}
		return ids
	}
	swap := func(h *Hint, m PlanMeal) {
		r := recipes[m.Recipe]
		if r == nil {
			return
		}
		h.Instead = m.ID
		h.Tips = lighterTips(rates[m.Recipe])
		h.Alternatives = lighterThan(r, rates[m.Recipe], book, rates, planned)
	}

	isTreat := func(h Health) bool { return h.Level == healthTreat }
	if s.Treat >= 2 {
		h := Hint{ID: "treats", Tone: "watch", Meals: about(isTreat),
			Text: fmt.Sprintf("%s treat meals this week. Treats are part of the fun, but two or more in a week adds up. How about swapping one?", countWord(s.Treat))}
		if m, ok := heaviest(isTreat); ok {
			swap(&h, m)
		}
		hints = append(hints, h)
	}
	if s.RedMeat >= 3 {
		isRed := func(h Health) bool { return h.RedMeat }
		h := Hint{ID: "redmeat", Tone: "watch", Meals: about(isRed),
			Text: fmt.Sprintf("Red meat %s times this week. Chicken, fish or beans on one of those days?", strings.ToLower(countWord(s.RedMeat)))}
		if m, ok := heaviest(isRed); ok && (len(hints) == 0 || hints[0].Instead != m.ID) {
			swap(&h, m)
		}
		hints = append(hints, h)
	}
	rated := s.Planned - s.Unrated
	if s.Treat < 2 && rated >= 4 && s.Everyday*2 < rated {
		notEveryday := func(h Health) bool { return h.Level != healthEveryday }
		h := Hint{ID: "heavy", Tone: "watch", Meals: about(notEveryday),
			Text: "Most of this week's dinners are on the heavy side. One or two lighter ones would balance it out."}
		if m, ok := heaviest(notEveryday); ok {
			swap(&h, m)
		}
		hints = append(hints, h)
	}
	if s.Planned >= 5 && s.Fish == 0 && s.Legumes == 0 {
		h := Hint{ID: "fishbeans", Tone: "watch",
			Text: "No fish, beans or lentils this week. They're worth a day or two."}
		for _, r := range book {
			rh := rates[r.Id]
			if (rh.Fish || rh.Legumes) && !planned[r.Id] && rh.Level != healthTreat && forDinner(r) && len(h.Alternatives) < 3 {
				h.Alternatives = append(h.Alternatives, alternative(r, rh, false))
			}
		}
		hints = append(hints, h)
	}
	if len(hints) == 0 && rated >= 5 && s.Everyday >= rated-1 && s.Treat == 0 {
		hints = append(hints, Hint{ID: "green", Tone: "good", Text: "A light, varied week. Haku approves (from the sofa)."})
	}
	if len(hints) > 3 {
		hints = hints[:3]
	}
	return hints
}

func countWord(n int) string {
	words := []string{"No", "One", "Two", "Three", "Four", "Five", "Six", "Seven"}
	if n >= 0 && n < len(words) {
		return words[n]
	}
	return fmt.Sprint(n)
}

// ideas are recipes for the days still open: a few favourites that weren't
// had lately, then everyday and lighter ones, then those planned or cooked
// longest ago.
func ideas(app core.App, hid string, book []*core.Record, rates map[string]Health, planned map[string]bool, memory map[string]Memory, from time.Time) []Alternative {
	last := map[string]string{} // recipe → the last day it was planned or cooked
	for id, m := range memory {
		last[id] = m.Last
	}
	if past, err := app.FindAllRecords("meals", dbx.HashExp{"household": hid}); err == nil {
		for _, m := range past {
			if d := m.GetString("day"); d > last[m.GetString("recipe")] {
				last[m.GetString("recipe")] = d
			}
		}
	}
	var rs []*core.Record
	for _, r := range book {
		if !planned[r.Id] && rates[r.Id].Level != healthTreat && forDinner(r) {
			rs = append(rs, r)
		}
	}
	sort.SliceStable(rs, func(i, j int) bool {
		hi, hj := rates[rs[i].Id], rates[rs[j].Id]
		if levelRank(hi.Level) != levelRank(hj.Level) {
			return levelRank(hi.Level) < levelRank(hj.Level)
		}
		return last[rs[i].Id] < last[rs[j].Id]
	})
	rs = favouritesFirst(rs, memory, last, from)
	out := []Alternative{}
	for _, r := range rs {
		if len(out) == 6 {
			break
		}
		h := rates[r.Id]
		why := "an everyday meal"
		if h.Level == healthSometimes {
			why = "fine now and then"
		}
		m := memory[r.Id]
		switch {
		case m.Last != "":
			why += ", last made " + agoInWords(m.Last, time.Now())
		case last[r.Id] == "":
			why += ", not planned before"
		}
		out = append(out, Alternative{Recipe: r.Id, Title: r.GetString("title"), Level: h.Level, Why: why, Favourite: m.Favourite})
	}
	return out
}

// pickMeal settles a day on one meal (or, with picked false, unsettles it).
// Picking one unpicks the others that day. Says what it earned.
func pickMeal(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	var body struct {
		Meal   string `json:"meal"`
		Picked *bool  `json:"picked"`
	}
	if err := e.BindBody(&body); err != nil {
		return e.BadRequestError("Invalid body.", err)
	}
	meal, err := e.App.FindRecordById("meals", body.Meal)
	if err != nil || meal.GetString("household") != hid {
		return e.NotFoundError("That meal isn't on the plan any more.", nil)
	}
	out, err := pick(e.App, hid, e.Auth.Id, meal, body.Picked == nil || *body.Picked)
	if err != nil {
		return e.InternalServerError("Couldn't pick it.", err)
	}
	return e.JSON(http.StatusOK, out)
}

// pick picks (or unpicks) a meal. The first time a meal is picked it earns
// points and paw points by how healthy it is, and the week may earn a bonus.
func pick(app core.App, hid, uid string, meal *core.Record, picked bool) (PickResult, error) {
	out := PickResult{Bonuses: []string{}}
	first := false
	wasPicked := meal.GetBool("picked")
	err := app.RunInTransaction(func(tx core.App) error {
		if picked {
			others, err := tx.FindAllRecords("meals", dbx.HashExp{"household": hid, "day": meal.GetString("day"), "picked": true})
			if err != nil {
				return err
			}
			for _, o := range others {
				if o.Id != meal.Id {
					o.Set("picked", false)
					if err := tx.Save(o); err != nil {
						return err
					}
				}
			}
		}
		meal.Set("picked", picked)
		if picked && !meal.GetBool("counted") {
			meal.Set("counted", true)
			first = true
		}
		return tx.Save(meal)
	})
	// Tonight's dinner, to the household's phones: when it's newly picked, and
	// not again for a while when someone changes their mind.
	if err == nil && picked && !wasPicked && meal.GetString("day") == time.Now().Format(dayFormat) && dinnerNews.allowed(hid) {
		dinnerNews.failed(hid)
		who := ""
		if u, err := app.FindRecordById("users", uid); err == nil {
			who = "Picked by " + nameOf(u) + "."
		}
		sendNews(app, hid, News{By: uid, Title: "Dinner tonight: " + meal.GetString("title"), Body: who, Tags: "fork_and_knife", Open: "plan", Keep: 8 * time.Hour})
	}
	if err != nil || !first {
		return out, err
	}
	kind, paws := kindPicked, 0
	if r, err := app.FindRecordById("recipes", meal.GetString("recipe")); err == nil {
		switch rate(r).Level {
		case healthEveryday:
			kind, paws = kindPickedEveryday, pawsFor[kindPickedEveryday]
		case healthSometimes:
			paws = pawsFor[kindPicked]
		}
	}
	// One dinner a day: suggesting more meals for the day and picking each in
	// turn earns nothing more (whoever picked first). Changing to a healthier
	// one still earns what that is worth.
	day := "day:" + meal.GetString("day")
	if _, err := app.FindFirstRecordByFilter("activity", "household = {:h} && ref = {:r} && kind = {:k}",
		dbx.Params{"h": hid, "r": day, "k": kind}); err == nil {
		return out, nil
	}
	out.Points, out.Paws = pointsFor[kind], paws
	awardPaws(app, hid, uid, kind, out.Points, paws, meal.GetString("title"), day)
	if day, err := time.ParseInLocation(dayFormat, meal.GetString("day"), time.Local); err == nil {
		out.Bonuses = planBonuses(app, hid, uid, weekStart(day))
	}
	return out, nil
}

// shopPlan adds the ingredients of the week's chosen meals to a list,
// merged with what's on it already.
func shopPlan(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	var body struct {
		From string `json:"from"`
		List string `json:"list"`
		// Days limits it to some days (2026-12-08...); all of the week when empty.
		Days []string `json:"days"`
	}
	if err := e.BindBody(&body); err != nil {
		return e.BadRequestError("Invalid body.", err)
	}
	from, err := weekFrom(body.From)
	if err != nil {
		return e.BadRequestError(err.Error(), nil)
	}
	list, err := e.App.FindRecordById("lists", body.List)
	if err != nil || list.GetString("household") != hid ||
		(!list.GetBool("shared") && list.GetString("owner") != e.Auth.Id) {
		return e.NotFoundError("List not found.", nil)
	}
	plan, err := buildPlan(e.App, hid, from)
	if err != nil {
		return e.InternalServerError("Couldn't read the plan.", err)
	}
	only := map[string]bool{}
	for _, d := range body.Days {
		only[d] = true
	}
	added := 0
	err = e.App.RunInTransaction(func(tx core.App) error {
		for _, d := range plan.Days {
			if d.Chosen == "" || (len(only) > 0 && !only[d.Date]) {
				continue
			}
			var m PlanMeal
			for _, x := range d.Meals {
				if x.ID == d.Chosen {
					m = x
				}
			}
			if m.Recipe == "" {
				continue
			}
			r, err := tx.FindRecordById("recipes", m.Recipe)
			if err != nil {
				continue
			}
			var ings []Ingredient
			_ = r.UnmarshalJSONField("ingredients", &ings)
			if len(ings) == 0 {
				continue
			}
			if err := mergeIntoList(tx, list, ings, r.GetString("title"), e.Auth.Id); err != nil {
				return err
			}
			added++
		}
		return nil
	})
	if err != nil {
		return e.InternalServerError("Couldn't add to the list.", err)
	}
	if added > 0 {
		awardOnce(e.App, hid, e.Auth.Id, kindAdded, 5, fmt.Sprintf("the week's shopping (%d meals)", added), "week:"+from.Format(dayFormat))
	}
	return e.JSON(http.StatusOK, map[string]int{"meals": added})
}
