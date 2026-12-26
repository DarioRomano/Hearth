package hearth

import (
	"errors"
	"io"
	"net/http"
	"sort"
	"strings"
	"time"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/migrations"
	"github.com/pocketbase/pocketbase/tools/filesystem"
	"github.com/pocketbase/pocketbase/tools/router"
	"github.com/pocketbase/pocketbase/tools/types"
)

// Swapping recipes with another household on the same server, without anyone
// joining it. One household makes a code, the other enters it, and from then
// on each can send the other recipes. Nothing else is shared: a recipe that's
// sent is a copy, which waits with the other household until someone there
// keeps it (it goes into their book) or turns it down.

const (
	// A code connects one household, once, within a week.
	friendCodeLasts = 7 * 24 * time.Hour
	// Recipes waiting to be looked at, from one household to another.
	maxWaiting = 50
)

// friendTries keeps connection codes from being guessed, like joinTries.
var friendTries = &tries{max: 10, window: time.Hour, failures: map[string][]time.Time{}}

func init() {
	migrations.Register(func(app core.App) error {
		households, err := app.FindCollectionByNameOrId("households")
		if err != nil {
			return err
		}
		// Hidden: clients can neither read nor set them.
		households.Fields.Add(
			&core.TextField{Name: "friend_code", Max: 12, Hidden: true},
			&core.DateField{Name: "friend_code_until", Hidden: true},
		)
		households.AddIndex("idx_households_friend_code", true, "friend_code", "friend_code != ''")
		if err := app.Save(households); err != nil {
			return err
		}
		// References to the other household are hidden: a client could otherwise
		// filter through them ("a.invite_code ~ ...") and read what isn't theirs.
		relation := func(name string, hidden bool) *core.RelationField {
			return &core.RelationField{Name: name, CollectionId: households.Id, MaxSelect: 1, Required: true, CascadeDelete: true, Hidden: hidden}
		}

		// Two connected households, one record for both ("a" has the smaller id).
		friendships := core.NewBaseCollection("friendships")
		friendships.Fields.Add(relation("a", true), relation("b", true), &core.AutodateField{Name: "created", OnCreate: true})
		friendships.AddIndex("idx_friendships_pair", true, "a, b", "")
		// Made and ended through /api/hearth/friends; readable for live updates.
		mine := `@request.auth.id != "" && @request.auth.household != "" && (a = @request.auth.household || b = @request.auth.household)`
		friendships.ListRule = types.Pointer(mine)
		friendships.ViewRule = types.Pointer(mine)
		if err := app.Save(friendships); err != nil {
			return err
		}

		// A recipe on its way: a copy, waiting with the household it was sent to.
		sent := core.NewBaseCollection("sent_recipes")
		sent.Fields.Add(
			relation("household", false), // who it's for
			relation("from_household", true),
			&core.TextField{Name: "from_name", Max: 200},           // the household's name then
			&core.TextField{Name: "sender", Max: 200},              // who sent it
			&core.TextField{Name: "recipe", Hidden: true, Max: 50}, // the original's id, so sending it again replaces the copy
			&core.TextField{Name: "title", Required: true, Max: 300},
			&core.TextField{Name: "description", Max: 5000},
			&core.TextField{Name: "servings", Max: 100},
			&core.JSONField{Name: "ingredients", MaxSize: 200000},
			&core.JSONField{Name: "steps", MaxSize: 200000},
			&core.JSONField{Name: "tags", MaxSize: 20000},
			&core.TextField{Name: "source", Max: 50},
			&core.FileField{
				Name: "photo", MaxSelect: 1, MaxSize: 20 << 20,
				MimeTypes: []string{"image/jpeg", "image/png", "image/webp", "image/heic"},
				Thumbs:    []string{"600x0"},
			},
			&core.AutodateField{Name: "created", OnCreate: true},
			&core.AutodateField{Name: "updated", OnCreate: true, OnUpdate: true},
		)
		sent.AddIndex("idx_sent_recipes_once", true, "household, from_household, recipe", "")
		// Only the household it was sent to sees it; turning it down deletes it.
		sent.ListRule = types.Pointer(ruleMember)
		sent.ViewRule = types.Pointer(ruleMember)
		sent.DeleteRule = types.Pointer(ruleMember)
		return app.Save(sent)
	}, func(app core.App) error {
		for _, name := range []string{"sent_recipes", "friendships"} {
			if c, err := app.FindCollectionByNameOrId(name); err == nil {
				if err := app.Delete(c); err != nil {
					return err
				}
			}
		}
		households, err := app.FindCollectionByNameOrId("households")
		if err != nil {
			return nil
		}
		households.RemoveIndex("idx_households_friend_code")
		households.Fields.RemoveByName("friend_code")
		households.Fields.RemoveByName("friend_code_until")
		return app.Save(households)
	}, "1766908800_hearth_friends.go")
}

func registerFriends(auth *router.RouterGroup[*core.RequestEvent]) {
	auth.GET("/friends", listFriends)
	auth.POST("/friends/code", makeFriendCode)
	auth.POST("/friends/connect", connectFriend)
	auth.POST("/friends/{id}/disconnect", disconnectFriend)
	auth.POST("/recipes/{id}/send", sendRecipe)
	auth.POST("/sent/{id}/keep", keepRecipe)
}

// Friend is a connected household, as the other one sees it.
type Friend struct {
	ID     string   `json:"id"`
	Name   string   `json:"name"`
	People []string `json:"people"`
}

func friendOf(app core.App, household *core.Record) Friend {
	f := Friend{ID: household.Id, Name: household.GetString("name"), People: []string{}}
	users, _ := app.FindAllRecords("users", dbx.HashExp{"household": household.Id})
	for _, u := range users {
		// Never any part of an email address: that's for their own household only.
		if n := strings.TrimSpace(u.GetString("name")); n != "" {
			f.People = append(f.People, n)
		}
	}
	sort.Strings(f.People)
	return f
}

// friendship is the record connecting two households, or nil.
func friendship(app core.App, one, other string) *core.Record {
	if one > other {
		one, other = other, one
	}
	r, err := app.FindFirstRecordByFilter("friendships", "a = {:a} && b = {:b}", dbx.Params{"a": one, "b": other})
	if err != nil {
		return nil
	}
	return r
}

func listFriends(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	records, err := e.App.FindAllRecords("friendships", dbx.Or(dbx.HashExp{"a": hid}, dbx.HashExp{"b": hid}))
	if err != nil {
		return e.InternalServerError("Couldn't read who you swap recipes with.", err)
	}
	out := []Friend{}
	for _, r := range records {
		other := r.GetString("a")
		if other == hid {
			other = r.GetString("b")
		}
		if h, err := e.App.FindRecordById("households", other); err == nil {
			out = append(out, friendOf(e.App, h))
		}
	}
	sort.Slice(out, func(i, j int) bool { return strings.ToLower(out[i].Name) < strings.ToLower(out[j].Name) })
	return e.JSON(http.StatusOK, out)
}

// makeFriendCode makes a code for another household to connect with; an older one stops working.
func makeFriendCode(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	household, err := e.App.FindRecordById("households", hid)
	if err != nil {
		return err
	}
	code, until := newInviteCode()+newInviteCode()[:2], time.Now().Add(friendCodeLasts)
	household.Set("friend_code", code)
	household.Set("friend_code_until", until)
	if err := e.App.Save(household); err != nil {
		return e.InternalServerError("Couldn't make a code.", err)
	}
	return e.JSON(http.StatusOK, map[string]any{"code": code[:4] + "-" + code[4:], "until": until.UTC().Format(time.RFC3339)})
}

// connectFriend connects the household to the one whose code this is.
func connectFriend(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	var body struct {
		Code string `json:"code"`
	}
	_ = e.BindBody(&body)
	code := normalizeCode(body.Code)
	if code == "" {
		return e.BadRequestError("Enter the other household's code.", nil)
	}
	if !friendTries.allowed(e.Auth.Id) {
		return e.TooManyRequestsError("Too many wrong codes. Try again in an hour.", nil)
	}
	var other *core.Record
	var refusal error
	err = e.App.RunInTransaction(func(tx core.App) error {
		found, err := tx.FindFirstRecordByData("households", "friend_code", code)
		if err != nil || found.GetDateTime("friend_code_until").Time().Before(time.Now()) {
			friendTries.failed(e.Auth.Id)
			refusal = e.NotFoundError("That code doesn't work. It may have been used or run out: ask for a new one.", nil)
			return refusal
		}
		if found.Id == hid {
			refusal = e.BadRequestError("That's your own household's code. The other household enters it.", nil)
			return refusal
		}
		other = found
		if friendship(tx, hid, other.Id) == nil {
			col, err := tx.FindCollectionByNameOrId("friendships")
			if err != nil {
				return err
			}
			r := core.NewRecord(col)
			r.Set("a", min(hid, other.Id))
			r.Set("b", max(hid, other.Id))
			if err := tx.Save(r); err != nil {
				return err
			}
		}
		// Used up.
		other.Set("friend_code", "")
		other.Set("friend_code_until", "")
		return tx.Save(other)
	})
	if refusal != nil {
		return refusal
	}
	if err != nil {
		return e.InternalServerError("Couldn't connect the households.", err)
	}
	return e.JSON(http.StatusOK, friendOf(e.App, other))
}

// disconnectFriend ends it for both, and takes back what's still waiting.
// Recipes already kept stay in the books.
func disconnectFriend(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	other := e.Request.PathValue("id")
	link := friendship(e.App, hid, other)
	if link == nil {
		return e.NotFoundError("You don't swap recipes with that household.", nil)
	}
	err = e.App.RunInTransaction(func(tx core.App) error {
		waiting, err := tx.FindAllRecords("sent_recipes", dbx.Or(
			dbx.HashExp{"household": hid, "from_household": other}, dbx.HashExp{"household": other, "from_household": hid}))
		if err != nil {
			return err
		}
		for _, r := range waiting {
			if err := tx.Delete(r); err != nil {
				return err
			}
		}
		return tx.Delete(link)
	})
	if err != nil {
		return e.InternalServerError("Couldn't disconnect.", err)
	}
	return e.NoContent(http.StatusNoContent)
}

// recipeFields are what a copy of a recipe takes along. The health rating
// isn't one: that's each household's own opinion.
var recipeFields = []string{"title", "description", "servings", "ingredients", "steps", "tags", "source"}

// copyRecipe fills to from another household's recipe, photo and all.
func copyRecipe(app core.App, from, to *core.Record) error {
	for _, f := range recipeFields {
		to.Set(f, from.Get(f))
	}
	name := from.GetString("photo")
	if name == "" {
		to.Set("photo", "")
		return nil
	}
	fsys, err := app.NewFilesystem()
	if err != nil {
		return err
	}
	defer fsys.Close()
	r, err := fsys.GetReader(from.BaseFilesPath() + "/" + name)
	if err != nil {
		return err
	}
	defer r.Close()
	raw, err := io.ReadAll(r)
	if err != nil {
		return err
	}
	photo, err := filesystem.NewFileFromBytes(raw, name)
	if err != nil {
		return err
	}
	to.Set("photo", photo)
	return nil
}

// sendRecipe sends a copy to a connected household ({"to": id}).
func sendRecipe(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	var body struct {
		To string `json:"to"`
	}
	_ = e.BindBody(&body)
	recipe, err := e.App.FindRecordById("recipes", e.Request.PathValue("id"))
	if err != nil || recipe.GetString("household") != hid {
		return e.NotFoundError("Recipe not found.", nil)
	}
	if friendship(e.App, hid, body.To) == nil {
		return e.NotFoundError("You don't swap recipes with that household.", nil)
	}
	mine, err := e.App.FindRecordById("households", hid)
	if err != nil {
		return err
	}
	copied, err := e.App.FindFirstRecordByFilter("sent_recipes", "household = {:to} && from_household = {:h} && recipe = {:r}",
		dbx.Params{"to": body.To, "h": hid, "r": recipe.Id})
	again := err == nil
	if !again {
		n, err := e.App.CountRecords("sent_recipes", dbx.HashExp{"household": body.To, "from_household": hid})
		if err != nil {
			return e.InternalServerError("Couldn't send the recipe.", err)
		}
		if n >= maxWaiting {
			return e.BadRequestError("They still have a big pile of recipes from you to look at. Let them catch up first.", nil)
		}
		col, err := e.App.FindCollectionByNameOrId("sent_recipes")
		if err != nil {
			return err
		}
		copied = core.NewRecord(col)
		copied.Set("household", body.To)
		copied.Set("from_household", hid)
		copied.Set("recipe", recipe.Id)
	}
	copied.Set("from_name", mine.GetString("name"))
	copied.Set("sender", strings.TrimSpace(e.Auth.GetString("name")))
	if err := copyRecipe(e.App, recipe, copied); err != nil {
		return e.InternalServerError("Couldn't copy the recipe.", err)
	}
	if err := e.App.Save(copied); err != nil {
		return e.InternalServerError("Couldn't send the recipe.", err)
	}
	if !again {
		who := copied.GetString("sender")
		if who == "" {
			who = copied.GetString("from_name")
		}
		sendNews(e.App, body.To, News{Title: who + " sent you a recipe", Body: recipe.GetString("title") + ". It's waiting under Recipes in Hearth.", Tags: "book", Open: "recipes"})
	}
	return e.NoContent(http.StatusNoContent)
}

var errGone = errors.New("not waiting any more")

// keepRecipe puts a recipe that was sent into the household's own book. It
// earns no points: two households could pass one back and forth all day.
func keepRecipe(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	var kept *core.Record
	err = e.App.RunInTransaction(func(tx core.App) error {
		// Read inside the transaction, so two people keeping it at once make one recipe.
		sent, err := tx.FindRecordById("sent_recipes", e.Request.PathValue("id"))
		if err != nil || sent.GetString("household") != hid {
			return errGone
		}
		col, err := tx.FindCollectionByNameOrId("recipes")
		if err != nil {
			return err
		}
		kept = core.NewRecord(col)
		kept.Set("household", hid)
		kept.Set("created_by", e.Auth.Id)
		if err := copyRecipe(tx, sent, kept); err != nil {
			return err
		}
		if kept.GetString("source") == "" {
			from := sent.GetString("sender")
			if from == "" {
				from = sent.GetString("from_name")
			}
			if r := []rune(from); len(r) > 50 {
				from = string(r[:50])
			}
			kept.Set("source", from)
		}
		if err := tx.Save(kept); err != nil {
			return err
		}
		return tx.Delete(sent)
	})
	if errors.Is(err, errGone) {
		return e.NotFoundError("That recipe isn't waiting any more. Someone may have kept it already.", nil)
	}
	if err != nil {
		return e.InternalServerError("Couldn't keep the recipe.", err)
	}
	return e.JSON(http.StatusOK, kept)
}
