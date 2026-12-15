package hearth

import (
	"crypto/rand"
	"crypto/subtle"
	"encoding/hex"
	"net/http"
	"strings"
	"time"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/tools/router"
	"github.com/pocketbase/pocketbase/tools/types"
)

// award writes a line to the household's activity log. The game is a bonus:
// a failure here is logged, never shown to the person who ticked something.
func award(app core.App, household, user, kind string, points int, label string) {
	saveAward(app, household, user, kind, points, label, "")
}

func saveAward(app core.App, household, user, kind string, points int, label, ref string) {
	col, err := app.FindCollectionByNameOrId("activity")
	if err != nil {
		app.Logger().Warn("activity: no collection", "error", err)
		return
	}
	r := core.NewRecord(col)
	r.Set("household", household)
	r.Set("user", user)
	r.Set("kind", kind)
	r.Set("points", points)
	if len(label) > 200 {
		label = label[:200]
	}
	r.Set("label", label)
	r.Set("ref", ref)
	if err := app.Save(r); err != nil {
		app.Logger().Warn("activity: not saved", "kind", kind, "error", err)
	}
}

// registerGameHooks awards points for what people do through the record API.
// Things done through Hearth's own routes are awarded there.
func registerGameHooks(app core.App) {
	app.OnRecordUpdateRequest("items").BindFunc(func(e *core.RecordRequestEvent) error {
		was := e.Record.Original().GetBool("checked")
		if err := e.Next(); err != nil {
			return err
		}
		if !was && e.Record.GetBool("checked") && e.Auth != nil {
			if hid := e.Auth.GetString("household"); hid != "" {
				// The log is seen by everyone (and the TV): what's on a private
				// list stays private.
				label := e.Record.GetString("name")
				if list, err := e.App.FindRecordById("lists", e.Record.GetString("list")); err != nil || !list.GetBool("shared") {
					label = "something on a private list"
				}
				awardOnce(e.App, hid, e.Auth.Id, kindBought, pointsFor[kindBought], label, "item:"+e.Record.Id)
			}
		}
		return nil
	})
	app.OnRecordUpdateRequest("pantry").BindFunc(func(e *core.RecordRequestEvent) error {
		was := e.Record.Original().GetBool("out_of_stock")
		if err := e.Next(); err != nil {
			return err
		}
		if was && !e.Record.GetBool("out_of_stock") && e.Auth != nil {
			awardOnce(e.App, e.Record.GetString("household"), e.Auth.Id, kindRestocked, pointsFor[kindRestocked], e.Record.GetString("name"), "pantry:"+e.Record.Id)
		}
		return nil
	})
	created := map[string]struct{ kind, label, private string }{
		"lists":   {kindList, "name", "a private list"},
		"notes":   {kindNote, "title", "a private note"},
		"recipes": {kindRecipe, "title", ""}, // recipes are always shared
	}
	for collection, c := range created {
		app.OnRecordCreateRequest(collection).BindFunc(func(e *core.RecordRequestEvent) error {
			if err := e.Next(); err != nil {
				return err
			}
			if e.Auth != nil && e.Auth.Collection().Name == "users" {
				label := e.Record.GetString(c.label)
				if c.private != "" && !e.Record.GetBool("shared") {
					label = c.private
				}
				award(e.App, e.Record.GetString("household"), e.Auth.Id, c.kind, pointsFor[c.kind], label)
			}
			return nil
		})
	}
}

// registerGame adds the game's routes: g is /api/hearth, auth the part of it
// that needs a signed-in member.
func registerGame(g, auth *router.RouterGroup[*core.RequestEvent]) {
	auth.GET("/game", func(e *core.RequestEvent) error {
		hid, err := householdOf(e)
		if err != nil {
			return err
		}
		game, err := loadGame(e.App, hid, time.Now())
		if err != nil {
			return e.InternalServerError("Couldn't load the game.", err)
		}
		return e.JSON(http.StatusOK, game)
	})
	auth.POST("/pets/{pet}", petPet)
	auth.POST("/recipes/{id}/cooked", cookedRecipe)
	auth.POST("/dashboard-token", dashboardToken)

	// For a TV dashboard such as PiDash: the household's token instead of a sign-in.
	g.GET("/dashboard", func(e *core.RequestEvent) error {
		hid, ok := dashboardHousehold(e)
		if !ok {
			return e.UnauthorizedError("Connect the dashboard again: the token is wrong or was replaced.", nil)
		}
		game, err := loadGame(e.App, hid, time.Now())
		if err != nil {
			return e.InternalServerError("Couldn't load the game.", err)
		}
		today := time.Now()
		today = time.Date(today.Year(), today.Month(), today.Day(), 0, 0, 0, 0, time.Local)
		game.Upcoming, _ = calendarDays(e.App, hid, today, today.AddDate(0, 0, 14), true)
		return e.JSON(http.StatusOK, game)
	})
	g.POST("/dashboard/event", dashboardEvent)
}

// loadGame reads a household's log and members and works out the game.
func loadGame(app core.App, hid string, now time.Time) (Game, error) {
	household, err := app.FindRecordById("households", hid)
	if err != nil {
		return Game{}, err
	}
	users, err := app.FindAllRecords("users", dbx.HashExp{"household": hid})
	if err != nil {
		return Game{}, err
	}
	names := map[string]string{}
	var ids []string
	for _, u := range users {
		name := u.GetString("name")
		if name == "" {
			name = strings.SplitN(u.Email(), "@", 2)[0]
		}
		names[u.Id] = name
		ids = append(ids, u.Id)
	}
	records, err := app.FindAllRecords("activity", dbx.HashExp{"household": hid})
	if err != nil {
		return Game{}, err
	}
	events := make([]event, 0, len(records))
	for _, r := range records {
		events = append(events, event{
			User: r.GetString("user"), Kind: r.GetString("kind"), Points: r.GetInt("points"), Paws: r.GetInt("paws"),
			Label: r.GetString("label"), At: r.GetDateTime("created").Time().In(now.Location()),
		})
	}
	tv := household.GetString("dashboard_token") != ""
	g := buildGame(hid, household.GetString("name"), names, ids, events, tv, now)
	unlocked := map[string]bool{}
	for _, t := range g.Toys {
		unlocked[t.ID] = t.Unlocked
	}
	g.Paws, g.Shop, g.Wardrobe, err = loadShop(app, household, unlocked, now)
	g.Recap = recapFor(app, hid, names, events, now)
	return g, err
}

// countToday is how often kind was logged today, by user ("" for anyone).
func countToday(app core.App, hid, user, kind string) int {
	where := dbx.HashExp{"household": hid, "kind": kind}
	if user != "" {
		where["user"] = user
	}
	n, err := app.CountRecords("activity", where, dbx.NewExp("[[created]] >= {:t}", dbx.Params{"t": startOfToday()}))
	if err != nil {
		return 0
	}
	return int(n)
}

// startOfToday is local midnight, as stored dates are written (UTC).
func startOfToday() string {
	now := time.Now()
	return time.Date(now.Year(), now.Month(), now.Day(), 0, 0, 0, 0, now.Location()).UTC().Format(types.DefaultDateLayout)
}

// petPet: bongo Haku or cuddle Milo. The first few a day are worth a point.
func petPet(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	kind := map[string]string{petHaku: kindBongo, petMilo: kindCuddle}[e.Request.PathValue("pet")]
	if kind == "" {
		return e.NotFoundError("Hearth only knows Haku and Milo.", nil)
	}
	today := countToday(e.App, hid, e.Auth.Id, kind)
	if today >= 40 {
		// They've had enough for today; it still makes them happy, just isn't logged.
		return e.JSON(http.StatusOK, map[string]any{"points": 0})
	}
	points := 0
	if today < pettingPointsPerDay {
		points = 1
	}
	label := "Haku"
	if kind == kindCuddle {
		label = "Milo"
	}
	award(e.App, hid, e.Auth.Id, kind, points, label)
	return e.JSON(http.StatusOK, map[string]any{"points": points})
}

// cookedRecipe: someone cooked a recipe from the book. Once a day per recipe.
func cookedRecipe(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	recipe, err := e.App.FindRecordById("recipes", e.Request.PathValue("id"))
	if err != nil || recipe.GetString("household") != hid {
		return e.NotFoundError("Recipe not found.", nil)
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

// dashboardToken makes (or with {"off": true} removes) the household's token
// for a TV dashboard. Making a new one disconnects the old dashboard.
func dashboardToken(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	var body struct {
		Off bool `json:"off"`
	}
	_ = e.BindBody(&body)
	household, err := e.App.FindRecordById("households", hid)
	if err != nil {
		return e.NotFoundError("Household not found.", nil)
	}
	token := ""
	if !body.Off {
		b := make([]byte, 24)
		if _, err := rand.Read(b); err != nil {
			return err
		}
		token = "hd_" + hex.EncodeToString(b)
	}
	household.Set("dashboard_token", token)
	if err := e.App.Save(household); err != nil {
		return e.InternalServerError("Couldn't save that.", err)
	}
	return e.JSON(http.StatusOK, map[string]any{"token": token})
}

// dashboardHousehold finds the household whose token the request carries
// ("Authorization: Bearer hd_...").
func dashboardHousehold(e *core.RequestEvent) (string, bool) {
	token := strings.TrimSpace(strings.TrimPrefix(e.Request.Header.Get("Authorization"), "Bearer "))
	if !strings.HasPrefix(token, "hd_") || len(token) < 20 {
		return "", false
	}
	r, err := e.App.FindFirstRecordByFilter("households", "dashboard_token = {:t}", dbx.Params{"t": token})
	if err != nil || subtle.ConstantTimeCompare([]byte(r.GetString("dashboard_token")), []byte(token)) != 1 {
		return "", false
	}
	return r.Id, true
}

// dashboardEvent: the TV reports something the household did there.
// Only TV kinds, and a sensible number a day.
func dashboardEvent(e *core.RequestEvent) error {
	hid, ok := dashboardHousehold(e)
	if !ok {
		return e.UnauthorizedError("Connect the dashboard again: the token is wrong or was replaced.", nil)
	}
	var body struct {
		Kind  string `json:"kind"`
		Label string `json:"label"`
	}
	if err := e.BindBody(&body); err != nil {
		return e.BadRequestError("Invalid body.", err)
	}
	if body.Kind != kindTVQuiz {
		return e.BadRequestError("Unknown kind.", nil)
	}
	if countToday(e.App, hid, "", body.Kind) >= 40 {
		return e.JSON(http.StatusOK, map[string]any{"points": 0})
	}
	award(e.App, hid, "", body.Kind, pointsFor[body.Kind], body.Label)
	return e.JSON(http.StatusOK, map[string]any{"points": pointsFor[body.Kind]})
}
