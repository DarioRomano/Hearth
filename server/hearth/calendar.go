package hearth

import (
	"net/http"
	"sort"
	"strconv"
	"strings"
	"time"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/migrations"
	"github.com/pocketbase/pocketbase/tools/router"
)

// The household's calendar: birthdays, bin days, who's away, appointments.
// Events can repeat; the calendar shows the dinners picked on the meal plan
// alongside, reminds the household the evening before (news.go), and
// the TV shows what's coming up.

const (
	repeatWeekly      = "weekly"
	repeatFortnightly = "fortnightly"
	repeatMonthly     = "monthly"
	repeatYearly      = "yearly"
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
		events := core.NewBaseCollection("events")
		events.Fields.Add(
			&core.RelationField{Name: "household", CollectionId: households.Id, MaxSelect: 1, Required: true, CascadeDelete: true},
			&core.TextField{Name: "title", Required: true, Max: 200},
			&core.TextField{Name: "icon", Max: 16},
			// All-day events are kept as the day at 00:00 UTC; timed ones as the moment.
			&core.DateField{Name: "start", Required: true},
			&core.DateField{Name: "end"},
			&core.BoolField{Name: "all_day"},
			&core.SelectField{Name: "repeat", MaxSelect: 1, Values: []string{repeatWeekly, repeatFortnightly, repeatMonthly, repeatYearly}},
			&core.DateField{Name: "until"},
			&core.RelationField{Name: "who", CollectionId: users.Id, MaxSelect: 20},
			// "who" is away (on holiday, a work trip): shown on the plan and the TV.
			&core.BoolField{Name: "away"},
			&core.BoolField{Name: "remind"},
			&core.TextField{Name: "note", Max: 2000},
			&core.RelationField{Name: "created_by", CollectionId: users.Id, MaxSelect: 1},
			&core.AutodateField{Name: "created", OnCreate: true},
			&core.AutodateField{Name: "updated", OnCreate: true, OnUpdate: true},
		)
		events.AddIndex("idx_events_household", false, "household, start", "")
		setRules(events, ruleMember, ruleMember+` && created_by = @request.auth.id`, ruleMember+` && `+ruleKeepHousehold, ruleMember)
		return app.Save(events)
	}, func(app core.App) error {
		if c, err := app.FindCollectionByNameOrId("events"); err == nil {
			return app.Delete(c)
		}
		return nil
	}, "1766563200_hearth_calendar.go")
}

func registerCalendarHooks(app core.App) {
	// An emoji from the title, unless one was chosen (also when the title changes and the emoji is cleared).
	pickIcon := func(e *core.RecordEvent) error {
		if strings.TrimSpace(e.Record.GetString("icon")) == "" {
			e.Record.Set("icon", EventEmoji(e.Record.GetString("title")))
		}
		return e.Next()
	}
	app.OnRecordCreate("events").BindFunc(pickIcon)
	app.OnRecordUpdate("events").BindFunc(pickIcon)
	// Reminders, the evening before: one message per household.
	// PocketBase's schedule runs in UTC; reminders go out at 18:00 where the server is.
	app.Cron().MustAdd("hearthReminders", "*/15 * * * *", func() {
		if now := time.Now(); reminderTime(now) {
			sendReminders(app, now)
		}
	})
}

func registerCalendar(auth *router.RouterGroup[*core.RequestEvent]) {
	auth.GET("/calendar", func(e *core.RequestEvent) error {
		hid, err := householdOf(e)
		if err != nil {
			return err
		}
		q := e.Request.URL.Query()
		from, err1 := time.ParseInLocation(dayFormat, q.Get("from"), time.Local)
		to, err2 := time.ParseInLocation(dayFormat, q.Get("to"), time.Local)
		if err1 != nil || err2 != nil || !to.After(from) || to.Sub(from) > 400*24*time.Hour {
			return e.BadRequestError("Ask for days like ?from=2026-12-01&to=2027-01-01 (at most a year).", nil)
		}
		days, err := calendarDays(e.App, hid, from, to, true)
		if err != nil {
			return e.InternalServerError("Couldn't read the calendar.", err)
		}
		return e.JSON(http.StatusOK, days)
	})
}

// Occurrence is one event on one day (a repeating event has many).
type Occurrence struct {
	Event  string   `json:"event"` // the event's id; "" for a dinner
	Kind   string   `json:"kind"`  // "event" or "dinner"
	Date   string   `json:"date"`  // the day it starts, 2026-12-24
	Until  string   `json:"until,omitempty"`
	Start  string   `json:"start,omitempty"` // a timed event's start and end, RFC 3339
	End    string   `json:"end,omitempty"`
	AllDay bool     `json:"allDay"`
	Title  string   `json:"title"`
	Icon   string   `json:"icon"`
	Who    []string `json:"who"` // names
	Away   bool     `json:"away"`
	Remind bool     `json:"remind"`
	Note   string   `json:"note,omitempty"`
	Repeat string   `json:"repeat,omitempty"`
}

// calendarDays lists everything between from and to (days, local time),
// in order; with dinners, the dinners picked on the meal plan too.
func calendarDays(app core.App, hid string, from, to time.Time, dinners bool) ([]Occurrence, error) {
	names := map[string]string{}
	if users, err := app.FindAllRecords("users", dbx.HashExp{"household": hid}); err == nil {
		for _, u := range users {
			names[u.Id] = nameOf(u)
		}
	}
	events, err := app.FindAllRecords("events", dbx.HashExp{"household": hid})
	if err != nil {
		return nil, err
	}
	out := []Occurrence{}
	for _, ev := range events {
		out = append(out, occurrences(ev, names, from, to)...)
	}
	if dinners {
		meals, _ := app.FindAllRecords("meals", dbx.NewExp("household = {:h} AND picked = true AND day >= {:from} AND day < {:to}",
			dbx.Params{"h": hid, "from": from.Format(dayFormat), "to": to.Format(dayFormat)}))
		for _, m := range meals {
			out = append(out, Occurrence{Kind: "dinner", Date: m.GetString("day"), AllDay: true, Title: m.GetString("title"), Icon: "🍽️", Who: []string{}})
		}
	}
	sort.SliceStable(out, func(i, j int) bool {
		a, b := out[i], out[j]
		if a.Date != b.Date {
			return a.Date < b.Date
		}
		// All-day first, then by time; dinners last.
		if (a.Kind == "dinner") != (b.Kind == "dinner") {
			return b.Kind == "dinner"
		}
		if a.AllDay != b.AllDay {
			return a.AllDay
		}
		return a.Start < b.Start
	})
	return out, nil
}

// occurrences expands one event into the times it happens between from and to.
func occurrences(ev *core.Record, names map[string]string, from, to time.Time) []Occurrence {
	allDay := ev.GetBool("all_day")
	start := ev.GetDateTime("start").Time()
	end := ev.GetDateTime("end").Time()
	if allDay {
		// The day as written, whatever the time zone.
		start = time.Date(start.Year(), start.Month(), start.Day(), 0, 0, 0, 0, time.Local)
		if !end.IsZero() {
			end = time.Date(end.Year(), end.Month(), end.Day(), 0, 0, 0, 0, time.Local)
		}
	} else {
		start = start.In(time.Local)
		if !end.IsZero() {
			end = end.In(time.Local)
		}
	}
	length := time.Duration(0)
	if !end.IsZero() && end.After(start) {
		length = end.Sub(start)
	}
	// The days an all-day event lasts are counted as days: one with a clock change isn't 24 hours.
	extraDays := int((length + 12*time.Hour).Hours() / 24)
	// The last day it repeats on, as written.
	lastDay := ""
	if until := ev.GetDateTime("until").Time(); !until.IsZero() {
		lastDay = until.Format(dayFormat)
	}
	repeat := ev.GetString("repeat")
	var who []string
	for _, id := range ev.GetStringSlice("who") {
		if n := names[id]; n != "" {
			who = append(who, n)
		}
	}
	if who == nil {
		who = []string{}
	}
	var out []Occurrence
	// Start near from: a weekly bin day set years ago needn't be walked through.
	first := 0
	if repeat != "" && start.Before(from) {
		switch repeat {
		case repeatWeekly:
			first = int(from.Sub(start).Hours()/24/7) - 1
		case repeatFortnightly:
			first = int(from.Sub(start).Hours()/24/14) - 1
		case repeatMonthly:
			first = (from.Year()-start.Year())*12 + int(from.Month()-start.Month()) - 1
		case repeatYearly:
			first = from.Year() - start.Year() - 1
		}
		first = max(first, 0)
	}
	for n := first; n < first+1000; n++ {
		at := nth(start, repeat, n)
		if at.IsZero() || !at.Before(to) || (repeat != "" && lastDay != "" && at.Format(dayFormat) > lastDay) {
			break
		}
		finish := at.Add(length)
		if allDay {
			finish = at.AddDate(0, 0, extraDays)
		}
		if finish.Before(from) || (length == 0 && at.Before(from)) {
			if repeat == "" {
				break
			}
			continue
		}
		o := Occurrence{
			Event: ev.Id, Kind: "event", Date: at.Format(dayFormat), AllDay: allDay, Title: ev.GetString("title"), Icon: ev.GetString("icon"),
			Who: who, Away: ev.GetBool("away"), Remind: ev.GetBool("remind"), Note: ev.GetString("note"), Repeat: repeat,
		}
		if allDay {
			if length > 0 {
				o.Until = finish.Format(dayFormat)
			}
		} else {
			o.Start = at.Format(time.RFC3339)
			if length > 0 {
				o.End = finish.Format(time.RFC3339)
			}
		}
		out = append(out, o)
		if repeat == "" {
			break
		}
	}
	return out
}

// nth is the nth time an event repeats; a monthly event on the 31st falls
// on the last day of shorter months, a yearly one on 29 February on the 28th.
func nth(start time.Time, repeat string, n int) time.Time {
	switch repeat {
	case "":
		if n > 0 {
			return time.Time{}
		}
		return start
	case repeatWeekly:
		return start.AddDate(0, 0, 7*n)
	case repeatFortnightly:
		return start.AddDate(0, 0, 14*n)
	case repeatMonthly, repeatYearly:
		months := n
		if repeat == repeatYearly {
			months = 12 * n
		}
		first := time.Date(start.Year(), start.Month()+time.Month(months), 1, start.Hour(), start.Minute(), 0, 0, start.Location())
		last := first.AddDate(0, 1, -1).Day()
		return time.Date(first.Year(), first.Month(), min(start.Day(), last), start.Hour(), start.Minute(), 0, 0, start.Location())
	}
	return time.Time{}
}

// AwayOn is who is away on each day between from and to: day → names.
func AwayOn(days []Occurrence) map[string][]string {
	out := map[string][]string{}
	for _, o := range days {
		if !o.Away || o.Kind != "event" {
			continue
		}
		d, _ := time.ParseInLocation(dayFormat, o.Date, time.Local)
		last := d
		if o.Until != "" {
			last, _ = time.ParseInLocation(dayFormat, o.Until, time.Local)
		}
		for ; !d.After(last); d = d.AddDate(0, 0, 1) {
			who := o.Who
			if len(who) == 0 {
				who = []string{"Everyone"} // nobody named: the whole household
			}
			out[d.Format(dayFormat)] = append(out[d.Format(dayFormat)], who...)
		}
	}
	return out
}

// reminderTime is the quarter of an hour from 18:00, local time.
func reminderTime(now time.Time) bool {
	now = now.In(time.Local)
	return now.Hour() == 18 && now.Minute() < 15
}

// sendReminders tells each household about tomorrow's events that ask for a reminder.
func sendReminders(app core.App, now time.Time) {
	tomorrow := time.Date(now.Year(), now.Month(), now.Day()+1, 0, 0, 0, 0, time.Local)
	households, err := app.FindAllRecords("households")
	if err != nil {
		return
	}
	for _, h := range households {
		days, err := calendarDays(app, h.Id, tomorrow, tomorrow.AddDate(0, 0, 1), false)
		if err != nil {
			continue
		}
		var lines []string
		for _, o := range days {
			if !o.Remind || o.Date != tomorrow.Format(dayFormat) {
				continue
			}
			line := strings.TrimSpace(o.Icon + " " + o.Title)
			if o.Start != "" {
				if t, err := time.Parse(time.RFC3339, o.Start); err == nil {
					line += " at " + t.Format("15:04")
				}
			}
			lines = append(lines, line)
		}
		if len(lines) == 0 {
			continue
		}
		title := "Tomorrow: " + lines[0]
		if len(lines) > 1 {
			title = "Tomorrow: " + strconv.Itoa(len(lines)) + " things"
		}
		sendNews(app, h.Id, News{Title: title, Body: strings.Join(lines, "\n"), Tags: "calendar", Open: "calendar"})
	}
}

// eventWords: a word in an event's title and its emoji (last known word wins, as for staples).
var eventWords = map[string]string{}

func init() {
	for emoji, words := range map[string]string{
		"🎂": "birthday bday", "🗑️": "bin bins rubbish trash garbage waste", "♻️": "recycling recycle glass paper",
		"🦷": "dentist", "🩺": "doctor gp appointment checkup", "🐾": "vet", "🏫": "school parent teacher",
		"✈️": "flight holiday holidays vacation trip", "🎉": "party celebration", "⚽": "football soccer match",
		"🏊": "swimming swim", "🎵": "concert piano guitar lesson music", "💍": "wedding anniversary",
		"💇": "haircut hairdresser barber", "🚗": "car mot service tyres", "🛠️": "plumber electrician repair",
		"🏥": "hospital", "💼": "work meeting conference", "🎄": "christmas", "🎃": "halloween", "🐣": "easter",
		"🍽️": "dinner lunch brunch", "👶": "babysitter", "📦": "delivery parcel", "🧹": "cleaner cleaning",
	} {
		for _, w := range strings.Fields(words) {
			eventWords[Key(w)] = emoji
		}
	}
}

// EventEmoji picks an emoji for an event from its title; 📅 when nothing fits.
func EventEmoji(title string) string {
	words := strings.Fields(Key(title))
	for i := len(words) - 1; i >= 0; i-- {
		if e, ok := eventWords[words[i]]; ok {
			return e
		}
	}
	return "📅"
}
