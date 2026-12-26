package hearth

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"image"
	"image/color"
	"image/jpeg"
	"io"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/pdfcpu/pdfcpu/pkg/api"
	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"
)

// scanJPEG is a page as a scanner makes it; n makes it differ from the others.
func scanJPEG(t *testing.T, n int) []byte {
	t.Helper()
	img := image.NewGray(image.Rect(0, 0, 850, 1200))
	for i := range img.Pix {
		img.Pix[i] = 240
	}
	for x := 0; x < 40+n*10; x++ {
		img.SetGray(x, 50, color.Gray{})
	}
	var buf bytes.Buffer
	if err := jpeg.Encode(&buf, img, nil); err != nil {
		t.Fatal(err)
	}
	return buf.Bytes()
}

func scanPDF(t *testing.T, path string, pages int) {
	t.Helper()
	var readers []io.Reader
	for i := range pages {
		readers = append(readers, bytes.NewReader(scanJPEG(t, i)))
	}
	var buf bytes.Buffer
	if err := api.ImportImages(context.Background(), nil, &buf, readers, nil, nil); err != nil {
		t.Fatal(err)
	}
	writeFile(t, path, buf.Bytes())
}

func writeFile(t *testing.T, path string, b []byte) {
	t.Helper()
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(path, b, 0o644); err != nil {
		t.Fatal(err)
	}
}

func pageRecipe(title string, first, last int, continues bool) PageRecipe {
	return PageRecipe{RecognizedRecipe{Title: title, Ingredients: []Ingredient{{"200 g", "flour"}}, Steps: []string{"Bake."}, Tags: []string{"Dessert"}}, first, last, continues}
}

type inboxTest struct {
	t    *testing.T
	app  core.App
	in   *inbox
	dir  string
	me   *client
	fake *fakeScanner
	hid  string
	// calls are the pages asked for, as "count" or "count+" when more follow.
	calls []string
}

func newInboxTest(t *testing.T, answer func(call int, p bookPages) ([]PageRecipe, error)) *inboxTest {
	t.Helper()
	it := &inboxTest{t: t, dir: t.TempDir(), fake: &fakeScanner{}}
	it.fake.readPages = func(p bookPages) ([]PageRecipe, error) {
		c := fmt.Sprint(p.Count)
		if p.More {
			c += "+"
		}
		it.calls = append(it.calls, c)
		return answer(len(it.calls), p)
	}
	cfg := Config{AllowSignup: true, AnthropicAPIKey: "key", RecipeInbox: it.dir}
	scanners := func(scanKey) recognizer { return it.fake }
	app, srv := serverWithApp(t, scanners, cfg)
	it.app = app
	it.in = newInbox(app, cfg, &settingsState{cfg: cfg, newScanner: scanners})
	it.in.settle = 0
	it.me = signUp(t, srv.URL, "dario")
	it.hid = it.me.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Home"})["id"].(string)
	return it
}

func (it *inboxTest) run() string { return it.in.run(context.Background()) }

func (it *inboxTest) drafts() string {
	it.t.Helper()
	records, err := it.app.FindRecordsByFilter("recipe_drafts", "household = {:h}", "file,page,created", 0, 0, dbx.Params{"h": it.hid})
	if err != nil {
		it.t.Fatal(err)
	}
	var out []string
	for _, r := range records {
		out = append(out, fmt.Sprintf("%s@%d-%d", r.GetString("title"), r.GetInt("page"), r.GetInt("last_page")))
	}
	return strings.Join(out, " ")
}

func (it *inboxTest) file(path string) *core.Record {
	it.t.Helper()
	r, err := it.app.FindFirstRecordByData("inbox_files", "path", path)
	if err != nil {
		it.t.Fatalf("%s: %v", path, err)
	}
	return r
}

func (it *inboxTest) limit(pages int) {
	it.t.Helper()
	s, err := it.app.FindFirstRecordByFilter("settings", "id != ''")
	if err != nil {
		it.t.Fatal(err)
	}
	s.Set("recipe_inbox_pages", pages)
	if err := it.app.Save(s); err != nil {
		it.t.Fatal(err)
	}
}

func eq(t *testing.T, what string, got, want any) {
	t.Helper()
	if fmt.Sprint(got) != fmt.Sprint(want) {
		t.Errorf("%s: got %v, want %v", what, got, want)
	}
}

func TestInboxReadsABook(t *testing.T) {
	it := newInboxTest(t, func(call int, p bookPages) ([]PageRecipe, error) {
		switch call {
		case 1: // pages 1-6: the last recipe starts on 6 and goes on
			return []PageRecipe{pageRecipe("Pancakes", 2, 3, false), pageRecipe("Waffles", 4, 6, false), pageRecipe("Trifle", 6, 6, true)}, nil
		case 2: // pages 6-8: the waffles end on 6, and are seen again
			return []PageRecipe{pageRecipe("Waffles", 1, 1, false), pageRecipe("Trifle", 1, 2, false), pageRecipe("Scones", 3, 3, false)}, nil
		}
		t.Errorf("call %d: %+v", call, p.Count)
		return nil, nil
	})
	scanPDF(t, filepath.Join(it.dir, "Nonna's_book.pdf"), 8)
	eq(t, "stopped", it.run(), "")
	eq(t, "calls", it.calls, "[6+ 3]")
	eq(t, "drafts", it.drafts(), "Pancakes@2-3 Waffles@4-6 Trifle@6-7 Scones@8-8")
	f := it.file("Nonna's_book.pdf")
	eq(t, "file", []any{f.GetString("status"), f.GetInt("pages"), f.GetInt("recipes")}, "[done 8 4]")

	// The draft carries its pages, and the household sees it; nobody else does.
	d := it.me.items("/api/collections/recipe_drafts/records?sort=page")[0]
	eq(t, "source", d["source"], "Nonna's book")
	eq(t, "tags", d["tags"], "[dessert]")
	eq(t, "pictures", len(d["pictures"].([]any)), 2)
	it.me.deny("POST", "/api/collections/recipe_drafts/records", map[string]any{"household": it.hid, "title": "x"})
	other := signUp(t, it.me.base, "other")
	other.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Next door"})
	eq(t, "others' drafts", len(other.items("/api/collections/recipe_drafts/records")), 0)
	eq(t, "others' inbox", other.must(200, "GET", "/api/hearth/inbox", nil)["mine"], false)
	if code, _ := other.do("POST", "/api/hearth/inbox/read", nil); code != 403 {
		t.Errorf("another household started the reading: %d", code)
	}

	// Another night: nothing new, not even when the file is renamed or copied.
	if err := os.Rename(filepath.Join(it.dir, "Nonna's_book.pdf"), filepath.Join(it.dir, "Nonna.pdf")); err != nil {
		t.Fatal(err)
	}
	b, _ := os.ReadFile(filepath.Join(it.dir, "Nonna.pdf"))
	eq(t, "renamed", it.run(), "")
	writeFile(t, filepath.Join(it.dir, "copy", "Nonna (1).pdf"), b)
	eq(t, "copied", it.run(), "")
	eq(t, "calls", len(it.calls), 2)
	eq(t, "waiting", it.me.must(200, "GET", "/api/hearth/inbox", nil)["waiting"], 0)
}

func TestInboxStopsForTheNight(t *testing.T) {
	it := newInboxTest(t, func(call int, p bookPages) ([]PageRecipe, error) {
		return []PageRecipe{pageRecipe(fmt.Sprintf("Recipe %d", call), 1, 1, false)}, nil
	})
	it.limit(13)
	scanPDF(t, filepath.Join(it.dir, "Big.pdf"), 20)
	it.run()
	eq(t, "first night", it.calls, "[6+ 6+]")
	eq(t, "waiting", it.me.must(200, "GET", "/api/hearth/inbox", nil)["waiting"], 1)
	it.run()
	eq(t, "second night", it.calls, "[6+ 6+ 6+ 2]")
	eq(t, "drafts", it.drafts(), "Recipe 1@1-1 Recipe 2@7-7 Recipe 3@13-13 Recipe 4@19-19")
	eq(t, "status", it.file("Big.pdf").GetString("status"), "done")

	// So low a limit that six pages never fit.
	it.limit(2)
	scanPDF(t, filepath.Join(it.dir, "Small.pdf"), 3)
	it.calls = nil
	it.run()
	it.run()
	eq(t, "two a night", it.calls, "[2+ 1]")
}

func TestInboxPicturesInAFolder(t *testing.T) {
	it := newInboxTest(t, func(call int, p bookPages) ([]PageRecipe, error) {
		if p.Count == 3 {
			return []PageRecipe{pageRecipe("Lasagne", 1, 2, false), pageRecipe("Ragù", 3, 3, false)}, nil
		}
		return []PageRecipe{pageRecipe("Card", 1, 1, false)}, nil
	})
	for i, n := range []string{"page 10.jpg", "page 2.jpg", "page 1.jpg"} {
		writeFile(t, filepath.Join(it.dir, "Zia Rosa", n), scanJPEG(t, i))
	}
	writeFile(t, filepath.Join(it.dir, "card.jpg"), scanJPEG(t, 7))
	writeFile(t, filepath.Join(it.dir, "notes.txt"), []byte("not a scan"))
	writeFile(t, filepath.Join(it.dir, "Zia Rosa", "@eaDir", "page 1.jpg"), scanJPEG(t, 8))
	writeFile(t, filepath.Join(it.dir, "phone.heic"), []byte("heic"))
	writeFile(t, filepath.Join(it.dir, "Zia Rosa", "page 3.jpg"), []byte("broken"))
	it.run()
	eq(t, "calls", it.calls, "[1 3]")
	r, err := it.app.FindFirstRecordByData("recipe_drafts", "title", "Lasagne")
	if err != nil {
		t.Fatal(err)
	}
	eq(t, "lasagne", []any{r.GetString("source"), r.GetString("file"), len(r.GetStringSlice("pictures"))}, "[Zia Rosa Zia Rosa/page 1.jpg 2]")
	if r, _ := it.app.FindFirstRecordByData("recipe_drafts", "title", "Card"); r == nil || r.GetString("source") != "" {
		t.Errorf("card: %v", r)
	}
	eq(t, "heic", it.file("phone.heic").GetString("status"), "failed")
	eq(t, "broken", it.file("Zia Rosa/page 3.jpg").GetString("status"), "failed")

	// One more page the next day: only that one is read.
	writeFile(t, filepath.Join(it.dir, "Zia Rosa", "page 11.jpg"), scanJPEG(t, 9))
	it.run()
	eq(t, "calls", it.calls, "[1 3 1]")
}

func TestInboxTrouble(t *testing.T) {
	var fail error
	bad := 0 // a page that's always refused
	it := newInboxTest(t, nil)
	it.fake.readPages = func(p bookPages) ([]PageRecipe, error) {
		it.calls = append(it.calls, fmt.Sprint(p.Count))
		if fail != nil {
			return nil, fail
		}
		next := it.file("Book.pdf").GetInt("next_page")
		if bad >= next && bad < next+p.Count {
			return nil, userError("Gemini couldn't read this.")
		}
		return []PageRecipe{pageRecipe(fmt.Sprintf("From %d", next), 1, 1, false)}, nil
	}
	scanPDF(t, filepath.Join(it.dir, "Book.pdf"), 6)

	// The key is wrong or the service down: nothing is skipped, and people are told.
	fail = serviceError("The key was rejected.")
	eq(t, "stopped", it.run(), "The key was rejected.")
	fail = fmt.Errorf("oops: %w", errUnreachable)
	if s := it.run(); !strings.Contains(s, "tonight") {
		t.Errorf("stopped: %q", s)
	}
	eq(t, "tries", it.file("Book.pdf").GetInt("tries"), 0)

	// One page can't be read: only that one is left out.
	fail, bad = nil, 3
	eq(t, "stopped", it.run(), "")
	f := it.file("Book.pdf")
	eq(t, "status", f.GetString("status"), "done")
	eq(t, "problem", f.GetString("problem"), "Page 3 was skipped: Gemini couldn't read this.")

	// An error nobody can explain: it's tried on three nights, then skipped.
	fail = errors.New("claude returned 400")
	scanPDF(t, filepath.Join(it.dir, "Odd.pdf"), 1)
	it.run()
	it.run()
	eq(t, "waiting", it.file("Odd.pdf").GetString("status"), "waiting")
	it.run()
	eq(t, "given up", it.file("Odd.pdf").GetString("status"), "done")

	// Not a PDF at all: failed, and can be tried again.
	writeFile(t, filepath.Join(it.dir, "fake.pdf"), []byte("hello"))
	it.run()
	r := it.file("fake.pdf")
	eq(t, "fake", r.GetString("status"), "failed")
	it.me.must(204, "POST", "/api/hearth/inbox/"+r.Id+"/again", nil)
	eq(t, "again", it.file("fake.pdf").GetString("status"), "waiting")

	// The folder goes away for a night (a disk that's off): progress is kept.
	it.limit(6)
	fail = nil
	scanPDF(t, filepath.Join(it.dir, "Long.pdf"), 7)
	it.run()
	eq(t, "next page", it.file("Long.pdf").GetInt("next_page"), 7)
	if err := os.Rename(it.dir, it.dir+"-off"); err != nil {
		t.Fatal(err)
	}
	it.run()
	if p := it.me.must(200, "GET", "/api/hearth/inbox", nil)["problem"].(string); !strings.Contains(p, "no folder") {
		t.Errorf("problem: %q", p)
	}
	if code, _ := it.me.do("POST", "/api/hearth/inbox/read", nil); code != 400 {
		t.Errorf("read now without a folder: %d", code)
	}
	if err := os.Mkdir(it.dir, 0o755); err != nil { // an empty mount point
		t.Fatal(err)
	}
	it.run()
	eq(t, "gone", it.file("Long.pdf").GetString("status"), "gone")
	os.Remove(it.dir)
	if err := os.Rename(it.dir+"-off", it.dir); err != nil {
		t.Fatal(err)
	}
	it.calls = nil
	it.run()
	eq(t, "calls", it.calls, "[1]")
	eq(t, "done", it.file("Long.pdf").GetString("status"), "done")
}

func TestInboxOnSynology(t *testing.T) {
	share := t.TempDir()
	link := filepath.Join(t.TempDir(), "hearth") // DSM links the shared folder
	if err := os.Symlink(share, link); err != nil {
		t.Fatal(err)
	}
	cfg := Config{AllowSignup: true, Share: link}
	app, _ := serverWithApp(t, func(scanKey) recognizer { return nil }, cfg)
	in := newInbox(app, cfg, &settingsState{cfg: cfg})
	dir, _ := in.folder()
	eq(t, "problem", folderProblem(dir, false), "")
	writeFile(t, filepath.Join(share, "Recipe inbox", "a.jpg"), scanJPEG(t, 0))
	files, err := listInbox(dir)
	if err != nil || len(files) != 1 || files[0].path != "a.jpg" {
		t.Errorf("files: %v %v", files, err)
	}
	in.cfg.Share = filepath.Join(share, "nowhere")
	dir, _ = in.folder()
	if p := folderProblem(dir, false); !strings.Contains(p, "no folder") {
		t.Errorf("problem: %q", p)
	}
}

func TestGeminiReadsPages(t *testing.T) {
	answer := `{"recipes":[{"is_recipe":true,"title":"Pancakes","description":"","servings":"4","ingredients":[{"quantity":"200 g","name":"flour"}],"steps":["Mix."],"tags":[],"first_page":2,"last_page":3,"continues":true}]}`
	srv, got := fakeGemini(t, 200, geminiAnswer(answer, "STOP"))
	s, err := newGeminiScanner("AIza-test", "gemini-test", srv.URL)
	if err != nil {
		t.Fatal(err)
	}
	out, err := s.ReadPages(context.Background(), bookPages{PDF: []byte("%PDF"), Count: 3, More: true}, []string{"quick"})
	if err != nil || len(out) != 1 || out[0].Title != "Pancakes" || out[0].FirstPage != 2 || !out[0].Continues {
		t.Fatalf("got %+v, %v", out, err)
	}
	raw := fmt.Sprint(*got)
	for _, want := range []string{"application/pdf", "these 3 pages", "More pages follow", "first_page", "quick"} {
		if !strings.Contains(raw, want) {
			t.Errorf("not sent to Gemini: %s", want)
		}
	}
	if strings.Contains(raw, "additionalProperties") {
		t.Error("additionalProperties sent to Gemini")
	}
}
