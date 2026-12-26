package hearth

import (
	"bytes"
	"image"
	"image/png"
	"io"
	"mime/multipart"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestMatchReceipt(t *testing.T) {
	items := []ReceiptMatch{{Kind: "item", ID: "i1", Name: "milk"}, {Kind: "item", ID: "i2", Name: "Bananas"}, {Kind: "item", ID: "i3", Name: "cherry tomatoes"}}
	staples := []ReceiptMatch{{Kind: "staple", ID: "s1", Name: "coffee"}, {Kind: "staple", ID: "s2", Name: "milk"}}
	got := MatchReceipt([]ReceiptLine{
		{Text: "OATLY BARISTA", Name: "oat milk"}, {Text: "WHOLE MILK", Name: "milk"}, {Text: "BIO BANANEN", Name: "banana"},
		{Text: "TOMATOES", Name: "tomatoes"}, {Text: "LAVAZZA", Name: "Coffee"}, {Text: "BAG", Name: "carrier bag"},
	}, items, staples)
	want := []string{"item:i1", "staple:s2", "item:i2", "item:i3", "staple:s1", ""}
	for i, l := range got {
		m := ""
		if l.Match != nil {
			m = l.Match.Kind + ":" + l.Match.ID
		}
		if m != want[i] {
			t.Errorf("%q → %q, want %q", l.Name, m, want[i])
		}
	}
}

func TestReceiptAndBarcodes(t *testing.T) {
	off := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if strings.HasSuffix(r.URL.Path, "/7394376616228") {
			io.WriteString(w, `{"status":1,"product":{"product_name":"Oat Drink Barista","generic_name":"Oat drink","brands":"Oatly"}}`)
			return
		}
		io.WriteString(w, `{"status":0}`)
	}))
	defer off.Close()
	old := offURL
	offURL = off.URL + "/api/v2/product/"
	defer func() { offURL = old }()

	scanner := &fakeScanner{}
	srv := server(t, scanner, Config{AllowSignup: true})
	alice := signUp(t, srv.URL, "Alice")
	house := alice.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Home"})
	hid := house["id"].(string)
	list := alice.must(200, "POST", "/api/collections/lists/records", map[string]any{"household": hid, "owner": alice.id, "name": "Weekly", "shared": true})["id"].(string)
	alice.must(204, "POST", "/api/hearth/lists/"+list+"/add", map[string]any{"ingredients": []any{map[string]any{"name": "milk"}, map[string]any{"name": "bananas"}, map[string]any{"name": "bread"}}})
	alice.must(200, "POST", "/api/hearth/pantry/flag", map[string]any{"name": "coffee"})

	// A receipt: what's on it is matched to the list and to what ran out.
	var buf bytes.Buffer
	w := multipart.NewWriter(&buf)
	part, _ := w.CreateFormFile("photo", "receipt.png")
	_ = png.Encode(part, image.NewRGBA(image.Rect(0, 0, 400, 900)))
	w.WriteField("list", list)
	w.Close()
	req, _ := http.NewRequest("POST", srv.URL+"/api/hearth/receipt", &buf)
	req.Header.Set("Content-Type", w.FormDataContentType())
	req.Header.Set("Authorization", alice.token)
	code, r := alice.send(req)
	if code != 200 || r["shop"] != "Corner shop" {
		t.Fatalf("%d %v", code, r)
	}
	matched := map[string]string{}
	for _, l := range r["lines"].([]any) {
		line := l.(map[string]any)
		if m, ok := line["match"].(map[string]any); ok {
			matched[line["name"].(string)] = m["kind"].(string) + " " + m["name"].(string)
		}
	}
	if matched["oat milk"] != "item milk" || matched["bananas"] != "item bananas" || matched["coffee"] != "staple coffee" || len(matched) != 3 {
		t.Errorf("matched %v", matched)
	}
	if got := strings.Join(scanner.gotTags, ","); !strings.Contains(got, "bread") || !strings.Contains(got, "coffee") {
		t.Errorf("the household's names weren't given: %v", got)
	}

	// A barcode nobody linked yet: Open Food Facts names it; linking it flags it.
	b := alice.must(200, "GET", "/api/hearth/barcode/7394376616228", nil)
	if b["known"] != false || b["name"] != "Oat drink" || b["product"] != "Oatly Oat Drink Barista" {
		t.Errorf("lookup %v", b)
	}
	item := alice.must(200, "POST", "/api/hearth/barcode", map[string]any{"code": "7394376616228", "name": "oat milk"})
	if item["out_of_stock"] != true || item["icon"] != "🥛" {
		t.Errorf("flagged %v", item)
	}
	if b := alice.must(200, "GET", "/api/hearth/barcode/7394376616228", nil); b["known"] != true || b["name"] != "oat milk" {
		t.Errorf("remembered %v", b)
	}
	if b := alice.must(200, "GET", "/api/hearth/barcode/4000000000000", nil); b["name"] != "" {
		t.Errorf("unknown %v", b)
	}
	alice.must(400, "GET", "/api/hearth/barcode/notacode", nil)
	alice.must(400, "POST", "/api/hearth/barcode", map[string]any{"code": "123", "name": "x"})
}
