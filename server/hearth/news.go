package hearth

import (
	"encoding/json"
	"errors"
	"net/http"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/migrations"
	"github.com/pocketbase/pocketbase/tools/router"
	"github.com/pocketbase/pocketbase/tools/types"
)

// News for phones: someone is at the shop, something ran out, tonight's
// dinner, tomorrow's reminders. It's kept here for a while, and the Android
// app fetches it straight from this server: every now and then, or by leaving
// a request open that is answered the moment there is something. Nothing goes
// through anyone else, and a phone only ever gets its own household's news.
// ntfy (more.go) can carry it too, for phones without the app.

const (
	// newsWait is the longest a phone's request stays open; the server's own
	// write timeout is five minutes.
	newsWait = 4 * time.Minute
	// phoneGone: a phone that hasn't asked for news this long no longer counts
	// as one that gets it.
	phoneGone = 3 * 24 * time.Hour
)

// newsBeat keeps an open request from being dropped as idle on the way (DSM's
// web server and QuickConnect's relay give up after a minute). Tests shorten it.
var newsBeat = 45 * time.Second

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
		// Neither has API rules: phones read news through /api/hearth/news.
		news := core.NewBaseCollection("news")
		news.Fields.Add(
			&core.RelationField{Name: "household", CollectionId: households.Id, MaxSelect: 1, Required: true, CascadeDelete: true},
			// Who caused it: they know already, so their phone isn't told.
			&core.RelationField{Name: "by", CollectionId: users.Id, MaxSelect: 1},
			&core.TextField{Name: "kind", Max: 40},
			&core.TextField{Name: "title", Required: true, Max: 1000},
			&core.TextField{Name: "body", Max: 5000},
			// The screen a tap opens in the app: "list/<id>", "pantry", "plan", "calendar", "recipes".
			&core.TextField{Name: "open", Max: 100},
			// Always growing, so a phone can ask for what came after the last it saw.
			&core.NumberField{Name: "seq", OnlyInt: true, Required: true},
			// Old news isn't worth a buzz: "at the shop" is over in a few hours.
			&core.DateField{Name: "expires", Required: true},
			&core.AutodateField{Name: "created", OnCreate: true},
		)
		news.AddIndex("idx_news_seq", true, "household, seq", "")
		if err := app.Save(news); err != nil {
			return err
		}
		phones := core.NewBaseCollection("news_phones")
		phones.Fields.Add(
			&core.RelationField{Name: "user", CollectionId: users.Id, MaxSelect: 1, Required: true, CascadeDelete: true},
			&core.DateField{Name: "seen"},
		)
		phones.AddIndex("idx_news_phones_user", true, "user", "")
		return app.Save(phones)
	}, func(app core.App) error {
		for _, name := range []string{"news", "news_phones"} {
			if c, err := app.FindCollectionByNameOrId(name); err == nil {
				if err := app.Delete(c); err != nil {
					return err
				}
			}
		}
		return nil
	}, "1767081600_hearth_news.go")
}

// News is one message for a household's phones.
type News struct {
	By    string // the user who caused it, or ""
	Title string
	Body  string
	Tags  string // ntfy's name for the emoji; says what kind of news it is
	Open  string // the screen a tap opens
	Keep  time.Duration
}

// newsKinds: what people can mute separately in Android's settings.
var newsKinds = map[string]string{
	"shopping_cart":  "shop",
	"warning":        "ranout",
	"fork_and_knife": "dinner",
	"calendar":       "reminder",
}

// notify sends news to a household's phones; see sendNews.
func notify(app core.App, hid, title, message, tags string) bool {
	return sendNews(app, hid, News{Title: title, Body: message, Tags: tags})
}

// sendNews hands news to the household's phones, and to ntfy if that's set
// up. False when nobody will get it.
func sendNews(app core.App, hid string, n News) bool {
	if n.Keep == 0 {
		n.Keep = 24 * time.Hour
	}
	kept := true
	if err := saveNews(app, hid, n); err != nil {
		app.Logger().Warn("news: not saved", "error", err)
		kept = false
	}
	viaNtfy := sendNtfy(app, hid, n)
	return viaNtfy || (kept && phonesListening(app, hid, n.By))
}

// newsMu: two pieces of news at once must not get the same number.
var newsMu sync.Mutex

func saveNews(app core.App, hid string, n News) error {
	col, err := app.FindCachedCollectionByNameOrId("news")
	if err != nil {
		return err
	}
	newsMu.Lock()
	defer newsMu.Unlock()
	last, err := lastNews(app, hid)
	if err != nil {
		return err
	}
	now := time.Now()
	r := core.NewRecord(col)
	r.Set("household", hid)
	r.Set("by", n.By)
	r.Set("kind", newsKinds[n.Tags])
	r.Set("title", n.Title)
	r.Set("body", n.Body)
	r.Set("open", n.Open)
	// The time, so numbers keep growing after old news is cleared away; one
	// more than the last if the clock was set back.
	r.Set("seq", max(last+1, now.UnixMilli()))
	r.Set("expires", now.Add(n.Keep))
	return app.Save(r)
}

// lastNews is the number of the household's newest news, 0 if there is none.
func lastNews(app core.App, hid string) (int64, error) {
	var seq int64
	err := app.DB().Select("COALESCE(MAX(seq), 0)").From("news").Where(dbx.HashExp{"household": hid}).Row(&seq)
	return seq, err
}

// newsBell wakes the open requests when there's news.
var newsBell = &bell{ch: make(chan struct{})}

type bell struct {
	mu sync.Mutex
	ch chan struct{}
}

func (b *bell) rung() <-chan struct{} {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.ch
}

func (b *bell) ring() {
	b.mu.Lock()
	defer b.mu.Unlock()
	close(b.ch)
	b.ch = make(chan struct{})
}

func registerNewsHooks(app core.App) {
	// After the save is committed, so whoever wakes up finds it.
	app.OnRecordAfterCreateSuccess("news").BindFunc(func(e *core.RecordEvent) error {
		newsBell.ring()
		return e.Next()
	})
	app.Cron().MustAdd("hearthOldNews", "17 * * * *", func() { clearOldNews(app, time.Now()) })
}

func clearOldNews(app core.App, now time.Time) {
	at, err := types.ParseDateTime(now)
	if err != nil {
		return
	}
	if _, err := app.DB().Delete("news", dbx.NewExp("expires < {:now}", dbx.Params{"now": at.String()})).Execute(); err != nil {
		app.Logger().Warn("news: old ones not cleared", "error", err)
	}
}

func registerNews(auth *router.RouterGroup[*core.RequestEvent]) {
	auth.GET("/news", getNews)
	auth.POST("/news/off", newsOff)
}

// NewsItem is news as a phone gets it.
type NewsItem struct {
	ID    string `json:"id"`
	Kind  string `json:"kind"`
	Title string `json:"title"`
	Body  string `json:"body"`
	Open  string `json:"open"`
	At    int64  `json:"at"` // milliseconds
}

// getNews answers with the household's news after ?after= (the cursor of the
// last answer). Without one, or with another household's, it only says where
// "now" is: a phone that just joined isn't told what happened before. With
// ?wait=<seconds> the request stays open until there's news or time is up.
func getNews(e *core.RequestEvent) error {
	if _, err := householdOf(e); err != nil {
		return err
	}
	seen(e.App, e.Auth.Id)
	q := e.Request.URL.Query()
	cursor := q.Get("after")
	secs, _ := strconv.Atoi(q.Get("wait"))
	wait := min(time.Duration(max(secs, 0))*time.Second, newsWait)

	bell := newsBell.rung() // before looking, so nothing slips in between
	news, next, err := newsAfter(e.App, e.Auth.Id, cursor)
	if err != nil {
		return e.InternalServerError("Couldn't read the news.", err)
	}
	if len(news) > 0 || wait == 0 || cursor == "" {
		return e.JSON(http.StatusOK, newsAnswer(news, next))
	}

	// The answer starts now, with spaces (which JSON allows in front) to keep
	// the connection alive, so from here on nothing can fail with a status.
	h := e.Response.Header()
	h.Set("Content-Type", "application/json")
	h.Set("Cache-Control", "no-store")
	h.Set("X-Accel-Buffering", "no") // DSM's nginx would hold the spaces back
	e.Response.WriteHeader(http.StatusOK)
	beat := func() error {
		if _, err := e.Response.Write([]byte(" ")); err != nil {
			return err
		}
		if err := e.Flush(); err != nil && !errors.Is(err, http.ErrNotSupported) {
			return err
		}
		return nil
	}
	if beat() != nil {
		return nil
	}
	end := time.NewTimer(wait)
	defer end.Stop()
	ticks := time.NewTicker(newsBeat)
	defer ticks.Stop()
	for waiting := true; waiting && len(news) == 0; {
		select {
		case <-e.Request.Context().Done():
			return nil
		case <-ticks.C:
			if beat() != nil {
				return nil
			}
			continue
		case <-end.C:
			waiting = false
		case <-bell:
			bell = newsBell.rung()
		}
		// Reads the person's household again: they may have left it meanwhile.
		if n, c, err := newsAfter(e.App, e.Auth.Id, next); err == nil {
			news, next = n, c
		}
	}
	return json.NewEncoder(e.Response).Encode(newsAnswer(news, next))
}

func newsAnswer(news []NewsItem, cursor string) map[string]any {
	return map[string]any{"news": news, "cursor": cursor}
}

// newsAfter is what the person's household has for them after a cursor, and
// the cursor to ask with next. A cursor names the household it's for, so
// after moving to another one a phone starts afresh there.
func newsAfter(app core.App, uid, cursor string) ([]NewsItem, string, error) {
	out := []NewsItem{}
	user, err := app.FindRecordById("users", uid)
	if err != nil {
		return out, "", err
	}
	hid := user.GetString("household")
	if hid == "" {
		return out, "", nil
	}
	of, at, _ := strings.Cut(cursor, ":")
	after, err := strconv.ParseInt(at, 10, 64)
	if of != hid || err != nil {
		last, err := lastNews(app, hid)
		return out, newsCursor(hid, last), err
	}
	records, err := app.FindRecordsByFilter("news", "household = {:h} && seq > {:after}", "seq", 100, 0,
		dbx.Params{"h": hid, "after": after})
	if err != nil {
		return out, cursor, err
	}
	now := time.Now()
	for _, r := range records {
		after = int64(r.GetFloat("seq"))
		if r.GetString("by") == uid || r.GetDateTime("expires").Time().Before(now) {
			continue
		}
		out = append(out, NewsItem{
			ID: r.Id, Kind: r.GetString("kind"), Title: r.GetString("title"), Body: r.GetString("body"),
			Open: r.GetString("open"), At: r.GetDateTime("created").Time().UnixMilli(),
		})
	}
	return out, newsCursor(hid, after), nil
}

func newsCursor(hid string, seq int64) string { return hid + ":" + strconv.FormatInt(seq, 10) }

// seen notes that this person's phone gets news, so "at the shop" can say
// honestly whether anyone will hear it. Written once an hour at most.
func seen(app core.App, uid string) {
	r, err := app.FindFirstRecordByData("news_phones", "user", uid)
	if err != nil {
		col, cerr := app.FindCachedCollectionByNameOrId("news_phones")
		if cerr != nil {
			return
		}
		r = core.NewRecord(col)
		r.Set("user", uid)
	} else if time.Since(r.GetDateTime("seen").Time()) < time.Hour {
		return
	}
	r.Set("seen", types.NowDateTime())
	if err := app.Save(r); err != nil {
		app.Logger().Debug("news: phone not noted", "error", err) // e.g. two requests at once
	}
}

// newsOff: this person turned notifications off on their phone.
func newsOff(e *core.RequestEvent) error {
	if r, err := e.App.FindFirstRecordByData("news_phones", "user", e.Auth.Id); err == nil {
		if err := e.App.Delete(r); err != nil {
			return e.InternalServerError("Couldn't save that.", err)
		}
	}
	return e.NoContent(http.StatusNoContent)
}

// phonesListening: whether anyone in the household other than this person
// gets news on their phone.
func phonesListening(app core.App, hid, except string) bool {
	since, err := types.ParseDateTime(time.Now().Add(-phoneGone))
	if err != nil {
		return false
	}
	r, err := app.FindRecordsByFilter("news_phones", "user.household = {:h} && user != {:u} && seen > {:since}", "", 1, 0,
		dbx.Params{"h": hid, "u": except, "since": since.String()})
	return err == nil && len(r) > 0
}
