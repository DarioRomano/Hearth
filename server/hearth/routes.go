package hearth

import (
	"crypto/rand"
	"fmt"
	"math/big"
	"net/http"
	"os"
	"strings"
	"sync"
	"time"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/apis"
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/tools/types"
)

// Config comes from the environment, see README. The settings collection on
// the admin page can override it (see settings.go).
type Config struct {
	AnthropicAPIKey string
	GeminiAPIKey    string
	GeminiModel     string // empty for the default
	AllowSignup     bool
	// NtfyURL is an ntfy topic for news to phones (see more.go); the admin page can set it too.
	NtfyURL string
	// RecipeInbox is the folder with scanned cookbooks (see inbox.go); the admin page can set it too.
	RecipeInbox string
	// Share is Hearth's shared folder on a Synology NAS; empty elsewhere.
	Share string
	// DSM is where the NAS's own login API answers, for signing in with a
	// Synology account (see dsm.go): addresses with spaces between; empty elsewhere.
	DSM string
}

func ConfigFromEnv() Config {
	gemini := strings.TrimSpace(os.Getenv("GEMINI_API_KEY"))
	if gemini == "" {
		gemini = strings.TrimSpace(os.Getenv("GOOGLE_API_KEY"))
	}
	return Config{
		AnthropicAPIKey: strings.TrimSpace(os.Getenv("ANTHROPIC_API_KEY")),
		GeminiAPIKey:    gemini,
		GeminiModel:     strings.TrimSpace(os.Getenv("HEARTH_GEMINI_MODEL")),
		AllowSignup:     os.Getenv("HEARTH_ALLOW_SIGNUP") != "false",
		NtfyURL:         strings.TrimSpace(os.Getenv("HEARTH_NTFY_URL")),
		RecipeInbox:     strings.TrimSpace(os.Getenv("HEARTH_RECIPE_INBOX")),
		Share:           strings.TrimSpace(os.Getenv("HEARTH_SHARE")),
		DSM:             dsmFromEnv(),
	}
}

// Register adds Hearth's hooks and /api/hearth routes to the app.
func Register(app core.App, cfg Config) {
	register(app, cfg, newScanner)
}

func register(app core.App, cfg Config, scanners func(scanKey) recognizer) {
	settings := &settingsState{cfg: cfg, newScanner: scanners}
	registerBasePath(app)
	registerGameHooks(app)
	registerMoreHooks(app, cfg)
	registerNewsHooks(app)
	registerIconHooks(app)
	registerCalendarHooks(app)
	inbox := newInbox(app, cfg, settings)
	inbox.schedule()
	backups := registerBackupHooks(app)
	dsm := registerDSM(app, cfg, settings)
	app.OnRecordCreateRequest("users").BindFunc(func(e *core.RecordRequestEvent) error {
		if !settings.signupOpen(e.App) && !e.HasSuperuserAuth() {
			return e.ForbiddenError("Sign-ups are turned off on this server. Ask the owner to create your account.", nil)
		}
		return e.Next()
	})

	app.OnServe().BindFunc(func(se *core.ServeEvent) error {
		g := se.Router.Group("/api/hearth")

		g.GET("/config", func(e *core.RequestEvent) error {
			scanner, service := settings.scannerFor(e.App)
			out := map[string]any{
				"scanEnabled":   scanner != nil,
				"scanWith":      map[string]string{scanClaude: "Claude", scanGemini: "Gemini"}[service], // "" when off
				"signupEnabled": settings.signupOpen(e.App),
				// News goes to phones (news.go), e.g. "at the shop".
				"news": true,
			}
			dsm.config(out)
			// This version, the newest one, and whether the NAS is behind (updates.go).
			for k, v := range updateInfo() {
				out[k] = v
			}
			return e.JSON(http.StatusOK, out)
		})
		registerUpdates(g)

		auth := g.Group("")
		auth.Bind(apis.RequireAuth("users"))
		auth.POST("/household", createHousehold)
		auth.POST("/join", joinHousehold)
		auth.POST("/leave", leaveHousehold)
		auth.POST("/invite-code", regenerateInviteCode)
		auth.POST("/lists/{id}/add", addToList)
		auth.POST("/pantry/flag", flagRanOut)
		auth.POST("/pantry/bought", markBought)
		auth.POST("/pantry/staple", addStaple)
		auth.POST("/scan", func(e *core.RequestEvent) error {
			scanner, _ := settings.scannerFor(e.App)
			return scanRecipe(e, scanner)
		})
		dsm.register(g, auth)
		registerGame(g, auth)
		registerPlan(auth)
		registerMemory(auth)
		registerShop(auth)
		registerMore(auth)
		registerNews(auth)
		registerCalendar(auth)
		registerHome(auth)
		registerFriends(auth)
		registerSpending(auth)
		inbox.register(auth)
		registerBackups(auth, backups)
		registerShoppingExtras(auth, func(app core.App) recognizer { s, _ := settings.scannerFor(app); return s })
		return se.Next()
	})
}

// joinTries keeps invite codes from being guessed: an account gets a few
// wrong codes an hour.
var joinTries = &tries{max: 10, window: time.Hour, failures: map[string][]time.Time{}}

// scanTries counts a household's recipe photos (each is paid for).
var scanTries = &tries{max: 30, window: time.Hour, failures: map[string][]time.Time{}}

type tries struct {
	mu       sync.Mutex
	max      int
	window   time.Duration
	failures map[string][]time.Time
}

func (t *tries) recent(who string, now time.Time) []time.Time {
	kept := t.failures[who][:0]
	for _, at := range t.failures[who] {
		if now.Sub(at) < t.window {
			kept = append(kept, at)
		}
	}
	if len(kept) == 0 {
		delete(t.failures, who)
		return nil
	}
	t.failures[who] = kept
	return kept
}

func (t *tries) allowed(who string) bool {
	t.mu.Lock()
	defer t.mu.Unlock()
	return len(t.recent(who, time.Now())) < t.max
}

func (t *tries) failed(who string) {
	t.mu.Lock()
	defer t.mu.Unlock()
	t.failures[who] = append(t.recent(who, time.Now()), time.Now())
}

const inviteAlphabet = "ABCDEFGHJKMNPQRSTUVWXYZ23456789" // no 0/O, 1/I/L

func newInviteCode() string {
	b := make([]byte, 6)
	for i := range b {
		n, _ := rand.Int(rand.Reader, big.NewInt(int64(len(inviteAlphabet))))
		b[i] = inviteAlphabet[n.Int64()]
	}
	return string(b)
}

func normalizeCode(code string) string {
	return strings.Map(func(r rune) rune {
		if (r >= 'A' && r <= 'Z') || (r >= '0' && r <= '9') {
			return r
		}
		return -1
	}, strings.ToUpper(code))
}

func householdOf(e *core.RequestEvent) (string, error) {
	hid := e.Auth.GetString("household")
	if hid == "" {
		return "", e.BadRequestError("You're not in a household yet.", nil)
	}
	return hid, nil
}

func createHousehold(e *core.RequestEvent) error {
	var body struct {
		Name string `json:"name"`
	}
	if err := e.BindBody(&body); err != nil || strings.TrimSpace(body.Name) == "" {
		return e.BadRequestError("Give the household a name.", nil)
	}
	if e.Auth.GetString("household") != "" {
		return e.BadRequestError("Leave your current household first.", nil)
	}
	var household *core.Record
	err := e.App.RunInTransaction(func(tx core.App) error {
		col, err := tx.FindCollectionByNameOrId("households")
		if err != nil {
			return err
		}
		household = core.NewRecord(col)
		household.Set("name", strings.TrimSpace(body.Name))
		household.Set("invite_code", newInviteCode())
		if err := tx.Save(household); err != nil {
			return err
		}
		user, err := tx.FindRecordById("users", e.Auth.Id)
		if err != nil {
			return err
		}
		user.Set("household", household.Id)
		return tx.Save(user)
	})
	if err != nil {
		return e.InternalServerError("Couldn't create the household.", err)
	}
	return e.JSON(http.StatusOK, household)
}

func joinHousehold(e *core.RequestEvent) error {
	var body struct {
		Code string `json:"code"`
	}
	_ = e.BindBody(&body)
	code := normalizeCode(body.Code)
	if code == "" {
		return e.BadRequestError("Enter an invite code.", nil)
	}
	if e.Auth.GetString("household") != "" {
		return e.BadRequestError("Leave your current household first.", nil)
	}
	if !joinTries.allowed(e.Auth.Id) {
		return e.TooManyRequestsError("Too many wrong codes. Try again in an hour, or ask for a new code.", nil)
	}
	household, err := e.App.FindFirstRecordByData("households", "invite_code", code)
	if err != nil {
		joinTries.failed(e.Auth.Id)
		return e.NotFoundError("No household uses the code "+code+".", nil)
	}
	user, err := e.App.FindRecordById("users", e.Auth.Id)
	if err != nil {
		return err
	}
	user.Set("household", household.Id)
	if err := e.App.Save(user); err != nil {
		return e.InternalServerError("Couldn't join the household.", err)
	}
	return e.JSON(http.StatusOK, household)
}

func leaveHousehold(e *core.RequestEvent) error {
	user, err := e.App.FindRecordById("users", e.Auth.Id)
	if err != nil {
		return err
	}
	user.Set("household", "")
	if err := e.App.Save(user); err != nil {
		return e.InternalServerError("Couldn't leave the household.", err)
	}
	return e.NoContent(http.StatusNoContent)
}

func regenerateInviteCode(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	household, err := e.App.FindRecordById("households", hid)
	if err != nil {
		return err
	}
	household.Set("invite_code", newInviteCode())
	if err := e.App.Save(household); err != nil {
		return e.InternalServerError("Couldn't make a new code.", err)
	}
	return e.JSON(http.StatusOK, household)
}

// addToList adds ingredients to a shopping list, merging with what's there.
func addToList(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	var body struct {
		Ingredients []Ingredient `json:"ingredients"`
		RecipeTitle string       `json:"recipeTitle"`
	}
	if err := e.BindBody(&body); err != nil {
		return e.BadRequestError("Invalid body.", err)
	}
	list, err := e.App.FindRecordById("lists", e.Request.PathValue("id"))
	if err != nil || list.GetString("household") != hid ||
		(!list.GetBool("shared") && list.GetString("owner") != e.Auth.Id) {
		return e.NotFoundError("List not found.", nil)
	}

	err = e.App.RunInTransaction(func(tx core.App) error {
		return mergeIntoList(tx, list, body.Ingredients, strings.TrimSpace(body.RecipeTitle), e.Auth.Id)
	})
	if err != nil {
		return e.InternalServerError("Couldn't add to the list.", err)
	}
	if n := len(body.Ingredients); n > 0 {
		label := body.Ingredients[0].Name
		if n > 1 {
			label = fmt.Sprintf("%d things", n)
		}
		if !list.GetBool("shared") {
			label = "something on a private list"
		}
		award(e.App, hid, e.Auth.Id, kindAdded, min(n, 5), label)
	}
	return e.NoContent(http.StatusNoContent)
}

func pantryItem(app core.App, hid, name string) (*core.Record, error) {
	r, err := app.FindFirstRecordByFilter("pantry", "household = {:h} && key = {:k}", dbx.Params{"h": hid, "k": Key(name)})
	if err == nil {
		return r, nil
	}
	col, cerr := app.FindCollectionByNameOrId("pantry")
	if cerr != nil {
		return nil, cerr
	}
	r = core.NewRecord(col)
	r.Set("household", hid)
	r.Set("name", strings.TrimSpace(name))
	r.Set("key", Key(name))
	return r, nil
}

func nameBody(e *core.RequestEvent) (string, error) {
	var body struct {
		Name string `json:"name"`
	}
	_ = e.BindBody(&body)
	if Key(body.Name) == "" {
		return "", e.BadRequestError("Say what ran out.", nil)
	}
	return strings.TrimSpace(body.Name), nil
}

// flagRanOut marks something as run out, creating the staple if it's new.
func flagRanOut(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	name, err := nameBody(e)
	if err != nil {
		return err
	}
	item, err := flagStaple(e.App, hid, e.Auth, name)
	if err != nil {
		return e.InternalServerError("Couldn't save that.", err)
	}
	return e.JSON(http.StatusOK, item)
}

// flagStaple marks a staple as run out (making it if it's new), tells the
// household's phones and awards the points, once.
func flagStaple(app core.App, hid string, user *core.Record, name string) (*core.Record, error) {
	item, err := pantryItem(app, hid, name)
	if err != nil {
		return nil, err
	}
	wasOut := !item.IsNew() && item.GetBool("out_of_stock")
	item.Set("out_of_stock", true)
	item.Set("flagged_by", user.Id)
	item.Set("flagged_at", types.NowDateTime())
	if err := app.Save(item); err != nil {
		return nil, err
	}
	if !wasOut {
		sendNews(app, hid, News{By: user.Id, Title: item.GetString("name") + " ran out", Body: nameOf(user) + " noticed. It's on the Ran out list.", Tags: "warning", Open: "pantry"})
		awardOnce(app, hid, user.Id, kindFlagged, pointsFor[kindFlagged], item.GetString("name"), "pantry:"+item.Id)
	}
	return item, nil
}

// markBought puts a staple back in stock when its name is ticked off a list.
// "stapleOnly": unknown names are not added to the pantry.
func markBought(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	name, err := nameBody(e)
	if err != nil {
		return err
	}
	item, err := pantryItem(e.App, hid, name)
	if err != nil {
		return err
	}
	if item.IsNew() || !item.GetBool("out_of_stock") {
		return e.NoContent(http.StatusNoContent)
	}
	item.Set("out_of_stock", false)
	item.Set("flagged_by", "")
	item.Set("flagged_at", "")
	if err := e.App.Save(item); err != nil {
		return e.InternalServerError("Couldn't save that.", err)
	}
	awardOnce(e.App, hid, e.Auth.Id, kindRestocked, pointsFor[kindRestocked], item.GetString("name"), "pantry:"+item.Id)
	return e.JSON(http.StatusOK, item)
}

// addStaple remembers something the household keeps at home, without
// flagging it. Adding one that already exists changes nothing.
func addStaple(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	name, err := nameBody(e)
	if err != nil {
		return err
	}
	item, err := pantryItem(e.App, hid, name)
	if err != nil {
		return err
	}
	if item.IsNew() {
		if err := e.App.Save(item); err != nil {
			return err
		}
	}
	return e.JSON(http.StatusOK, item)
}

// mergeIntoList adds ingredients to a list, merging them with what's on it
// already (see PlanMerge).
func mergeIntoList(tx core.App, list *core.Record, ings []Ingredient, recipeTitle, uid string) error {
	all := make([]recipeIngredient, len(ings))
	for i, ing := range ings {
		all[i] = recipeIngredient{ing, recipeTitle}
	}
	return mergeAllIntoList(tx, list, all, uid)
}

// mergeAllIntoList is mergeIntoList for the ingredients of several recipes.
func mergeAllIntoList(tx core.App, list *core.Record, ings []recipeIngredient, uid string) error {
	records, err := tx.FindAllRecords("items", dbx.HashExp{"list": list.Id})
	if err != nil {
		return err
	}
	byID := map[string]*core.Record{}
	existing := make([]ExistingItem, 0, len(records))
	for _, r := range records {
		byID[r.Id] = r
		existing = append(existing, ExistingItem{
			ID: r.Id, Name: r.GetString("name"), Quantity: r.GetString("quantity"),
			RecipeTitle: r.GetString("recipe_title"), Checked: r.GetBool("checked"),
		})
	}
	updates, inserts := planMergeAll(existing, ings)
	for _, u := range updates {
		r := byID[u.ID]
		r.Set("quantity", u.Quantity)
		r.Set("recipe_title", u.RecipeTitle)
		if err := tx.Save(r); err != nil {
			return err
		}
	}
	col, err := tx.FindCollectionByNameOrId("items")
	if err != nil {
		return err
	}
	for _, ins := range inserts {
		r := core.NewRecord(col)
		r.Set("list", list.Id)
		r.Set("name", ins.Name)
		r.Set("quantity", ins.Quantity)
		r.Set("recipe_title", ins.RecipeTitle)
		r.Set("added_by", uid)
		if err := tx.Save(r); err != nil {
			return err
		}
	}
	return tx.Save(list) // bumps "updated"
}
