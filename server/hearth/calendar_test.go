package hearth

import (
	"github.com/pocketbase/pocketbase/core"

	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
	"time"
)

func TestRepeats(t *testing.T) {
	jan31 := time.Date(2027, 1, 31, 0, 0, 0, 0, time.Local)
	if got := nth(jan31, repeatMonthly, 1).Format(dayFormat); got != "2027-02-28" {
		t.Errorf("31 Jan monthly → %s, want the last day of February", got)
	}
	if got := nth(jan31, repeatMonthly, 2).Format(dayFormat); got != "2027-03-31" {
		t.Errorf("then %s", got)
	}
	leap := time.Date(2028, 2, 29, 0, 0, 0, 0, time.Local)
	if got := nth(leap, repeatYearly, 1).Format(dayFormat); got != "2029-02-28" {
		t.Errorf("29 Feb yearly → %s", got)
	}
	if !nth(leap, "", 1).IsZero() {
		t.Error("a one-off happens once")
	}
}

// How often and how long: repeats end on their last day, and a trip across a
// clock change keeps its days.
func TestRepeatEndsAndClockChanges(t *testing.T) {
	berlin, err := time.LoadLocation("Europe/Berlin")
	if err != nil {
		t.Skip(err)
	}
	was := time.Local
	time.Local = berlin
	defer func() { time.Local = was }()
	col := core.NewBaseCollection("events")
	col.Fields.Add(&core.TextField{Name: "title"}, &core.TextField{Name: "repeat"}, &core.BoolField{Name: "all_day"}, &core.BoolField{Name: "away"},
		&core.DateField{Name: "start"}, &core.DateField{Name: "end"}, &core.DateField{Name: "until"})
	at := func(s string) time.Time { d, _ := time.ParseInLocation(dayFormat, s, time.Local); return d }

	swim := core.NewRecord(col)
	swim.Load(map[string]any{"title": "Swimming", "repeat": repeatWeekly, "all_day": true, "start": "2027-01-04 00:00:00.000Z", "until": "2027-01-17 00:00:00.000Z"})
	if got := occurrences(swim, nil, at("2027-01-01"), at("2027-03-01")); len(got) != 2 {
		t.Errorf("until the 17th: %d times, want 2", len(got))
	}
	// The day after the last one isn't included.
	swim.Set("until", "2027-01-10 00:00:00.000Z")
	if got := occurrences(swim, nil, at("2027-01-01"), at("2027-03-01")); len(got) != 1 {
		t.Errorf("until the 10th: %d times, want 1", len(got))
	}

	// Clocks go forward on 28 March 2027.
	trip := core.NewRecord(col)
	trip.Load(map[string]any{"title": "Trip", "repeat": repeatYearly, "all_day": true, "away": true, "start": "2026-03-20 00:00:00.000Z", "end": "2026-03-22 00:00:00.000Z"})
	weekly := core.NewRecord(col)
	weekly.Load(map[string]any{"title": "Weekend", "repeat": repeatWeekly, "all_day": true, "start": "2027-03-19 00:00:00.000Z", "end": "2027-03-22 00:00:00.000Z"})
	got := occurrences(weekly, nil, at("2027-03-25"), at("2027-03-31"))
	if len(got) != 1 || got[0].Date != "2027-03-26" || got[0].Until != "2027-03-29" {
		t.Errorf("weekend across the clock change: %+v", got)
	}

	// Away with nobody named is everyone.
	if away := AwayOn(occurrences(trip, nil, at("2026-03-01"), at("2026-04-01")))["2026-03-21"]; len(away) != 1 || away[0] != "Everyone" {
		t.Errorf("away %v", away)
	}
	// 18:00 where the server is, not in UTC.
	if !reminderTime(time.Date(2027, 7, 1, 16, 0, 0, 0, time.UTC)) || reminderTime(time.Date(2027, 7, 1, 18, 0, 0, 0, time.UTC)) {
		t.Error("reminders don't go out at 18:00 local time")
	}
}

func TestCalendar(t *testing.T) {
	var mu sync.Mutex
	var news []string
	ntfy := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		b, _ := io.ReadAll(r.Body)
		mu.Lock()
		news = append(news, r.URL.Query().Get("title")+" | "+string(b))
		mu.Unlock()
	}))
	defer ntfy.Close()
	app, srv := serverWithApp(t, nil, Config{AllowSignup: true, NtfyURL: ntfy.URL + "/hearth"})
	alice := signUp(t, srv.URL, "Alice")
	bob := signUp(t, srv.URL, "Bob")
	mallory := signUp(t, srv.URL, "Mallory")
	house := alice.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Home"})
	hid := house["id"].(string)
	bob.must(200, "POST", "/api/hearth/join", map[string]any{"code": house["invite_code"]})
	mallory.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Elsewhere"})

	now := time.Now()
	today := time.Date(now.Year(), now.Month(), now.Day(), 0, 0, 0, 0, time.Local)
	day := func(d int) string { return today.AddDate(0, 0, d).Format(dayFormat) }
	allDay := func(d int) string { return day(d) + " 00:00:00.000Z" }
	ev := func(c *client, body map[string]any) map[string]any {
		body["household"] = hid
		body["created_by"] = c.id
		return c.must(200, "POST", "/api/collections/events/records", body)
	}
	// A bin day that started two years ago, every week, with a reminder.
	bins := ev(alice, map[string]any{"title": "Bins out", "start": today.AddDate(0, 0, 1-7*104).Format(dayFormat) + " 00:00:00.000Z", "all_day": true, "repeat": "weekly", "remind": true})
	if bins["icon"] != "🗑️" {
		t.Errorf("icon %v", bins["icon"])
	}
	ev(alice, map[string]any{"title": "Bob's birthday", "start": allDay(3), "all_day": true, "repeat": "yearly"})
	ev(bob, map[string]any{"title": "Work trip", "start": allDay(2), "end": allDay(4), "all_day": true, "away": true, "who": []string{bob.id}})
	dentist := today.AddDate(0, 0, 1).Add(15*time.Hour + 30*time.Minute)
	ev(alice, map[string]any{"title": "Dentist", "start": dentist.UTC().Format("2006-01-02 15:04:05.000Z"), "remind": true})
	// Others can't add to this household's calendar, nor see it.
	mallory.deny("POST", "/api/collections/events/records", map[string]any{"household": hid, "created_by": mallory.id, "title": "x", "start": allDay(1)})
	if got := mallory.items("/api/collections/events/records"); len(got) != 0 {
		t.Errorf("Mallory sees %v", got)
	}
	// A picked dinner shows too.
	meal := alice.must(200, "POST", "/api/collections/meals/records", map[string]any{"household": hid, "day": day(2), "title": "Lentil dal", "added_by": alice.id})
	alice.must(200, "POST", "/api/hearth/plan/pick", map[string]any{"meal": meal["id"]})

	var days []Occurrence
	alice.getJSON("/api/hearth/calendar?from="+day(0)+"&to="+day(14), &days)
	count := map[string]int{}
	for _, o := range days {
		count[o.Title]++
	}
	if count["Bins out"] != 2 || count["Bob's birthday"] != 1 || count["Work trip"] != 1 || count["Dentist"] != 1 || count["Lentil dal"] != 1 {
		t.Errorf("calendar %v", count)
	}
	for _, o := range days {
		if o.Title == "Dentist" && (o.AllDay || !strings.Contains(o.Start, "15:30")) {
			t.Errorf("dentist %+v", o)
		}
		if o.Title == "Work trip" && (o.Until != day(4) || len(o.Who) != 1 || o.Who[0] != "Bob") {
			t.Errorf("trip %+v", o)
		}
	}
	alice.must(400, "GET", "/api/hearth/calendar?from="+day(0)+"&to="+day(800), nil)

	// The plan knows Bob is away (on the days of the trip that fall in its week).
	plan := alice.must(200, "GET", "/api/hearth/plan?from="+weekStart(today.AddDate(0, 0, 3)).Format(dayFormat), nil)
	for _, d := range plan["days"].([]any) {
		pd := d.(map[string]any)
		if pd["date"] == day(3) && (pd["away"] == nil || pd["away"].([]any)[0] != "Bob") {
			t.Errorf("plan day %v", pd)
		}
	}
	for d := 2; d <= 4; d++ {
		if away := AwayOn(days)[day(d)]; len(away) != 1 || away[0] != "Bob" {
			t.Errorf("day %d away %v", d, away)
		}
	}

	// The TV sees the next two weeks.
	tok := alice.must(200, "POST", "/api/hearth/dashboard-token", nil)["token"].(string)
	req, _ := http.NewRequest("GET", srv.URL+"/api/hearth/dashboard", nil)
	req.Header.Set("Authorization", "Bearer "+tok)
	_, dash := (&client{t: t, base: srv.URL}).send(req)
	if up, _ := dash["upcoming"].([]any); len(up) < 5 {
		t.Errorf("upcoming %v", dash["upcoming"])
	}

	// The evening before: one message with tomorrow's reminders.
	sendReminders(app, today.Add(18*time.Hour))
	deadline := time.Now().Add(5 * time.Second)
	for {
		mu.Lock()
		got := strings.Join(news, "\n")
		mu.Unlock()
		if strings.Contains(got, "Home: Tomorrow: 2 things") && strings.Contains(got, "Dentist at 15:30") && strings.Contains(got, "Bins out") {
			break
		}
		if time.Now().After(deadline) {
			t.Fatalf("news %q", got)
		}
		time.Sleep(50 * time.Millisecond)
	}
}
