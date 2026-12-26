package hearth

import (
	"bytes"
	"image"
	"image/color"
	"image/png"
	"mime/multipart"
	"net/http"
	"testing"
	"time"
)

func TestTidyReceipt(t *testing.T) {
	now := time.Date(2026, 12, 25, 18, 0, 0, 0, time.Local)
	r := Receipt{Shop: " Billa ", Date: "2026-12-24", Time: "25:00", Currency: "eur", Total: 7.401, Lines: []ReceiptLine{{Text: "MILCH", Price: 1.999}}}
	if !r.tidy(now) || r.Shop != "Billa" || r.Date != "2026-12-24" || r.Time != "" || r.Currency != "EUR" || r.Total != 7.4 || r.Lines[0].Price != 2 || r.Estimated {
		t.Errorf("tidied: %+v", r)
	}
	for _, day := range []string{"2027-12-24", "2016-12-24", "24.12.26", ""} {
		r := Receipt{Date: day, Total: 1}
		if r.tidy(now); r.Date != "" {
			t.Errorf("%q was kept as a day", day)
		}
	}
	// No total on the photo: the lines added up, and marked so.
	r = Receipt{Lines: []ReceiptLine{{Price: 1.1}, {Price: 2.2}}}
	if !r.tidy(now) || r.Total != 3.3 || !r.Estimated {
		t.Errorf("estimated: %+v", r)
	}
	if (&Receipt{Shop: "Billa"}).tidy(now) {
		t.Error("a receipt without any amount was accepted")
	}
}

func TestSumSpending(t *testing.T) {
	line := func(text string, unit float64) ReceiptLine {
		return ReceiptLine{Text: text, Name: text, UnitPrice: unit, Price: unit}
	}
	all := []Receipt{
		{Shop: "Billa", Date: "2026-10-05", Total: 20, Currency: "EUR", Lines: []ReceiptLine{line("MILCH 1L", 1.20), line("BUTTER", 2), line("KAFFEE", 9)}},
		{Shop: "Billa", Date: "2026-11-05", Total: 30, Currency: "EUR", Lines: []ReceiptLine{line("MILCH 1L", 1.30), line("BUTTER", 2.5)}},
		{Shop: "Spar", Date: "2026-11-28", Total: 50, Currency: "EUR", Lines: []ReceiptLine{line("BUTTER", 1)}},
		{Shop: "BILLA", Date: "2026-12-01", Total: 10.1, Currency: "EUR", Lines: []ReceiptLine{line("Milch 1l", 1.50), line("BUTTER", 1.9), line("KAFFEE", 90)}},
		{Shop: "Spar", Date: "2026-12-20", Total: 5.2, Currency: "EUR", Lines: []ReceiptLine{line("BROT", 3)}},
		{Shop: "Migros", Date: "2026-12-21", Total: 12, Currency: "CHF"},
	}
	s := SumSpending(all, "2026-12", "2026-12-25")
	// Compared with November up to the 25th: not the 28th's shop.
	if s.Total != 15.3 || s.Before != 30 || !s.SoFar || s.Currency != "EUR" || s.First != "2026-10" {
		t.Errorf("december: %+v", s)
	}
	if len(s.Months) != 3 || s.Months[0] != (MonthTotal{"2026-10", 20}) || s.Months[1].Total != 80 {
		t.Errorf("months: %v", s.Months)
	}
	if len(s.Other) != 1 || s.Other[0] != (CurrencyTotal{"CHF", 12}) {
		t.Errorf("other currencies: %v", s.Other)
	}
	if len(s.Receipts) != 3 || s.Receipts[0].Shop != "Migros" {
		t.Errorf("receipts: %v", s.Receipts)
	}
	// Milk is up since October. Butter is cheaper, the other shop's doesn't count, coffee was misread.
	if len(s.Dearer) != 1 || s.Dearer[0].Was != 1.2 || s.Dearer[0].Now != 1.5 || s.Dearer[0].Percent != 25 || s.Dearer[0].Since != "2026-10-05" {
		t.Errorf("dearer: %+v", s.Dearer)
	}
	nov := SumSpending(all, "2026-11", "2026-12-25")
	if nov.SoFar || nov.Total != 80 || nov.Before != 20 || len(nov.Dearer) != 2 || nov.Dearer[0].Text != "BUTTER" {
		t.Errorf("november: %+v", nov)
	}
	if empty := SumSpending(nil, "2026-12", "2026-12-25"); empty.First != "" || empty.Months == nil || empty.Receipts == nil {
		t.Errorf("empty: %+v", empty)
	}
}

// photograph sends a photo of a receipt; another shade is another photo.
func photograph(t *testing.T, c *client, shade uint8) (int, map[string]any) {
	t.Helper()
	img := image.NewRGBA(image.Rect(0, 0, 40, 90))
	img.Set(1, 1, color.RGBA{shade, 0, 0, 255})
	var buf bytes.Buffer
	w := multipart.NewWriter(&buf)
	part, _ := w.CreateFormFile("photo", "receipt.png")
	_ = png.Encode(part, img)
	w.Close()
	req, _ := http.NewRequest("POST", c.base+"/api/hearth/receipt", &buf)
	req.Header.Set("Content-Type", w.FormDataContentType())
	req.Header.Set("Authorization", c.token)
	return c.send(req)
}

func TestReceiptsAreKept(t *testing.T) {
	scanner := &fakeScanner{}
	srv := server(t, scanner, Config{AllowSignup: true})
	alice, bob, mallory := signUp(t, srv.URL, "Alice"), signUp(t, srv.URL, "Bob"), signUp(t, srv.URL, "Mallory")
	house := alice.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Home"})
	hid := house["id"].(string)
	bob.must(200, "POST", "/api/hearth/join", map[string]any{"code": house["invite_code"]})
	mallory.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Elsewhere"})

	// Without naming a list, everything the person sees can be ticked off, and nothing they don't.
	for name, shared := range map[string]bool{"Weekly": true, "Secret": false} {
		id := bob.must(200, "POST", "/api/collections/lists/records", map[string]any{"household": hid, "owner": bob.id, "name": name, "shared": shared})["id"].(string)
		item := map[bool]string{true: "bananas", false: "coffee"}[shared]
		bob.must(204, "POST", "/api/hearth/lists/"+id+"/add", map[string]any{"ingredients": []any{map[string]any{"name": item}}})
	}

	// The photo is all it takes: read, and kept.
	today := time.Now().Format(dayFormat)
	code, r := photograph(t, alice, 1)
	if code != 200 || r["id"] == "" || r["date"] != today || r["currency"] != "EUR" || r["already"] == true {
		t.Fatalf("%d %v", code, r)
	}
	lines := r["lines"].([]any)
	if m, _ := lines[1].(map[string]any)["match"].(map[string]any); m == nil || m["name"] != "bananas" || m["list"] == "" {
		t.Errorf("bananas not matched: %v", lines[1])
	}
	if m := lines[2].(map[string]any)["match"]; m != nil {
		t.Errorf("matched something on a private list: %v", m)
	}
	sum := func(c *client) map[string]any { return c.must(200, "GET", "/api/hearth/spending", nil) }
	if s := sum(bob); s["total"] != 7.4 || len(s["receipts"].([]any)) != 1 {
		t.Errorf("spending: %v", s)
	}

	// The same photo again isn't read again; another photo of the same receipt isn't counted again.
	if _, r := photograph(t, alice, 1); r["already"] != true || scanner.receiptsRead != 1 || len(r["lines"].([]any)) != 4 {
		t.Errorf("same photo: %v, read %d times", r, scanner.receiptsRead)
	}
	if _, r := photograph(t, bob, 2); r["already"] != true || scanner.receiptsRead != 2 {
		t.Errorf("same receipt: %v", r)
	}
	if len(scanner.gotShops) != 1 || scanner.gotShops[0] != "Corner shop" {
		t.Errorf("known shops: %v", scanner.gotShops)
	}
	// Two shops at the same place for the same amount, at different times, are two.
	for i, at := range []string{"09:10", "17:45"} {
		scanner.receipt = &Receipt{IsReceipt: true, Shop: "Bakery", Date: today, Time: at, Total: 3, Currency: "EUR"}
		if _, r := photograph(t, alice, uint8(10+i)); r["already"] == true {
			t.Errorf("%s taken for the other: %v", at, r)
		}
	}
	if s := sum(alice); s["total"] != 13.4 {
		t.Errorf("spending: %v", s["total"])
	}
	scanner.receipt = &Receipt{IsReceipt: true, Shop: "Bakery"}
	if code, _ := photograph(t, alice, 20); code != 422 {
		t.Errorf("without an amount: %d", code)
	}

	// Read on the phone.
	kept := alice.must(200, "POST", "/api/hearth/receipt/keep", map[string]any{"total": 20.5, "date": today, "currency": "EUR"})
	path := "/api/collections/receipts/records/" + kept["id"].(string)
	// A misread amount can be put right, by the household only; the rest can't be made up.
	bob.must(200, "PATCH", path, map[string]any{"total": 2.05, "shop": "Kiosk"})
	bob.deny("PATCH", path, map[string]any{"lines": []any{}})
	bob.deny("PATCH", path, map[string]any{"day": "yesterday"})
	mallory.deny("PATCH", path, map[string]any{"total": 1})
	mallory.deny("GET", path, nil)
	mallory.deny("DELETE", path, nil)
	alice.deny("POST", "/api/collections/receipts/records", map[string]any{"household": hid, "day": today, "total": 1, "currency": "EUR"})
	if s := sum(mallory); s["total"] != 0.0 {
		t.Errorf("mallory sees %v", s)
	}
	bob.must(204, "DELETE", path, nil)
	if s := sum(alice); s["total"] != 13.4 {
		t.Errorf("after deleting: %v", s["total"])
	}
	alice.must(400, "GET", "/api/hearth/spending?month=december", nil)
}
