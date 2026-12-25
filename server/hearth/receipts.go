package hearth

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"regexp"
	"strings"
	"time"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/migrations"
	"github.com/pocketbase/pocketbase/tools/router"
	"github.com/pocketbase/pocketbase/tools/types"
)

// After shopping: a photo of the receipt ticks off what was bought (Claude
// or Gemini read it; the household checks before anything is ticked) and is
// kept for the household's spending (spending.go), and a staple's barcode, scanned with the phone, flags it as run out.

func init() {
	migrations.Register(func(app core.App) error {
		households, err := app.FindCollectionByNameOrId("households")
		if err != nil {
			return err
		}
		barcodes := core.NewBaseCollection("barcodes")
		barcodes.Fields.Add(
			&core.RelationField{Name: "household", CollectionId: households.Id, MaxSelect: 1, Required: true, CascadeDelete: true},
			&core.TextField{Name: "code", Required: true, Pattern: `^[0-9]{6,14}$`},
			&core.TextField{Name: "name", Required: true, Max: 200},
		)
		barcodes.AddIndex("idx_barcodes_code", true, "household, code", "")
		// Learnt through /api/hearth/barcode; can be read and forgotten here.
		barcodes.ListRule = types.Pointer(ruleMember)
		barcodes.ViewRule = types.Pointer(ruleMember)
		barcodes.DeleteRule = types.Pointer(ruleMember)
		return app.Save(barcodes)
	}, func(app core.App) error {
		if c, err := app.FindCollectionByNameOrId("barcodes"); err == nil {
			return app.Delete(c)
		}
		return nil
	}, "1766736000_hearth_barcodes.go")
}

// ---- Receipts ----

// Receipt is what's read from a receipt photo.
type Receipt struct {
	IsReceipt bool          `json:"is_receipt"`
	Shop      string        `json:"shop"`
	Date      string        `json:"date"` // 2026-12-08
	Time      string        `json:"time"` // 17:42, or ""
	Total     float64       `json:"total"`
	Currency  string        `json:"currency"` // EUR
	Lines     []ReceiptLine `json:"lines"`

	// Once it's kept (spending.go).
	ID string `json:"id"`
	// It was in the household's spending already.
	Already bool `json:"already,omitempty"`
	// No total could be read: it's the lines added up.
	Estimated bool `json:"estimated,omitempty"`
}

// ReceiptLine is one thing bought: as printed, and in plain words.
type ReceiptLine struct {
	Text  string  `json:"text"`  // "OATLY BARISTA 1L"
	Name  string  `json:"name"`  // "oat milk"
	Price float64 `json:"price"` // 2.15, what was paid
	// What one costs, or a kilo when Unit is "kg", before any discount; 0 if unclear.
	UnitPrice float64 `json:"unit_price"`
	Unit      string  `json:"unit"`
	// What it ticks off, when Hearth found it on the list or the Ran out list.
	Match *ReceiptMatch `json:"match,omitempty"`
}

// ReceiptMatch is an item on the list ("item") or a staple that ran out ("staple").
type ReceiptMatch struct {
	Kind string `json:"kind"`
	ID   string `json:"id"`
	Name string `json:"name"`
	List string `json:"list,omitempty"` // the list an item is on
}

const receiptSystemPrompt = `You read photos of shop receipts for a household shopping app, and return them as JSON.

- lines: one entry per product bought, in order. Leave out totals, subtotals, VAT, payment, change,
  deposits (Pfand), bag charges, discounts and loyalty lines.
- text: the product as printed, without its price, quantity or tax letter.
- price: what was paid for the line (a number, less any discount printed for it), or 0 if unclear.
- unit_price: the regular price of one, before discounts: for "3 x 1,19   3,57" it is 1.19, for a
  single product the same as its undiscounted price. For something weighed it is the price per kilo,
  and unit is "kg"; otherwise unit is "". 0 if unclear.
- name: what the product is, in plain everyday words, in the language of the receipt, as someone
  would write it on a shopping list: "OATLY BARISTA 1L" is "oat milk", "BIO BANANEN" is "Bananen".
  When a product is one of the names the household uses (given below), use that name exactly.
- shop: the shop's everyday name, without company form, branch or address ("BILLA AG Filiale 1234"
  is "Billa"), or "". When it is one of the shops the household knows (given below), use that name.
- date: the day of the purchase as YYYY-MM-DD, or "" if it isn't legible. Receipts usually print the day
  before the month ("08.12.26" is 2026-12-08), except American ones. time: as HH:MM (24 hours), or "".
- total: the amount paid for the whole purchase, not the cash handed over, or 0 if it isn't legible.
  Below zero for a refund. currency: its ISO code ("EUR"), from the symbol or the shop's country, or "".
- is_receipt: false if the photo is not a receipt; then leave the rest empty.`

var receiptSchema = map[string]any{
	"type":                 "object",
	"additionalProperties": false,
	"required":             []string{"is_receipt", "shop", "date", "time", "total", "currency", "lines"},
	"properties": map[string]any{
		"is_receipt": map[string]any{"type": "boolean"},
		"shop":       map[string]any{"type": "string"},
		"date":       map[string]any{"type": "string"},
		"time":       map[string]any{"type": "string"},
		"total":      map[string]any{"type": "number"},
		"currency":   map[string]any{"type": "string"},
		"lines": map[string]any{"type": "array", "items": map[string]any{
			"type": "object", "additionalProperties": false, "required": []string{"text", "name", "price", "unit_price", "unit"},
			"properties": map[string]any{
				"text": map[string]any{"type": "string"}, "name": map[string]any{"type": "string"}, "price": map[string]any{"type": "number"},
				"unit_price": map[string]any{"type": "number"}, "unit": map[string]any{"type": "string", "enum": []string{"", "kg"}},
			},
		}},
	},
}

func receiptPrompt(names, shops []string) string {
	p := "Read this receipt. Today is " + time.Now().Format(dayFormat) + "."
	if len(names) > 0 {
		if len(names) > 80 {
			names = names[:80]
		}
		p += "\n\nNames the household uses for what it's buying: " + strings.Join(names, ", ")
	}
	if len(shops) > 0 {
		p += "\n\nShops the household knows: " + strings.Join(shops, ", ")
	}
	return p
}

func (s *claudeScanner) ReadReceipt(ctx context.Context, img []byte, names, shops []string) (*Receipt, error) {
	var out Receipt
	if err := s.ask(ctx, receiptSystemPrompt, receiptPrompt(names, shops), receiptSchema, img, &out, "That receipt is too long to read in one go."); err != nil {
		return nil, err
	}
	return &out, nil
}

func (s *geminiScanner) ReadReceipt(ctx context.Context, img []byte, names, shops []string) (*Receipt, error) {
	var out Receipt
	if err := s.ask(ctx, receiptSystemPrompt, receiptPrompt(names, shops), withoutAdditionalProperties(receiptSchema), img, &out, "That receipt is too long to read in one go."); err != nil {
		return nil, err
	}
	return &out, nil
}

// MatchReceipt finds what each line ticks off: an item still to buy on the
// list first, else a staple that ran out. A name matches when one's words
// are all in the other's ("milk" and "oat milk"), each thing at most once.
func MatchReceipt(lines []ReceiptLine, items, staples []ReceiptMatch) []ReceiptLine {
	words := func(s string) []string { return strings.Fields(Key(s)) }
	contains := func(big, small []string) bool {
		if len(small) == 0 {
			return false
		}
		have := map[string]bool{}
		for _, w := range big {
			have[w] = true
		}
		for _, w := range small {
			if !have[w] {
				return false
			}
		}
		return true
	}
	used := map[string]bool{}
	find := func(line ReceiptLine, from []ReceiptMatch) *ReceiptMatch {
		lw := append(words(line.Name), words(line.Text)...)
		// Exact names first, then names within the line, then the line within a name.
		for pass := 0; pass < 3; pass++ {
			for i := range from {
				m := from[i]
				if used[m.Kind+m.ID] {
					continue
				}
				mw := words(m.Name)
				ok := false
				switch pass {
				case 0:
					ok = Key(m.Name) == Key(line.Name)
				case 1:
					ok = contains(lw, mw)
				case 2:
					ok = contains(mw, words(line.Name))
				}
				if ok {
					used[m.Kind+m.ID] = true
					return &m
				}
			}
		}
		return nil
	}
	out := make([]ReceiptLine, len(lines))
	for i, l := range lines {
		l.Match = find(l, items)
		if l.Match == nil {
			l.Match = find(l, staples)
		}
		out[i] = l
	}
	return out
}

func readReceipt(e *core.RequestEvent, scanner recognizer) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	if scanner == nil {
		return e.Error(http.StatusServiceUnavailable, "Reading receipts needs an Anthropic or Gemini API key on Hearth's admin page.", nil)
	}
	files, err := e.FindUploadedFiles("photo")
	if err != nil || len(files) == 0 {
		return e.BadRequestError("Attach a photo of the receipt.", nil)
	}
	f, err := files[0].Reader.Open()
	if err != nil {
		return err
	}
	defer f.Close()
	photo, err := io.ReadAll(io.LimitReader(f, maxPhotoBytes))
	if err != nil {
		return err
	}
	items, staples := tickable(e.App, hid, e.Auth.Id, e.Request.FormValue("list"))

	// The same photo again (the phone lost the connection before the answer): it's been read.
	hash := photoHash(photo)
	if r := receiptByPhoto(e.App, hid, hash); r != nil {
		r.Lines = MatchReceipt(r.Lines, items, staples)
		return e.JSON(http.StatusOK, r)
	}

	if !scanTries.allowed(hid) {
		return e.TooManyRequestsError("That's a lot of photos for one hour. Try again a little later.", nil)
	}
	// Receipts are long and their print is small: keep more of the photo than for a recipe.
	img, err := prepareImage(bytes.NewReader(photo), maxReceiptEdge)
	if err != nil {
		return respondScanError(e, err)
	}
	scanTries.failed(hid)

	var names []string
	for _, m := range append(append([]ReceiptMatch{}, items...), staples...) {
		names = append(names, m.Name)
	}
	// Whoever took the photo may put the phone away before it's read: finish and keep it anyway.
	ctx, cancel := context.WithTimeout(context.WithoutCancel(e.Request.Context()), 3*time.Minute)
	defer cancel()
	r, err := scanner.ReadReceipt(ctx, img, names, knownShops(e.App, hid))
	if err != nil {
		return respondScanError(e, err)
	}
	if !r.IsReceipt {
		return e.Error(http.StatusUnprocessableEntity, "That photo doesn't look like a receipt.", nil)
	}
	now := time.Now()
	if !r.tidy(now) {
		return e.Error(http.StatusUnprocessableEntity, noTotal, nil)
	}
	if err := keepReceipt(e.App, hid, e.Auth.Id, hash, r, now); err != nil {
		return e.InternalServerError("Couldn't save the receipt.", err)
	}
	r.Lines = MatchReceipt(r.Lines, items, staples)
	return e.JSON(http.StatusOK, r)
}

// tickable is what a receipt could tick off: what's still to buy (on one
// list, or on every list this person sees), and what ran out.
func tickable(app core.App, hid, uid, listID string) (items, staples []ReceiptMatch) {
	where := dbx.HashExp{"household": hid}
	if listID != "" {
		where["id"] = listID
	}
	lists, _ := app.FindAllRecords("lists", where)
	for _, list := range lists {
		if !list.GetBool("shared") && list.GetString("owner") != uid {
			continue
		}
		open, _ := app.FindAllRecords("items", dbx.HashExp{"list": list.Id, "checked": false})
		for _, it := range open {
			items = append(items, ReceiptMatch{Kind: "item", ID: it.Id, Name: it.GetString("name"), List: list.Id})
		}
	}
	out, _ := app.FindAllRecords("pantry", dbx.HashExp{"household": hid, "out_of_stock": true})
	for _, p := range out {
		staples = append(staples, ReceiptMatch{Kind: "staple", ID: p.Id, Name: p.GetString("name")})
	}
	return items, staples
}

// knownShops are the shops on the household's latest receipts, so that one shop keeps one name.
func knownShops(app core.App, hid string) []string {
	recent, _ := app.FindRecordsByFilter("receipts", "household = {:h} && shop != ''", "-day", 100, 0, dbx.Params{"h": hid})
	var shops []string
	seen := map[string]bool{}
	for _, r := range recent {
		if name := r.GetString("shop"); !seen[name] && len(shops) < 30 {
			seen[name] = true
			shops = append(shops, name)
		}
	}
	return shops
}

// ---- Barcodes ----

// offURL is Open Food Facts' product lookup (a variable for tests).
var offURL = "https://world.openfoodfacts.org/api/v2/product/"

var offClient = &http.Client{Timeout: 10 * time.Second}

var barcodePattern = regexp.MustCompile(`^[0-9]{6,14}$`)

// productName asks Open Food Facts what a barcode is; "" when it doesn't know.
// The plain name ("Oat drink") is preferred to the brand's ("Oatly Barista").
func productName(ctx context.Context, code string) (name, product string) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, offURL+url.PathEscape(code)+"?fields=product_name,generic_name,brands", nil)
	if err != nil {
		return "", ""
	}
	req.Header.Set("User-Agent", "Hearth/1.0 (household shopping app)")
	resp, err := offClient.Do(req)
	if err != nil {
		return "", ""
	}
	defer resp.Body.Close()
	var r struct {
		Status  int `json:"status"`
		Product struct {
			ProductName string `json:"product_name"`
			GenericName string `json:"generic_name"`
			Brands      string `json:"brands"`
		} `json:"product"`
	}
	if json.NewDecoder(io.LimitReader(resp.Body, 1<<20)).Decode(&r) != nil || r.Status != 1 {
		return "", ""
	}
	product = strings.TrimSpace(strings.TrimSpace(r.Product.Brands+" ") + " " + r.Product.ProductName)
	name = strings.TrimSpace(r.Product.GenericName)
	if name == "" {
		name = strings.TrimSpace(r.Product.ProductName)
	}
	if len([]rune(name)) > 60 {
		name = string([]rune(name)[:60])
	}
	return name, strings.TrimSpace(product)
}

func registerShoppingExtras(auth *router.RouterGroup[*core.RequestEvent], scannerFor func(core.App) recognizer) {
	auth.POST("/receipt", func(e *core.RequestEvent) error { return readReceipt(e, scannerFor(e.App)) })

	// What a barcode is: a staple the household linked it to, or what Open Food Facts calls it.
	auth.GET("/barcode/{code}", func(e *core.RequestEvent) error {
		hid, err := householdOf(e)
		if err != nil {
			return err
		}
		code := e.Request.PathValue("code")
		if !barcodePattern.MatchString(code) {
			return e.BadRequestError("That isn't a product barcode.", nil)
		}
		if r, err := e.App.FindFirstRecordByFilter("barcodes", "household = {:h} && code = {:c}", dbx.Params{"h": hid, "c": code}); err == nil {
			return e.JSON(http.StatusOK, map[string]any{"code": code, "known": true, "name": r.GetString("name"), "icon": Emoji(r.GetString("name"))})
		}
		name, product := productName(e.Request.Context(), code)
		return e.JSON(http.StatusOK, map[string]any{"code": code, "known": false, "name": name, "product": product, "icon": Emoji(name)})
	})

	// Links a barcode to a staple (remembered for next time) and flags it as run out.
	auth.POST("/barcode", func(e *core.RequestEvent) error {
		hid, err := householdOf(e)
		if err != nil {
			return err
		}
		var body struct {
			Code string `json:"code"`
			Name string `json:"name"`
		}
		_ = e.BindBody(&body)
		body.Name = strings.TrimSpace(body.Name)
		if !barcodePattern.MatchString(body.Code) || Key(body.Name) == "" {
			return e.BadRequestError("Say what it is.", nil)
		}
		r, err := e.App.FindFirstRecordByFilter("barcodes", "household = {:h} && code = {:c}", dbx.Params{"h": hid, "c": body.Code})
		if err != nil {
			col, cerr := e.App.FindCollectionByNameOrId("barcodes")
			if cerr != nil {
				return cerr
			}
			r = core.NewRecord(col)
			r.Set("household", hid)
			r.Set("code", body.Code)
		}
		r.Set("name", body.Name)
		if err := e.App.Save(r); err != nil {
			return e.InternalServerError("Couldn't remember that barcode.", err)
		}
		item, err := flagStaple(e.App, hid, e.Auth, body.Name)
		if err != nil {
			return e.InternalServerError(fmt.Sprintf("Couldn't flag %s.", body.Name), err)
		}
		return e.JSON(http.StatusOK, item)
	})
}
