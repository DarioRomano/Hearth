package hearth

import (
	"crypto/sha256"
	"encoding/hex"
	"math"
	"net/http"
	"regexp"
	"sort"
	"strings"
	"time"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/migrations"
	"github.com/pocketbase/pocketbase/tools/router"
	"github.com/pocketbase/pocketbase/tools/types"
)

// Grocery spending: every receipt that's photographed (receipts.go) is kept,
// without its photo. From those come what a month cost, and what costs more
// than it did.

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
		receipts := core.NewBaseCollection("receipts")
		receipts.Fields.Add(
			&core.RelationField{Name: "household", CollectionId: households.Id, MaxSelect: 1, Required: true, CascadeDelete: true},
			&core.TextField{Name: "shop", Max: 100},
			// The day and time printed on it: 2026-12-08, 17:42 ("" when it has none).
			&core.TextField{Name: "day", Required: true, Pattern: `^\d{4}-(0[1-9]|1[0-2])-(0[1-9]|[12]\d|3[01])$`},
			&core.TextField{Name: "time", Pattern: `^([01]\d|2[0-3]):[0-5]\d$`},
			// Below zero when money was given back.
			&core.NumberField{Name: "total", Min: types.Pointer(-maxTotal), Max: types.Pointer(maxTotal)},
			&core.TextField{Name: "currency", Required: true, Pattern: `^[A-Z]{3}$`},
			&core.JSONField{Name: "lines", MaxSize: 200000},
			&core.RelationField{Name: "added_by", CollectionId: users.Id, MaxSelect: 1},
			// Of the photo as it was sent, so that sending it again doesn't count twice.
			&core.TextField{Name: "photo_hash", Hidden: true, Max: 64},
			&core.AutodateField{Name: "created", OnCreate: true},
			&core.AutodateField{Name: "updated", OnCreate: true, OnUpdate: true},
		)
		receipts.AddIndex("idx_receipts_day", false, "household, day", "")
		// Added by photographing them (POST /api/hearth/receipt); what was misread can be put right here.
		receipts.ListRule = types.Pointer(ruleMember)
		receipts.ViewRule = types.Pointer(ruleMember)
		receipts.UpdateRule = types.Pointer(ruleMember + ` && ` + ruleKeepHousehold +
			` && @request.body.lines:isset = false && @request.body.added_by:isset = false && @request.body.photo_hash:isset = false`)
		receipts.DeleteRule = types.Pointer(ruleMember)
		return app.Save(receipts)
	}, func(app core.App) error {
		if c, err := app.FindCollectionByNameOrId("receipts"); err == nil {
			return app.Delete(c)
		}
		return nil
	}, "1766908800_hearth_receipts.go")
}

const (
	maxTotal        = 100000.0
	defaultCurrency = "EUR"
	monthFormat     = "2006-01"
)

var (
	clockPattern    = regexp.MustCompile(`^([01]\d|2[0-3]):[0-5]\d$`)
	currencyPattern = regexp.MustCompile(`^[A-Z]{3}$`)
)

func photoHash(photo []byte) string {
	sum := sha256.Sum256(photo)
	return hex.EncodeToString(sum[:])
}

func cents(v float64) float64 { return math.Round(v*100) / 100 }

func clip(s string, n int) string {
	s = strings.TrimSpace(s)
	if r := []rune(s); len(r) > n {
		return string(r[:n])
	}
	return s
}

// tidy puts right what a reader can get wrong. False when there's no amount to keep.
func (r *Receipt) tidy(now time.Time) bool {
	r.Shop = clip(r.Shop, 100)
	if !clockPattern.MatchString(r.Time) {
		r.Time = ""
	}
	r.Currency = strings.ToUpper(strings.TrimSpace(r.Currency))
	if !currencyPattern.MatchString(r.Currency) {
		r.Currency = ""
	}
	// A day that's still to come, or long gone, was misread.
	day, err := time.ParseInLocation(dayFormat, r.Date, time.Local)
	if err != nil || day.After(now.AddDate(0, 0, 1)) || day.Before(now.AddDate(-2, 0, 0)) {
		r.Date = ""
	}
	if len(r.Lines) > 400 {
		r.Lines = r.Lines[:400]
	}
	sum := 0.0
	for i := range r.Lines {
		l := &r.Lines[i]
		l.Text, l.Name, l.Match = clip(l.Text, 200), clip(l.Name, 200), nil
		l.Price, l.UnitPrice = cents(l.Price), cents(l.UnitPrice)
		sum += l.Price
	}
	r.Total = cents(r.Total)
	r.Estimated = false
	if r.Total == 0 && sum != 0 {
		r.Total, r.Estimated = cents(sum), true
	}
	return r.Total != 0 && math.Abs(r.Total) < maxTotal
}

// keepReceipt saves a receipt for the household's spending, unless it's there
// already (photographed twice, or by two people); then Already is set.
func keepReceipt(app core.App, hid, uid, hash string, r *Receipt, now time.Time) error {
	return app.RunInTransaction(func(tx core.App) error {
		if r.Currency == "" {
			r.Currency = defaultCurrency
			if last, err := tx.FindRecordsByFilter("receipts", "household = {:h}", "-created", 1, 0, dbx.Params{"h": hid}); err == nil && len(last) > 0 {
				r.Currency = last[0].GetString("currency")
			}
		}
		// Without a printed day it can be one photographed on another day this week.
		from, to := r.Date, r.Date
		if r.Date == "" {
			r.Date = now.Format(dayFormat)
			from, to = now.AddDate(0, 0, -7).Format(dayFormat), r.Date
		}
		near, err := tx.FindRecordsByFilter("receipts", "household = {:h} && day >= {:a} && day <= {:b}", "", 0, 0,
			dbx.Params{"h": hid, "a": from, "b": to})
		if err != nil {
			return err
		}
		for _, old := range near {
			if sameReceipt(old, r) {
				r.ID, r.Date, r.Already = old.Id, old.GetString("day"), true
				return nil
			}
		}
		col, err := tx.FindCollectionByNameOrId("receipts")
		if err != nil {
			return err
		}
		rec := core.NewRecord(col)
		for k, v := range map[string]any{
			"household": hid, "shop": r.Shop, "day": r.Date, "time": r.Time, "total": r.Total,
			"currency": r.Currency, "lines": r.Lines, "added_by": uid, "photo_hash": hash,
		} {
			rec.Set(k, v)
		}
		if err := tx.Save(rec); err != nil {
			return err
		}
		r.ID = rec.Id
		return nil
	})
}

func sameReceipt(old *core.Record, r *Receipt) bool {
	if cents(old.GetFloat("total")) != r.Total || old.GetString("currency") != r.Currency {
		return false
	}
	if a, b := old.GetString("time"), r.Time; a != "" && b != "" {
		return a == b
	}
	a, b := Key(old.GetString("shop")), Key(r.Shop)
	return a == "" || b == "" || a == b
}

// receiptByPhoto finds the receipt a photo was read into before, if it was.
func receiptByPhoto(app core.App, hid, hash string) *Receipt {
	rec, err := app.FindFirstRecordByFilter("receipts", "household = {:h} && photo_hash = {:p}", dbx.Params{"h": hid, "p": hash})
	if err != nil {
		return nil
	}
	r := receiptOf(rec)
	r.IsReceipt, r.Already = true, true
	return &r
}

func receiptOf(rec *core.Record) Receipt {
	r := Receipt{
		ID: rec.Id, Shop: rec.GetString("shop"), Date: rec.GetString("day"), Time: rec.GetString("time"),
		Total: rec.GetFloat("total"), Currency: rec.GetString("currency"),
	}
	_ = rec.UnmarshalJSONField("lines", &r.Lines)
	return r
}

// ---- What it adds up to ----

// Spending is a month of groceries.
type Spending struct {
	Month    string  `json:"month"`
	Currency string  `json:"currency"`
	Total    float64 `json:"total"`
	// The month before: all of it, or up to the same day while this month is still going.
	Before float64 `json:"before"`
	SoFar  bool    `json:"soFar"`
	// Up to six months, ending with this one; none before the first receipt.
	Months []MonthTotal `json:"months"`
	Dearer []Dearer     `json:"dearer"`
	// Paid in another currency, on holiday say: not in the totals.
	Other    []CurrencyTotal `json:"other"`
	Receipts []Receipt       `json:"receipts"`
	// The first month with a receipt; "" when there are none at all.
	First string `json:"first"`
}

type MonthTotal struct {
	Month string  `json:"month"`
	Total float64 `json:"total"`
}

type CurrencyTotal struct {
	Currency string  `json:"currency"`
	Total    float64 `json:"total"`
}

// Dearer is something that costs more than it did, in the same shop.
type Dearer struct {
	Name    string  `json:"name"`
	Text    string  `json:"text"` // as printed: which one it is
	Icon    string  `json:"icon"`
	Shop    string  `json:"shop"`
	Unit    string  `json:"unit"` // "kg", or "" for a piece
	Was     float64 `json:"was"`
	Now     float64 `json:"now"`
	Since   string  `json:"since"` // the day it cost Was
	Percent int     `json:"percent"`
}

// SumSpending works out a month from all the household's receipts.
func SumSpending(all []Receipt, month, today string) Spending {
	s := Spending{Month: month, Currency: defaultCurrency, Months: []MonthTotal{}, Dearer: []Dearer{}, Other: []CurrencyTotal{}, Receipts: []Receipt{}}
	// Newest first, as they're listed.
	all = append([]Receipt{}, all...)
	sort.SliceStable(all, func(i, j int) bool { return all[i].Date+all[i].Time > all[j].Date+all[j].Time })
	count := map[string]int{}
	for _, r := range all {
		count[r.Currency]++
		if m := r.Date[:7]; s.First == "" || m < s.First {
			s.First = m
		}
	}
	for c, n := range count {
		if best := count[s.Currency]; n > best || n == best && c < s.Currency {
			s.Currency = c
		}
	}
	start, err := time.Parse(monthFormat, month)
	if err != nil {
		return s
	}
	before := start.AddDate(0, -1, 0).Format(monthFormat)
	s.SoFar = month == today[:7]
	totals, other := map[string]float64{}, map[string]float64{}
	for _, r := range all {
		m := r.Date[:7]
		if m == month {
			s.Receipts = append(s.Receipts, r)
		}
		if r.Currency != s.Currency {
			if m == month {
				other[r.Currency] += r.Total
			}
			continue
		}
		totals[m] += r.Total
		if m == before && (!s.SoFar || r.Date[8:] <= today[8:]) {
			s.Before += r.Total
		}
	}
	s.Total, s.Before = cents(totals[month]), cents(s.Before)
	for i := 5; i >= 0; i-- {
		if m := start.AddDate(0, -i, 0).Format(monthFormat); s.First != "" && m >= s.First {
			s.Months = append(s.Months, MonthTotal{m, cents(totals[m])})
		}
	}
	for c, t := range other {
		s.Other = append(s.Other, CurrencyTotal{c, cents(t)})
	}
	sort.Slice(s.Other, func(i, j int) bool { return s.Other[i].Currency < s.Other[j].Currency })
	s.Dearer = dearer(all, s.Currency, month, start.AddDate(-1, 0, 0).Format(monthFormat))
	return s
}

// dearer compares what was bought in a month with what the same thing (the
// same words printed by the same shop) cost when it was first bought in the
// year before. receipts are newest first.
func dearer(receipts []Receipt, currency, month, from string) []Dearer {
	now, first := map[string]Dearer{}, map[string]Dearer{}
	days := map[string]string{}
	for _, r := range receipts {
		m := r.Date[:7]
		if m > month || m < from || r.Currency != currency {
			continue
		}
		for _, l := range r.Lines {
			price, what := l.UnitPrice, Key(l.Text)
			if price <= 0 || what == "" || r.Shop == "" {
				continue
			}
			id := strings.Join([]string{Key(r.Shop), what, l.Unit}, "|")
			d := Dearer{Name: l.Name, Text: l.Text, Shop: r.Shop, Unit: l.Unit, Now: price, Since: r.Date}
			if _, seen := now[id]; !seen {
				if m != month {
					continue // not bought this month
				}
				now[id], days[id] = d, r.Date
			}
			if r.Date < days[id] {
				first[id] = d // the oldest is seen last
			}
		}
	}
	out := []Dearer{}
	for id, d := range now {
		was, ok := first[id]
		// Three times the price is a misread, or another thing by the same name.
		if !ok || d.Now < was.Now+0.01 || d.Now >= 3*was.Now {
			continue
		}
		d.Was, d.Since, d.Icon = was.Now, was.Since, Emoji(d.Name)
		d.Percent = int(math.Round(100 * (d.Now - d.Was) / d.Was))
		if d.Percent >= 1 {
			out = append(out, d)
		}
	}
	sort.Slice(out, func(i, j int) bool {
		if out[i].Percent != out[j].Percent {
			return out[i].Percent > out[j].Percent
		}
		return out[i].Text < out[j].Text
	})
	if len(out) > 15 {
		out = out[:15]
	}
	return out
}

func registerSpending(auth *router.RouterGroup[*core.RequestEvent]) {
	// ?month=2026-12; without it, this month.
	auth.GET("/spending", func(e *core.RequestEvent) error {
		hid, err := householdOf(e)
		if err != nil {
			return err
		}
		today := time.Now().Format(dayFormat)
		month := e.Request.URL.Query().Get("month")
		if month == "" {
			month = today[:7]
		}
		if _, err := time.Parse(monthFormat, month); err != nil {
			return e.BadRequestError("Say which month, like 2026-12.", nil)
		}
		records, err := e.App.FindAllRecords("receipts", dbx.HashExp{"household": hid})
		if err != nil {
			return err
		}
		all := make([]Receipt, len(records))
		for i, rec := range records {
			all[i] = receiptOf(rec)
		}
		return e.JSON(http.StatusOK, SumSpending(all, month, today))
	})

	// A receipt the phone read by itself (no AI key on the server).
	auth.POST("/receipt/keep", func(e *core.RequestEvent) error {
		hid, err := householdOf(e)
		if err != nil {
			return err
		}
		var r Receipt
		if err := e.BindBody(&r); err != nil {
			return e.BadRequestError("Invalid body.", err)
		}
		r.ID, r.Already = "", false
		now := time.Now()
		if !r.tidy(now) {
			return e.Error(http.StatusUnprocessableEntity, noTotal, nil)
		}
		if err := keepReceipt(e.App, hid, e.Auth.Id, "", &r, now); err != nil {
			return e.InternalServerError("Couldn't save the receipt.", err)
		}
		return e.JSON(http.StatusOK, r)
	})
}

const noTotal = "Hearth couldn't find what it came to. Try again with the whole receipt in the picture."
