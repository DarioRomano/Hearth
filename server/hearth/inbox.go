package hearth

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"net/http"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"sync"
	"time"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/migrations"
	"github.com/pocketbase/pocketbase/tools/filesystem"
	"github.com/pocketbase/pocketbase/tools/router"
	"github.com/pocketbase/pocketbase/tools/types"
)

// The recipe inbox: a folder on the NAS for scans of old cookbooks and family
// recipes (PDFs and photos). Every night Hearth reads what's new there, a few
// pages at a time, and turns it into drafts, which wait until someone in the
// household checks them. The files themselves are never changed or removed.
//
// Pages go to Claude or Gemini and are paid for with the server's key, so a
// night has a limit, no page is read twice, and a book that's too long for
// one night goes on the next.

const (
	inboxAt = "0 2 * * *" // before the nightly backup, so the drafts are in it
	// Pages in one request: enough for a recipe to fit whole, few enough for the answer to.
	pagesPerRead = 6
	// Pages a night, unless the admin page says otherwise.
	pagesPerNight = 40
	// Nights a page may fail for no clear reason before it's skipped.
	maxPageTries = 3
	// Files looked at in the folder.
	maxInboxFiles = 5000
)

const (
	fileWaiting = "waiting"
	fileDone    = "done"
	fileFailed  = "failed"
	fileGone    = "gone" // taken out of the folder before it was read to the end
)

func init() {
	migrations.Register(func(app core.App) error {
		settings, err := app.FindCollectionByNameOrId("settings")
		if err != nil {
			return err
		}
		settings.Fields.Add(
			&core.TextField{Name: "recipe_inbox", Help: "A folder on the NAS with scans of cookbooks and recipes (PDF, JPEG, PNG), read every night into drafts to check. Empty: \"Recipe inbox\" in Hearth's shared folder, on a Synology NAS."},
			&core.NumberField{Name: "recipe_inbox_pages", OnlyInt: true, Min: types.Pointer(0.0), Help: "The most pages to read from it in one night, as each costs a little with your AI key. Empty or 0: 40."},
		)
		if err := app.Save(settings); err != nil {
			return err
		}
		households, err := app.FindCollectionByNameOrId("households")
		if err != nil {
			return err
		}
		household := func() core.Field {
			return &core.RelationField{Name: "household", CollectionId: households.Id, MaxSelect: 1, Required: true, CascadeDelete: true}
		}

		files := core.NewBaseCollection("inbox_files")
		files.Fields.Add(
			household(),
			&core.TextField{Name: "path", Required: true, Max: 1000}, // within the folder
			&core.TextField{Name: "hash", Max: 64},
			&core.NumberField{Name: "size", OnlyInt: true},
			&core.NumberField{Name: "modified", OnlyInt: true}, // Unix milliseconds
			&core.NumberField{Name: "pages", OnlyInt: true},    // 0: not opened yet
			&core.NumberField{Name: "next_page", OnlyInt: true},
			&core.SelectField{Name: "status", MaxSelect: 1, Required: true, Values: []string{fileWaiting, fileDone, fileFailed, fileGone}},
			&core.TextField{Name: "problem", Max: 1000},
			&core.NumberField{Name: "tries", OnlyInt: true},
			&core.NumberField{Name: "recipes", OnlyInt: true},
			// Recipes already taken from next_page, which is read again when another recipe starts on it.
			&core.JSONField{Name: "taken", Hidden: true, MaxSize: 20000},
			&core.AutodateField{Name: "created", OnCreate: true},
			&core.AutodateField{Name: "updated", OnCreate: true, OnUpdate: true},
		)
		files.AddIndex("idx_inbox_files_path", true, "household, path", "")
		files.AddIndex("idx_inbox_files_hash", false, "household, hash", "")
		// Kept by the server; readable for live updates.
		files.ListRule = types.Pointer(ruleMember)
		files.ViewRule = types.Pointer(ruleMember)
		if err := app.Save(files); err != nil {
			return err
		}

		drafts := core.NewBaseCollection("recipe_drafts")
		drafts.Fields.Add(
			household(),
			&core.TextField{Name: "title", Required: true, Max: 300},
			&core.TextField{Name: "description", Max: 5000},
			&core.TextField{Name: "servings", Max: 100},
			&core.JSONField{Name: "ingredients", MaxSize: 200000},
			&core.JSONField{Name: "steps", MaxSize: 200000},
			&core.JSONField{Name: "tags", MaxSize: 20000},
			&core.TextField{Name: "source", Max: 50}, // the book
			&core.TextField{Name: "file", Max: 1000}, // the scan it's from, and where in it
			&core.NumberField{Name: "page", OnlyInt: true},
			&core.NumberField{Name: "last_page", OnlyInt: true},
			// The pages, to check the draft against: as pictures, and as a PDF if they came from one.
			&core.FileField{Name: "pictures", MaxSelect: 2 * pagesPerRead, MaxSize: 20 << 20, MimeTypes: []string{"image/jpeg"}, Thumbs: []string{"600x0"}},
			&core.FileField{Name: "pdf", MaxSelect: 1, MaxSize: 40 << 20, MimeTypes: []string{"application/pdf"}},
			&core.AutodateField{Name: "created", OnCreate: true},
			&core.AutodateField{Name: "updated", OnCreate: true, OnUpdate: true},
		)
		drafts.AddIndex("idx_recipe_drafts_household", false, "household, file, page", "")
		// Made by the server. Saving one makes a recipe; then, or when nobody wants it, it's deleted.
		drafts.ListRule = types.Pointer(ruleMember)
		drafts.ViewRule = types.Pointer(ruleMember)
		drafts.DeleteRule = types.Pointer(ruleMember)
		return app.Save(drafts)
	}, func(app core.App) error {
		for _, name := range []string{"recipe_drafts", "inbox_files"} {
			if c, err := app.FindCollectionByNameOrId(name); err == nil {
				if err := app.Delete(c); err != nil {
					return err
				}
			}
		}
		c, err := app.FindCollectionByNameOrId("settings")
		if err != nil {
			return nil
		}
		c.Fields.RemoveByName("recipe_inbox")
		c.Fields.RemoveByName("recipe_inbox_pages")
		return app.Save(c)
	}, "1767081600_hearth_inbox.go")
}

type inbox struct {
	app      core.App
	cfg      Config
	settings *settingsState
	settle   time.Duration // how long a file must stay the same to count as copied in full

	mu      sync.Mutex
	running bool
	problem string // why the last run stopped early
}

func newInbox(app core.App, cfg Config, settings *settingsState) *inbox {
	return &inbox{app: app, cfg: cfg, settings: settings, settle: 10 * time.Second}
}

func (in *inbox) schedule() {
	in.app.Cron().MustAdd("hearthRecipeInbox", inboxAt, func() { in.start() })
}

// folder is where the scans are, and how to call it; "" when there's no inbox.
func (in *inbox) folder() (dir, name string) {
	if r := in.settings.record(in.app); r != nil {
		if dir := strings.TrimSpace(r.GetString("recipe_inbox")); dir != "" {
			return dir, dir
		}
	}
	if in.cfg.RecipeInbox != "" {
		return in.cfg.RecipeInbox, in.cfg.RecipeInbox
	}
	if in.cfg.Share != "" {
		dir := filepath.Join(in.cfg.Share, "Recipe inbox")
		// Made for the household to find, once the shared folder is there.
		if _, err := os.Stat(in.cfg.Share); err == nil {
			_ = os.Mkdir(dir, 0o775)
		}
		return dir, `"Recipe inbox" in the shared folder "hearth"`
	}
	return "", ""
}

func (in *inbox) limit() int {
	if r := in.settings.record(in.app); r != nil && r.GetInt("recipe_inbox_pages") > 0 {
		return r.GetInt("recipe_inbox_pages")
	}
	return pagesPerNight
}

// owner is the household whose inbox it is: the first one made on this
// server, the family the NAS belongs to (as for Home Assistant).
func (in *inbox) owner() string {
	first, err := in.app.FindRecordsByFilter("households", "id != ''", "created", 1, 0)
	if err != nil || len(first) == 0 {
		return ""
	}
	return first[0].Id
}

// inboxFolderProblem says in plain words why a folder can't be read; "" when it can.
func inboxFolderProblem(dir string) string {
	f, err := os.Open(dir)
	if err == nil {
		defer f.Close()
		if _, err = f.Readdirnames(1); err == nil || errors.Is(err, io.EOF) {
			return ""
		}
	}
	switch {
	case errors.Is(err, fs.ErrNotExist):
		return "The folder " + dir + " isn't there."
	case errors.Is(err, fs.ErrPermission):
		return "Hearth isn't allowed to read " + dir + ". On a Synology NAS: Control Panel, Shared Folder, Edit, Permissions, System internal user, and give \"hearth\" read access."
	}
	return dir + " isn't a folder Hearth can read."
}

// ---- What's in the folder ----

type inboxFile struct {
	path     string // within the folder, with slashes
	size     int64
	modified int64
}

var (
	inboxPictures = []string{".jpg", ".jpeg", ".png", ".webp", ".tif", ".tiff"}
	inboxTypes    = append([]string{".pdf", ".heic", ".heif"}, inboxPictures...)
)

func extension(path string) string { return strings.ToLower(filepath.Ext(path)) }

// listInbox finds the scans in a folder and the folders in it, in the order a
// person would put them ("page 2" before "page 10").
func listInbox(dir string) ([]inboxFile, error) {
	// The shared folder is a link on Synology; links inside it aren't followed.
	root, err := filepath.EvalSymlinks(dir)
	if err != nil {
		return nil, err
	}
	var out []inboxFile
	err = filepath.WalkDir(root, func(path string, d fs.DirEntry, err error) error {
		if err != nil {
			if path == root {
				return err
			}
			return nil // one folder that can't be read doesn't stop the rest
		}
		if path == root {
			return nil
		}
		// Hidden files, and Synology's own folders (@eaDir, #recycle).
		if strings.ContainsAny(d.Name()[:1], ".@#") {
			if d.IsDir() {
				return filepath.SkipDir
			}
			return nil
		}
		if !d.Type().IsRegular() || !slices.Contains(inboxTypes, extension(path)) {
			return nil
		}
		info, err := d.Info()
		if err != nil {
			return nil
		}
		rel, err := filepath.Rel(root, path)
		if err != nil {
			return nil
		}
		if len(out) >= maxInboxFiles {
			return filepath.SkipAll
		}
		out = append(out, inboxFile{filepath.ToSlash(rel), info.Size(), info.ModTime().UnixMilli()})
		return nil
	})
	slices.SortFunc(out, func(a, b inboxFile) int { return naturalCompare(a.path, b.path) })
	return out, err
}

// naturalCompare orders names with the numbers in them as numbers.
func naturalCompare(a, b string) int {
	x, y := strings.ToLower(a), strings.ToLower(b)
	digit := func(c byte) bool { return c >= '0' && c <= '9' }
	for x != "" && y != "" {
		if digit(x[0]) && digit(y[0]) {
			i, j := 0, 0
			for i < len(x) && digit(x[i]) {
				i++
			}
			for j < len(y) && digit(y[j]) {
				j++
			}
			m, n := strings.TrimLeft(x[:i], "0"), strings.TrimLeft(y[:j], "0")
			if len(m) != len(n) {
				return len(m) - len(n)
			}
			if m != n {
				return strings.Compare(m, n)
			}
			x, y = x[i:], y[j:]
			continue
		}
		if x[0] != y[0] {
			return int(x[0]) - int(y[0])
		}
		x, y = x[1:], y[1:]
	}
	if len(x) != len(y) {
		return len(x) - len(y)
	}
	return strings.Compare(a, b)
}

func sameFile(r *core.Record, f inboxFile) bool {
	return int64(r.GetFloat("size")) == f.size && int64(r.GetFloat("modified")) == f.modified
}

func hashFile(path string) (string, error) {
	f, err := os.Open(path)
	if err != nil {
		return "", err
	}
	defer f.Close()
	h := sha256.New()
	if _, err := io.Copy(h, f); err != nil {
		return "", err
	}
	return hex.EncodeToString(h.Sum(nil)), nil
}

// takeStock brings the records in line with the folder: new files wait to be
// read, a file that was only moved or copied isn't read again.
func (in *inbox) takeStock(hid, dir string, files []inboxFile) error {
	records, err := in.app.FindAllRecords("inbox_files", dbx.HashExp{"household": hid})
	if err != nil {
		return err
	}
	byPath, byHash := map[string]*core.Record{}, map[string]*core.Record{}
	for _, r := range records {
		byPath[r.GetString("path")] = r
		if h := r.GetString("hash"); h != "" {
			byHash[h] = r
		}
	}
	here := map[string]bool{}
	for _, f := range files {
		here[f.path] = true
	}
	col, err := in.app.FindCollectionByNameOrId("inbox_files")
	if err != nil {
		return err
	}
	for _, f := range files {
		r := byPath[f.path]
		if r != nil && sameFile(r, f) {
			if r.GetString("status") == fileGone {
				r.Set("status", fileWaiting)
				if err := in.app.Save(r); err != nil {
					return err
				}
			}
			continue
		}
		hash, err := hashFile(filepath.Join(dir, filepath.FromSlash(f.path)))
		if err != nil {
			in.app.Logger().Warn("recipe inbox: file not read", "file", f.path, "error", err)
			continue
		}
		twin := byHash[hash]
		moved := twin != nil && r == nil && !here[twin.GetString("path")]
		switch {
		case moved:
			r = twin
			if r.GetString("status") == fileGone {
				r.Set("status", fileWaiting)
			}
		case r != nil && r.GetString("hash") == hash: // only touched
		default:
			if r == nil {
				r = core.NewRecord(col)
				r.Set("household", hid)
			}
			r.Set("hash", hash)
			r.Set("next_page", 1)
			r.Set("pages", 0)
			r.Set("tries", 0)
			r.Set("recipes", 0)
			r.Set("taken", nil)
			r.Set("problem", "")
			r.Set("status", fileWaiting)
			switch {
			case twin != nil && twin.Id != r.Id:
				r.Set("status", fileDone) // a copy of one that's read, or will be
			case extension(f.path) == ".heic" || extension(f.path) == ".heif":
				r.Set("status", fileFailed)
				r.Set("problem", "Hearth can't read HEIC photos. Save it as a JPEG.")
			case extension(f.path) == ".pdf" && f.size > maxPDFBytes:
				r.Set("status", fileFailed)
				r.Set("problem", "This PDF is over 300 MB. Split it into parts.")
			case extension(f.path) != ".pdf":
				r.Set("pages", 1)
			}
		}
		r.Set("path", f.path)
		r.Set("size", f.size)
		r.Set("modified", f.modified)
		if err := in.app.Save(r); err != nil {
			return err
		}
		byPath[f.path], byHash[hash] = r, r
	}
	for _, r := range records {
		if !here[r.GetString("path")] && r.GetString("status") == fileWaiting {
			r.Set("status", fileGone) // where it got to is kept, in case it's back
			if err := in.app.Save(r); err != nil {
				return err
			}
		}
	}
	return nil
}

// ---- Reading ----

// scannedBook is something to read page by page: a PDF, or the pictures in one folder.
type scannedBook interface {
	source() string
	// left is how many pages are still to be read. The methods below count from the first of those.
	left() int
	load(ctx context.Context, count int) (bookPages, error)
	// where is a page's file and its number in it.
	where(page int) (file string, number int)
	// scans are the pages of a recipe, to check it against.
	scans(ctx context.Context, first, last int) (pictures [][]byte, pdf []byte)
	taken() []string
	tries() int
	// advance records that count pages are done, that recipes were found on
	// them, and what was already taken from the page after them.
	advance(tx core.App, count, recipes int, taken []string) error
	// skip gives up on the first page.
	skip(tx core.App, why string) error
	failedOnce(tx core.App) error
}

// unread lists the files with something left to read, in order.
func (in *inbox) unread(hid string) ([]*core.Record, error) {
	records, err := in.app.FindAllRecords("inbox_files", dbx.HashExp{"household": hid, "status": fileWaiting})
	if err != nil {
		return nil, err
	}
	slices.SortFunc(records, func(a, b *core.Record) int { return naturalCompare(a.GetString("path"), b.GetString("path")) })
	return records, nil
}

// bookName makes a recipe's source from a file or folder name.
func bookName(path string) string {
	name := strings.TrimSuffix(filepath.Base(path), filepath.Ext(path))
	name = strings.Join(strings.Fields(strings.ReplaceAll(name, "_", " ")), " ")
	if r := []rune(name); len(r) > 50 {
		name = strings.TrimSpace(string(r[:50]))
	}
	return name
}

type pdfScan struct {
	record *core.Record
	book   *pdfBook
}

func (b *pdfScan) next() int      { return max(b.record.GetInt("next_page"), 1) }
func (b *pdfScan) source() string { return bookName(b.record.GetString("path")) }
func (b *pdfScan) left() int      { return b.book.Pages - b.next() + 1 }
func (b *pdfScan) tries() int     { return b.record.GetInt("tries") }
func (b *pdfScan) where(page int) (string, int) {
	return b.record.GetString("path"), b.next() + page - 1
}
func (b *pdfScan) taken() (out []string) { _ = b.record.UnmarshalJSONField("taken", &out); return }

func (b *pdfScan) load(ctx context.Context, count int) (bookPages, error) {
	pdf, err := b.book.slice(ctx, b.next(), count)
	return bookPages{PDF: pdf, Count: count, More: count < b.left()}, err
}

func (b *pdfScan) scans(ctx context.Context, first, last int) (pictures [][]byte, pdf []byte) {
	for p := first; p <= last; p++ {
		jpg := b.book.picture(ctx, b.next()+p-1)
		if jpg == nil {
			pictures = nil
			break
		}
		pictures = append(pictures, jpg)
	}
	// The PDF too: text laid over a picture isn't in the picture.
	pdf, _ = b.book.slice(ctx, b.next()+first-1, last-first+1)
	return pictures, pdf
}

func (b *pdfScan) advance(tx core.App, count, recipes int, taken []string) error {
	b.record.Set("recipes", b.record.GetInt("recipes")+recipes)
	b.record.Set("next_page", b.next()+count)
	b.record.Set("tries", 0)
	b.record.Set("taken", taken)
	if b.left() == 0 {
		b.record.Set("status", fileDone)
	}
	return tx.Save(b.record)
}

func (b *pdfScan) skip(tx core.App, why string) error {
	problem := b.record.GetString("problem")
	if problem != "" {
		problem += " "
	}
	if len(problem) < 800 {
		b.record.Set("problem", fmt.Sprintf("%sPage %d was skipped: %s", problem, b.next(), why))
	}
	return b.advance(tx, 1, 0, nil)
}

func (b *pdfScan) failedOnce(tx core.App) error {
	b.record.Set("tries", b.tries()+1)
	return tx.Save(b.record)
}

type pictureScan struct {
	dir     string
	records []*core.Record // those still to be read
	images  map[string][]byte
}

func (b *pictureScan) source() string {
	if d := filepath.Dir(b.records[0].GetString("path")); d != "." {
		return bookName(d + "/") // the folder is the book
	}
	return ""
}
func (b *pictureScan) left() int                    { return len(b.records) }
func (b *pictureScan) tries() int                   { return b.records[0].GetInt("tries") }
func (b *pictureScan) where(page int) (string, int) { return b.records[page-1].GetString("path"), 1 }
func (b *pictureScan) taken() (out []string) {
	_ = b.records[0].UnmarshalJSONField("taken", &out)
	return
}

// errPicture is a picture that can't be opened: only it is skipped.
type errPicture struct {
	page int
	why  string
}

func (e errPicture) Error() string { return e.why }

func (b *pictureScan) load(ctx context.Context, count int) (bookPages, error) {
	p := bookPages{Count: count, More: count < b.left()}
	keep := map[string][]byte{} // only these stay in memory
	for i, r := range b.records[:count] {
		img := b.images[r.Id]
		if img == nil {
			f, err := os.Open(filepath.Join(b.dir, filepath.FromSlash(r.GetString("path"))))
			if err != nil {
				return p, errPicture{i + 1, "This picture can't be opened."}
			}
			img, err = prepareImage(f)
			f.Close()
			if err != nil {
				return p, errPicture{i + 1, "This isn't a picture Hearth can read."}
			}
		}
		keep[r.Id] = img
		p.Images = append(p.Images, img)
	}
	b.images = keep
	return p, nil
}

func (b *pictureScan) scans(_ context.Context, first, last int) (pictures [][]byte, pdf []byte) {
	for _, r := range b.records[first-1 : last] {
		pictures = append(pictures, b.images[r.Id])
	}
	return pictures, nil
}

func (b *pictureScan) advance(tx core.App, count, recipes int, taken []string) error {
	for i, r := range b.records[:count] {
		r.Set("status", fileDone)
		r.Set("next_page", 2)
		r.Set("tries", 0)
		if i == 0 {
			r.Set("recipes", recipes)
		}
		if err := tx.Save(r); err != nil {
			return err
		}
	}
	if count < len(b.records) {
		b.records[count].Set("taken", taken)
		if err := tx.Save(b.records[count]); err != nil {
			return err
		}
	}
	b.records = b.records[count:]
	return nil
}

func (b *pictureScan) skip(tx core.App, why string) error { return b.drop(tx, 1, why) }

func (b *pictureScan) drop(tx core.App, page int, why string) error {
	r := b.records[page-1]
	r.Set("status", fileFailed)
	r.Set("problem", why)
	b.records = slices.Delete(slices.Clone(b.records), page-1, page)
	return tx.Save(r)
}

func (b *pictureScan) failedOnce(tx core.App) error {
	b.records[0].Set("tries", b.tries()+1)
	return tx.Save(b.records[0])
}

// start reads the inbox in the background; false when that's going on already.
func (in *inbox) start() bool {
	in.mu.Lock()
	defer in.mu.Unlock()
	if in.running {
		return false
	}
	in.running, in.problem = true, ""
	go func() {
		defer func() {
			if r := recover(); r != nil {
				in.app.Logger().Error("recipe inbox: stopped", "error", r)
				in.finished("Something went wrong while reading. Hearth tries again tonight.")
			}
		}()
		ctx, cancel := context.WithTimeout(context.Background(), 4*time.Hour)
		defer cancel()
		in.finished(in.run(ctx))
	}()
	return true
}

func (in *inbox) finished(problem string) {
	in.mu.Lock()
	defer in.mu.Unlock()
	in.running, in.problem = false, problem
}

// run reads what's new, up to the night's limit. It returns why it stopped early, or "".
func (in *inbox) run(ctx context.Context) string {
	dir, _ := in.folder()
	hid := in.owner()
	scanner, _ := in.settings.scannerFor(in.app)
	if dir == "" || hid == "" || scanner == nil {
		return "" // the page says what's missing
	}
	if inboxFolderProblem(dir) != "" {
		return ""
	}
	before, err := listInbox(dir)
	if err != nil {
		return "The folder couldn't be read."
	}
	if len(before) > 0 {
		time.Sleep(in.settle)
	}
	files, err := listInbox(dir)
	if err != nil {
		return "The folder couldn't be read."
	}
	// Files still being copied in wait for the next time.
	files = slices.DeleteFunc(files, func(f inboxFile) bool { return !slices.Contains(before, f) })
	if err := in.takeStock(hid, dir, files); err != nil {
		in.app.Logger().Error("recipe inbox: taking stock failed", "error", err)
		return "Something went wrong while looking through the folder."
	}
	waiting, err := in.unread(hid)
	if err != nil {
		return "Something went wrong while looking through the folder."
	}

	r := &reading{in: in, hid: hid, scanner: scanner, budget: in.limit()}
	recipes, _ := in.app.FindAllRecords("recipes", dbxHousehold(hid))
	r.tags = KnownTags(recipes)
	stopped := r.all(ctx, dir, waiting)
	if r.found > 0 {
		title := "1 recipe to check"
		if r.found > 1 {
			title = fmt.Sprintf("%d recipes to check", r.found)
		}
		notify(in.app, hid, title, "Read from your scans. They're waiting under Recipes in Hearth.", "book")
	}
	if stopped != nil {
		in.app.Logger().Warn("recipe inbox: stopped early", "error", stopped)
		var u userError
		if errors.As(stopped, &u) {
			return string(u)
		}
		return "The pages couldn't be read right now. Hearth tries again tonight."
	}
	return ""
}

// reading is one night's work.
type reading struct {
	in      *inbox
	hid     string
	scanner recognizer
	tags    []string
	budget  int // pages left for tonight
	found   int
}

// all reads one book after the other, until everything is read, the night's
// pages are used up (nil), or the service can't go on (an error).
func (r *reading) all(ctx context.Context, dir string, waiting []*core.Record) error {
	done := map[string]bool{} // folders of pictures
	for _, record := range waiting {
		if r.budget <= 0 {
			return nil
		}
		path := record.GetString("path")
		if extension(path) != ".pdf" {
			folder := filepath.Dir(path)
			if done[folder] {
				continue
			}
			done[folder] = true
			pictures := &pictureScan{dir: dir}
			for _, x := range waiting {
				if p := x.GetString("path"); extension(p) != ".pdf" && filepath.Dir(p) == folder {
					pictures.records = append(pictures.records, x)
				}
			}
			if err := r.book(ctx, pictures); err != nil {
				return err
			}
			continue
		}
		pdf, err := openPDF(ctx, filepath.Join(dir, filepath.FromSlash(path)))
		if err != nil {
			var u userError
			if errors.As(err, &u) {
				record.Set("status", fileFailed)
				record.Set("problem", string(u))
				if err := r.in.app.Save(record); err != nil {
					return err
				}
			}
			continue
		}
		record.Set("pages", pdf.Pages)
		if err := r.book(ctx, &pdfScan{record: record, book: pdf}); err != nil {
			return err
		}
	}
	return nil
}

func (r *reading) book(ctx context.Context, b scannedBook) error {
	app := r.in.app
	size := pagesPerRead
	for b.left() > 0 {
		count := min(size, b.left())
		// A short last bite could cut a recipe in two: leave it for tomorrow,
		// unless the limit is so low that there's never more.
		if r.budget < count {
			if r.budget < r.in.limit() {
				return nil
			}
			count = r.budget
		}
		if b.tries() > 0 {
			count = 1 // it failed before: find the page that's to blame
		}
		pages, err := b.load(ctx, count)
		var bad errPicture
		if errors.As(err, &bad) {
			if err := b.(*pictureScan).drop(app, bad.page, bad.why); err != nil {
				return err
			}
			continue
		}
		if err == nil && pages.size() > maxPagesBytes {
			err = userError("It's too large.")
		}
		var found []PageRecipe
		if err == nil {
			r.budget -= count
			found, err = r.ask(ctx, pages)
		}
		if err != nil {
			var service serviceError
			if errors.As(err, &service) || errors.Is(err, errUnreachable) || ctx.Err() != nil {
				return err // the next page would fail too
			}
			var u userError
			switch {
			case errors.As(err, &u) && count > 1:
				size = max(count/2, 1) // fewer pages at once, down to the one that's to blame
			case errors.As(err, &u):
				if err := b.skip(app, string(u)); err != nil {
					return err
				}
				size = pagesPerRead
			case b.tries()+1 >= maxPageTries:
				app.Logger().Warn("recipe inbox: page skipped", "error", err)
				if err := b.skip(app, "It couldn't be read."); err != nil {
					return err
				}
			default:
				app.Logger().Warn("recipe inbox: pages not read", "error", err)
				return b.failedOnce(app) // another night; other books go on
			}
			if r.budget <= 0 {
				return nil
			}
			continue
		}
		if err := r.keep(ctx, b, pages, found); err != nil {
			return err
		}
		// After pages that were too much, stay with fewer, but enough for a recipe over two.
		if size < pagesPerRead/2 {
			size = min(size*2, pagesPerRead/2)
		}
	}
	return nil
}

func (r *reading) ask(ctx context.Context, pages bookPages) ([]PageRecipe, error) {
	ctx, cancel := context.WithTimeout(ctx, 8*time.Minute)
	defer cancel()
	return r.scanner.ReadPages(ctx, pages, r.tags)
}

// keep makes drafts of the recipes found, and moves on in the book.
func (r *reading) keep(ctx context.Context, b scannedBook, pages bookPages, found []PageRecipe) error {
	done := pages.Count
	good := found[:0:0]
	for _, x := range found {
		x.Title = strings.TrimSpace(x.Title)
		if x.Title == "" || (len(x.Ingredients) == 0 && len(x.Steps) == 0) {
			continue
		}
		x.FirstPage = min(max(x.FirstPage, 1), pages.Count)
		x.LastPage = min(max(x.LastPage, x.FirstPage), pages.Count)
		good = append(good, x)
	}
	// A recipe cut off at the end is read again, whole, with the next pages.
	if n := len(good); n > 0 && pages.More && good[n-1].Continues && good[n-1].FirstPage > 1 {
		done = good[n-1].FirstPage - 1
		good = good[:n-1]
	}
	taken := b.taken()
	var again []string // on the page that's read again
	source := b.source()
	return r.in.app.RunInTransaction(func(tx core.App) error {
		col, err := tx.FindCollectionByNameOrId("recipe_drafts")
		if err != nil {
			return err
		}
		made := 0
		for _, x := range good {
			if x.LastPage > done {
				again = append(again, Key(x.Title))
			}
			if x.FirstPage == 1 && slices.Contains(taken, Key(x.Title)) {
				continue
			}
			d := core.NewRecord(col)
			d.Set("household", r.hid)
			d.Set("title", cut(x.Title, 300))
			d.Set("description", cut(x.Description, 5000))
			d.Set("servings", cut(x.Servings, 100))
			d.Set("ingredients", x.Ingredients)
			d.Set("steps", x.Steps)
			d.Set("tags", normalizeTags(x.Tags))
			d.Set("source", source)
			file, page := b.where(x.FirstPage)
			d.Set("file", file)
			d.Set("page", page)
			d.Set("last_page", page+x.LastPage-x.FirstPage)
			pictures, pdf := b.scans(ctx, x.FirstPage, x.LastPage)
			var files []*filesystem.File
			for i, jpg := range pictures {
				f, err := filesystem.NewFileFromBytes(jpg, fmt.Sprintf("page%d.jpg", i+1))
				if err != nil {
					return err
				}
				files = append(files, f)
			}
			d.Set("pictures", files)
			if pdf != nil {
				f, err := filesystem.NewFileFromBytes(pdf, "pages.pdf")
				if err != nil {
					return err
				}
				d.Set("pdf", f)
			}
			if err := tx.Save(d); err != nil {
				return err
			}
			made++
		}
		if err := b.advance(tx, done, made, again); err != nil {
			return err
		}
		r.found += made
		return nil
	})
}

func cut(s string, n int) string {
	if r := []rune(s); len(r) > n {
		return string(r[:n])
	}
	return s
}

// ---- Routes ----

func (in *inbox) register(auth *router.RouterGroup[*core.RequestEvent]) {
	auth.GET("/inbox", in.status)
	auth.POST("/inbox/read", in.readNow)
	auth.POST("/inbox/{id}/again", in.again)
}

// InboxStatus is what the drafts page says about the folder.
type InboxStatus struct {
	// Mine: this household has the inbox (the first one on the server); false says nothing more.
	Mine     bool   `json:"mine"`
	Folder   string `json:"folder"` // "" when none is set up
	Problem  string `json:"problem"`
	ScanWith string `json:"scanWith"` // "" without an AI key
	Reading  bool   `json:"reading"`
	Waiting  int    `json:"waiting"` // files with something still to read
	PerNight int    `json:"perNight"`
}

func (in *inbox) status(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	if hid != in.owner() {
		return e.JSON(http.StatusOK, InboxStatus{})
	}
	dir, name := in.folder()
	_, service := in.settings.scannerFor(e.App)
	s := InboxStatus{Mine: true, Folder: name, PerNight: in.limit(),
		ScanWith: map[string]string{scanClaude: "Claude", scanGemini: "Gemini"}[service]}
	in.mu.Lock()
	s.Reading, s.Problem = in.running, in.problem
	in.mu.Unlock()
	if dir == "" {
		return e.JSON(http.StatusOK, s)
	}
	if p := inboxFolderProblem(dir); p != "" {
		s.Problem = p
		return e.JSON(http.StatusOK, s)
	}
	files, _ := listInbox(dir)
	records, _ := e.App.FindAllRecords("inbox_files", dbx.HashExp{"household": hid})
	read := map[string]*core.Record{}
	for _, r := range records {
		read[r.GetString("path")] = r
	}
	for _, f := range files {
		r := read[f.path]
		if r == nil || !sameFile(r, f) || r.GetString("status") == fileWaiting || r.GetString("status") == fileGone {
			s.Waiting++
		}
	}
	return e.JSON(http.StatusOK, s)
}

func (in *inbox) mine(e *core.RequestEvent) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	if hid != in.owner() {
		return e.ForbiddenError("The recipe inbox belongs to another household on this server.", nil)
	}
	return nil
}

// readNow reads without waiting for the night (up to the same number of pages).
func (in *inbox) readNow(e *core.RequestEvent) error {
	if err := in.mine(e); err != nil {
		return err
	}
	dir, _ := in.folder()
	if dir == "" {
		return e.BadRequestError("There's no recipe inbox folder yet. Set one on the admin page.", nil)
	}
	if p := inboxFolderProblem(dir); p != "" {
		return e.BadRequestError(p, nil)
	}
	if s, _ := in.settings.scannerFor(e.App); s == nil {
		return e.Error(http.StatusServiceUnavailable, "Recipe scanning isn't set up on this server. Add an Anthropic or Gemini API key on the admin page.", nil)
	}
	in.start()
	return e.NoContent(http.StatusNoContent)
}

// again gives a file that couldn't be read another try, from where it stopped.
func (in *inbox) again(e *core.RequestEvent) error {
	if err := in.mine(e); err != nil {
		return err
	}
	r, err := e.App.FindRecordById("inbox_files", e.Request.PathValue("id"))
	if err != nil || r.GetString("household") != e.Auth.GetString("household") || r.GetString("status") != fileFailed {
		return e.NotFoundError("That file isn't waiting for another try.", nil)
	}
	r.Set("status", fileWaiting)
	r.Set("problem", "")
	r.Set("tries", 0)
	if err := e.App.Save(r); err != nil {
		return e.InternalServerError("Couldn't try that again.", err)
	}
	return e.NoContent(http.StatusNoContent)
}
