package hearth

import (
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
// or Gemini read it; the household checks before anything is ticked), and a
// staple's barcode, scanned with the phone, flags it as run out.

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
	Total     float64       `json:"total"`
	Lines     []ReceiptLine `json:"lines"`
}

// ReceiptLine is one thing bought: as printed, and in plain words.
type ReceiptLine struct {
	Text  string  `json:"text"`  // "OATLY BARISTA 1L"
	Name  string  `json:"name"`  // "oat milk"
	Price float64 `json:"price"` // 2.15
	// What it ticks off, when Hearth found it on the list or the Ran out list.
	Match *ReceiptMatch `json:"match,omitempty"`
}

// ReceiptMatch is an item on the list ("item") or a staple that ran out ("staple").
type ReceiptMatch struct {
	Kind string `json:"kind"`
	ID   string `json:"id"`
	Name string `json:"name"`
}

const receiptSystemPrompt = `You read photos of shop receipts for a household shopping app, and return them as JSON.

- lines: one entry per product bought, in order. Leave out totals, subtotals, VAT, payment, change,
  deposits (Pfand), bag charges, discounts and loyalty lines.
- text: the line as printed. price: what it cost (the line's total, a number), or 0 if unclear.
- name: what the product is, in plain everyday words, in the language of the receipt, as someone
  would write it on a shopping list: "OATLY BARISTA 1L" is "oat milk", "BIO BANANEN" is "Bananen".
  When a product is one of the names the household uses (given below), use that name exactly.
- shop: the shop's name, or "". total: the amount paid, or 0.
- is_receipt: false if the photo is not a receipt; then leave the rest empty.`

var receiptSchema = map[string]any{
	"type":                 "object",
	"additionalProperties": false,
	"required":             []string{"is_receipt", "shop", "total", "lines"},
	"properties": map[string]any{
		"is_receipt": map[string]any{"type": "boolean"},
		"shop":       map[string]any{"type": "string"},
		"total":      map[string]any{"type": "number"},
		"lines": map[string]any{"type": "array", "items": map[string]any{
			"type": "object", "additionalProperties": false, "required": []string{"text", "name", "price"},
			"properties": map[string]any{
				"text": map[string]any{"type": "string"}, "name": map[string]any{"type": "string"}, "price": map[string]any{"type": "number"},
			},
		}},
	},
}

func receiptPrompt(names []string) string {
	p := "Read this receipt."
	if len(names) > 0 {
		if len(names) > 80 {
			names = names[:80]
		}
		p += "\n\nNames the household uses for what it's buying: " + strings.Join(names, ", ")
	}
	return p
}

func (s *claudeScanner) ReadReceipt(ctx context.Context, img []byte, names []string) (*Receipt, error) {
	var out Receipt
	if err := s.ask(ctx, receiptSystemPrompt, receiptPrompt(names), receiptSchema, img, &out, "That receipt is too long to read in one go."); err != nil {
		return nil, err
	}
	return &out, nil
}

func (s *geminiScanner) ReadReceipt(ctx context.Context, img []byte, names []string) (*Receipt, error) {
	var out Receipt
	if err := s.ask(ctx, receiptSystemPrompt, receiptPrompt(names), withoutAdditionalProperties(receiptSchema), img, &out, "That receipt is too long to read in one go."); err != nil {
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
	if !scanTries.allowed(hid) {
		return e.TooManyRequestsError("That's a lot of photos for one hour. Try again a little later.", nil)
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
	img, err := prepareImage(f)
	if err != nil {
		return respondScanError(e, err)
	}
	scanTries.failed(hid)

	// What it could tick off: the list's items still to buy, and what ran out.
	var items, staples []ReceiptMatch
	if id := e.Request.FormValue("list"); id != "" {
		if list, err := e.App.FindRecordById("lists", id); err == nil && list.GetString("household") == hid &&
			(list.GetBool("shared") || list.GetString("owner") == e.Auth.Id) {
			open, _ := e.App.FindAllRecords("items", dbx.HashExp{"list": id})
			for _, it := range open {
				if !it.GetBool("checked") {
					items = append(items, ReceiptMatch{Kind: "item", ID: it.Id, Name: it.GetString("name")})
				}
			}
		}
	}
	out, _ := e.App.FindAllRecords("pantry", dbx.HashExp{"household": hid})
	for _, p := range out {
		if p.GetBool("out_of_stock") {
			staples = append(staples, ReceiptMatch{Kind: "staple", ID: p.Id, Name: p.GetString("name")})
		}
	}
	var names []string
	for _, m := range append(append([]ReceiptMatch{}, items...), staples...) {
		names = append(names, m.Name)
	}

	ctx, cancel := context.WithTimeout(e.Request.Context(), 3*time.Minute)
	defer cancel()
	r, err := scanner.ReadReceipt(ctx, img, names)
	if err != nil {
		return respondScanError(e, err)
	}
	if !r.IsReceipt {
		return e.Error(http.StatusUnprocessableEntity, "That photo doesn't look like a receipt.", nil)
	}
	r.Lines = MatchReceipt(r.Lines, items, staples)
	return e.JSON(http.StatusOK, r)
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
