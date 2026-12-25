package hearth

import (
	"fmt"
	"net/http"
	"sort"
	"strings"
	"time"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/migrations"
	"github.com/pocketbase/pocketbase/tools/router"
	"github.com/pocketbase/pocketbase/tools/types"
)

// Recipe memory: what the household thought of a dish and when it last had
// it. Everyone gives a recipe their own thumb up or down (recipe_ratings),
// and each time someone cooks it, that day is kept with their note for next
// time, such as "less salt" (cookings). The meal plan suggests the favourites
// and leaves out what nobody liked (see plan.go).

const (
	verdictUp   = "up"
	verdictDown = "down"
)

func init() {
	migrations.Register(func(app core.App) error {
		households, err := app.FindCollectionByNameOrId("households")
		if err != nil {
			return err
		}
		users, err := app.FindCollectionByNameOrId("users")
		if err != nil {
			return err
		}
		recipes, err := app.FindCollectionByNameOrId("recipes")
		if err != nil {
			return err
		}

		ratings := core.NewBaseCollection("recipe_ratings")
		ratings.Fields.Add(
			&core.RelationField{Name: "household", CollectionId: households.Id, MaxSelect: 1, Required: true, CascadeDelete: true},
			&core.RelationField{Name: "recipe", CollectionId: recipes.Id, MaxSelect: 1, Required: true, CascadeDelete: true},
			&core.RelationField{Name: "user", CollectionId: users.Id, MaxSelect: 1, Required: true, CascadeDelete: true},
			&core.SelectField{Name: "verdict", MaxSelect: 1, Required: true, Values: []string{verdictUp, verdictDown}},
			&core.AutodateField{Name: "created", OnCreate: true},
			&core.AutodateField{Name: "updated", OnCreate: true, OnUpdate: true},
		)
		ratings.AddIndex("idx_recipe_ratings_once", true, "recipe, user", "")
		// Changed through POST /recipes/{id}/rate only.
		ratings.ListRule = types.Pointer(ruleMember)
		ratings.ViewRule = types.Pointer(ruleMember)
		if err := app.Save(ratings); err != nil {
			return err
		}

		cookings := core.NewBaseCollection("cookings")
		cookings.Fields.Add(
			&core.RelationField{Name: "household", CollectionId: households.Id, MaxSelect: 1, Required: true, CascadeDelete: true},
			&core.RelationField{Name: "recipe", CollectionId: recipes.Id, MaxSelect: 1, Required: true, CascadeDelete: true},
			// Who cooked it; empty once they delete their account.
			&core.RelationField{Name: "user", CollectionId: users.Id, MaxSelect: 1},
			// The day, as 2026-12-08.
			&core.TextField{Name: "day", Required: true, Pattern: `^\d{4}-\d{2}-\d{2}$`},
			&core.TextField{Name: "note", Max: 1000},
			&core.AutodateField{Name: "created", OnCreate: true},
			&core.AutodateField{Name: "updated", OnCreate: true, OnUpdate: true},
		)
		cookings.AddIndex("idx_cookings_recipe", false, "household, recipe, day", "")
		// Made through POST /recipes/{id}/cooked. Your own note can be changed;
		// anyone may take an entry out, as with the recipes themselves.
		cookings.ListRule = types.Pointer(ruleMember)
		cookings.ViewRule = types.Pointer(ruleMember)
		cookings.UpdateRule = types.Pointer(ruleMember + ` && user = @request.auth.id && ` + ruleKeepHousehold +
			` && @request.body.recipe:isset = false && @request.body.user:isset = false && @request.body.day:isset = false`)
		cookings.DeleteRule = types.Pointer(ruleMember)
		if err := app.Save(cookings); err != nil {
			return err
		}
		return rememberPastCookings(app)
	}, func(app core.App) error {
		for _, name := range []string{"cookings", "recipe_ratings"} {
			if c, err := app.FindCollectionByNameOrId(name); err == nil {
				if err := app.Delete(c); err != nil {
					return err
				}
			}
		}
		return nil
	}, "1766995200_hearth_memory.go")
}

// rememberPastCookings fills in what was cooked before Hearth kept track,
// from the game's log. That only has the recipe's title, so a recipe renamed
// since, or one of two with the same title, is left out.
func rememberPastCookings(app core.App) error {
	log, err := app.FindAllRecords("activity", dbx.HashExp{"kind": kindCooked})
	if err != nil || len(log) == 0 {
		return err
	}
	book, err := app.FindAllRecords("recipes")
	if err != nil {
		return err
	}
	byTitle := map[string][]string{}
	for _, r := range book {
		k := r.GetString("household") + "\n" + r.GetString("title")
		byTitle[k] = append(byTitle[k], r.Id)
	}
	for _, a := range log {
		ids := byTitle[a.GetString("household")+"\n"+a.GetString("label")]
		if len(ids) != 1 {
			continue
		}
		day := a.GetDateTime("created").Time().In(time.Local).Format(dayFormat)
		if _, err := saveCooking(app, a.GetString("household"), ids[0], a.GetString("user"), day, nil); err != nil {
			return err
		}
	}
	return nil
}

// Memory is what the household remembers about one recipe.
type Memory struct {
	Last  string   `json:"last,omitempty"` // the day it was last cooked
	Times int      `json:"times"`          // on how many days it was cooked
	Up    []string `json:"up"`             // who likes it
	Down  []string `json:"down"`           // who doesn't
	// Favourite: more people like it than don't.
	Favourite bool `json:"favourite"`
}

// disliked: more people don't like it than do.
func (m Memory) disliked() bool { return len(m.Down) > len(m.Up) }

func registerMemory(auth *router.RouterGroup[*core.RequestEvent]) {
	auth.GET("/memory", func(e *core.RequestEvent) error {
		hid, err := householdOf(e)
		if err != nil {
			return err
		}
		out, err := recipeMemory(e.App, hid)
		if err != nil {
			return e.InternalServerError("Couldn't read what was cooked.", err)
		}
		return e.JSON(http.StatusOK, out)
	})
	auth.POST("/recipes/{id}/rate", rateRecipe)
	auth.POST("/recipes/{id}/cooked", cookedRecipe)
}

// recipeMemory reads the memory of every recipe that was cooked or rated.
// Only the thumbs of people who are in the household now count.
func recipeMemory(app core.App, hid string) (map[string]Memory, error) {
	out := map[string]Memory{}
	get := func(id string) Memory {
		if m, ok := out[id]; ok {
			return m
		}
		return Memory{Up: []string{}, Down: []string{}}
	}
	cookings, err := app.FindAllRecords("cookings", dbx.HashExp{"household": hid})
	if err != nil {
		return nil, err
	}
	seen := map[string]bool{}
	for _, c := range cookings {
		id, day := c.GetString("recipe"), c.GetString("day")
		m := get(id)
		if day > m.Last {
			m.Last = day
		}
		if !seen[id+day] {
			seen[id+day] = true
			m.Times++
		}
		out[id] = m
	}
	users, err := app.FindAllRecords("users", dbx.HashExp{"household": hid})
	if err != nil {
		return nil, err
	}
	here := map[string]bool{}
	for _, u := range users {
		here[u.Id] = true
	}
	ratings, err := app.FindAllRecords("recipe_ratings", dbx.HashExp{"household": hid})
	if err != nil {
		return nil, err
	}
	for _, r := range ratings {
		uid := r.GetString("user")
		if !here[uid] {
			continue
		}
		m := get(r.GetString("recipe"))
		if r.GetString("verdict") == verdictUp {
			m.Up = append(m.Up, uid)
		} else {
			m.Down = append(m.Down, uid)
		}
		m.Favourite = len(m.Up) > len(m.Down)
		out[r.GetString("recipe")] = m
	}
	return out, nil
}

// recipeOf is the recipe in the request's path, if it's the household's.
func recipeOf(e *core.RequestEvent, hid string) (*core.Record, error) {
	recipe, err := e.App.FindRecordById("recipes", e.Request.PathValue("id"))
	if err != nil || recipe.GetString("household") != hid {
		return nil, e.NotFoundError("Recipe not found.", nil)
	}
	return recipe, nil
}

func validVerdict(v string) bool { return v == "" || v == verdictUp || v == verdictDown }

// rateRecipe sets your own thumb for a recipe: "up", "down", or "" to take it back.
func rateRecipe(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	recipe, err := recipeOf(e, hid)
	if err != nil {
		return err
	}
	var body struct {
		Verdict string `json:"verdict"`
	}
	if err := e.BindBody(&body); err != nil || !validVerdict(body.Verdict) {
		return e.BadRequestError("Rate it up or down.", err)
	}
	if err := saveVerdict(e.App, hid, recipe.Id, e.Auth.Id, body.Verdict); err != nil {
		return e.InternalServerError("Couldn't save that.", err)
	}
	return e.JSON(http.StatusOK, map[string]string{"verdict": body.Verdict})
}

func saveVerdict(app core.App, hid, recipe, uid, verdict string) error {
	return app.RunInTransaction(func(tx core.App) error {
		r, err := tx.FindFirstRecordByFilter("recipe_ratings", "recipe = {:r} && user = {:u}", dbx.Params{"r": recipe, "u": uid})
		if verdict == "" {
			if err != nil {
				return nil // nothing to take back
			}
			return tx.Delete(r)
		}
		if err != nil {
			c, err := tx.FindCollectionByNameOrId("recipe_ratings")
			if err != nil {
				return err
			}
			r = core.NewRecord(c)
			r.Set("household", hid)
			r.Set("recipe", recipe)
			r.Set("user", uid)
		}
		r.Set("verdict", verdict)
		return tx.Save(r)
	})
}

// saveCooking keeps that uid cooked the recipe that day: one entry per person
// and day, so saying it again only changes the note (nil leaves it).
func saveCooking(app core.App, hid, recipe, uid, day string, note *string) (*core.Record, error) {
	var out *core.Record
	err := app.RunInTransaction(func(tx core.App) error {
		r, err := tx.FindFirstRecordByFilter("cookings", "recipe = {:r} && user = {:u} && day = {:d}",
			dbx.Params{"r": recipe, "u": uid, "d": day})
		if err != nil {
			c, err := tx.FindCollectionByNameOrId("cookings")
			if err != nil {
				return err
			}
			r = core.NewRecord(c)
			r.Set("household", hid)
			r.Set("recipe", recipe)
			r.Set("user", uid)
			r.Set("day", day)
		} else if note == nil {
			out = r
			return nil
		}
		if note != nil {
			r.Set("note", strings.TrimSpace(*note))
		}
		out = r
		return tx.Save(r)
	})
	return out, err
}

// cookedRecipe: someone cooked a recipe from the book. It's remembered with
// their note and thumb, if they gave any, and earns points once a day per
// recipe. Calling it again the same day adds the note or thumb.
func cookedRecipe(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	recipe, err := recipeOf(e, hid)
	if err != nil {
		return err
	}
	var body struct {
		Note    *string `json:"note"`
		Verdict *string `json:"verdict"`
	}
	if err := e.BindBody(&body); err != nil {
		return e.BadRequestError("Invalid body.", err)
	}
	if body.Verdict != nil && !validVerdict(*body.Verdict) {
		return e.BadRequestError("Rate it up or down.", nil)
	}
	if body.Note != nil && len([]rune(strings.TrimSpace(*body.Note))) > 1000 {
		return e.BadRequestError("That note is too long: 1000 characters at most.", nil)
	}
	if _, err := saveCooking(e.App, hid, recipe.Id, e.Auth.Id, time.Now().Format(dayFormat), body.Note); err != nil {
		return e.InternalServerError("Couldn't save that.", err)
	}
	if body.Verdict != nil {
		if err := saveVerdict(e.App, hid, recipe.Id, e.Auth.Id, *body.Verdict); err != nil {
			return e.InternalServerError("Couldn't save that.", err)
		}
	}

	title := recipe.GetString("title")
	_, err = e.App.FindFirstRecordByFilter("activity", "household = {:h} && kind = {:k} && label = {:l} && created >= {:t}",
		dbx.Params{"h": hid, "k": kindCooked, "l": title, "t": startOfToday()})
	if err == nil {
		return e.JSON(http.StatusOK, map[string]any{"points": 0, "already": true})
	}
	paws := 0
	if rate(recipe).Level == healthEveryday {
		paws = pawsForCookingEveryday
	}
	awardPaws(e.App, hid, e.Auth.Id, kindCooked, pointsFor[kindCooked], paws, title)
	return e.JSON(http.StatusOK, map[string]any{"points": pointsFor[kindCooked], "paws": paws})
}

// withoutDisliked is the book without what the household didn't like, for
// everything the meal plan suggests.
func withoutDisliked(book []*core.Record, memory map[string]Memory) []*core.Record {
	out := make([]*core.Record, 0, len(book))
	for _, r := range book {
		if !memory[r.Id].disliked() {
			out = append(out, r)
		}
	}
	return out
}

const (
	// Favourites come first among the plan's ideas, but only a few, so there's
	// room for others, and not those had in the last two weeks.
	favouriteIdeas    = 3
	favouriteRestDays = 14
)

// favouritesFirst moves the first few favourites that weren't had lately to
// the front, keeping the order otherwise. last is the day each was last had.
func favouritesFirst(rs []*core.Record, memory map[string]Memory, last map[string]string, from time.Time) []*core.Record {
	since := from.AddDate(0, 0, -favouriteRestDays).Format(dayFormat)
	n := 0
	front := map[string]bool{}
	for _, r := range rs {
		if n < favouriteIdeas && memory[r.Id].Favourite && last[r.Id] < since {
			front[r.Id] = true
			n++
		}
	}
	sort.SliceStable(rs, func(i, j int) bool { return front[rs[i].Id] && !front[rs[j].Id] })
	return rs
}

// agoInWords is how long ago a day was: "yesterday", "3 weeks ago".
func agoInWords(day string, now time.Time) string {
	d, err := time.Parse(dayFormat, day)
	if err != nil {
		return ""
	}
	today, _ := time.Parse(dayFormat, now.Format(dayFormat))
	days := int(today.Sub(d).Hours() / 24)
	switch {
	case days <= 0:
		return "today"
	case days == 1:
		return "yesterday"
	case days < 14:
		return fmt.Sprintf("%d days ago", days)
	case days < 60:
		return fmt.Sprintf("%d weeks ago", days/7)
	case days < 365:
		return fmt.Sprintf("%d months ago", days/30)
	case days < 730:
		return "over a year ago"
	}
	return fmt.Sprintf("%d years ago", days/365)
}
