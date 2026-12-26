package hearth

import (
	"archive/zip"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
	"sync"
	"time"

	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/migrations"
	"github.com/pocketbase/pocketbase/tools/router"
)

// Backups: every night a copy of everything (database and photos) goes into
// a folder outside Hearth's own data, which DSM deletes with the package.
// The file is a PocketBase backup, so the admin page restores it.
//
// Where: backup_folder on the admin page, else HEARTH_BACKUP_DIR, else
// "Backups" in the package's shared folder. "off" turns them off.

const (
	backupHour = 3 // local time

	// What's kept: all from the last days there are any from, then one for
	// each of the weeks before.
	keepNights = 7
	keepWeeks  = 5

	backupStamp = "2006-01-02-1504"
)

// The admin page only takes backups named in lower case, with - and _.
var backupName = regexp.MustCompile(`^hearth-(\d{4}-\d{2}-\d{2}-\d{4})\.zip$`)

func init() {
	migrations.Register(func(app core.App) error {
		c, err := app.FindCollectionByNameOrId("settings")
		if err != nil {
			return err
		}
		c.Fields.Add(&core.TextField{Name: "backup_folder", Max: 1000,
			Help: "The nightly backups' folder, e.g. /volume1/backups/hearth. It must exist, and on a Synology hearth needs access to it (Shared Folder, Permissions, System internal user). Empty: Backups in the shared folder hearth. off: no backups."})
		return app.Save(c)
	}, func(app core.App) error {
		c, err := app.FindCollectionByNameOrId("settings")
		if err != nil {
			return nil
		}
		c.Fields.RemoveByName("backup_folder")
		return app.Save(c)
	}, "1767254400_hearth_backups.go")
}

// backupFolder is where backups go, "" when they're off. own: it's the one
// Hearth makes itself, in its shared folder.
func backupFolder(app core.App) (dir string, own bool) {
	if r, err := app.FindFirstRecordByFilter("settings", "id != ''"); err == nil {
		dir = strings.TrimSpace(r.GetString("backup_folder"))
	}
	if dir == "" {
		dir = strings.TrimSpace(os.Getenv("HEARTH_BACKUP_DIR"))
	}
	if strings.EqualFold(dir, "off") {
		return "", false
	}
	if dir != "" {
		return dir, false
	}
	if share := sharedFolder(); share != "" {
		return filepath.Join(share, "Backups"), true
	}
	return "", false
}

// readyBackupFolder says what's wrong with the folder, "" if nothing is.
func readyBackupFolder(app core.App, dir string, own bool) string {
	if own {
		share := filepath.Dir(dir)
		if _, err := os.Stat(share); errors.Is(err, os.ErrNotExist) {
			return "The shared folder \"hearth\" isn't there. Stop and start Hearth in Package Center to have DSM make it, or set another backup_folder on the admin page."
		}
		if err := os.Mkdir(dir, 0o777); err != nil && !errors.Is(err, os.ErrExist) {
			if p := folderProblem(share, true); p != "" {
				return p
			}
			return "Hearth can't make the folder " + dir + " (" + reason(err) + ")."
		}
	}
	if p := folderProblem(dir, true); p != "" {
		return p
	}
	if inside(dir, app.DataDir()) {
		return "The backup folder is inside Hearth's own data, which is deleted with it. Choose another folder."
	}
	return ""
}

// backupState is what's remembered between runs, in backups.json next to
// the database.
type backupState struct {
	Last   time.Time `json:"last,omitzero"` // the last good backup
	Size   int64     `json:"size,omitempty"`
	Folder string    `json:"folder,omitempty"` // where it went
	Error  string    `json:"error,omitempty"`  // why the last try failed; "" if it didn't
	Tried  time.Time `json:"tried,omitzero"`
	Where  string    `json:"where,omitempty"` // the folder tried
	Warned time.Time `json:"warned,omitzero"`
}

type backups struct {
	app  core.App
	mu   sync.Mutex // guards st and busy
	st   backupState
	busy bool // one is being made
	// make writes a backup of everything to a file; tests make it fail.
	make func(ctx context.Context, to string) error
}

func newBackups(app core.App) *backups {
	b := &backups{app: app}
	b.make = b.write
	return b
}

const backupStateFile = "backups.json"

func (b *backups) stateFile() string { return filepath.Join(b.app.DataDir(), backupStateFile) }

func (b *backups) load() {
	b.mu.Lock()
	defer b.mu.Unlock()
	b.st = backupState{}
	if raw, err := os.ReadFile(b.stateFile()); err == nil {
		_ = json.Unmarshal(raw, &b.st)
	}
}

func (b *backups) state() (backupState, bool) {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.st, b.busy
}

func (b *backups) change(f func(*backupState)) {
	b.mu.Lock()
	defer b.mu.Unlock()
	f(&b.st)
	raw, _ := json.Marshal(b.st)
	if err := os.WriteFile(b.stateFile(), raw, 0o600); err != nil {
		b.app.Logger().Warn("backups: state not saved", "error", err)
	}
}

// lastDue is the latest 03:00 up to now, local time.
func lastDue(now time.Time) time.Time {
	now = now.In(time.Local)
	d := time.Date(now.Year(), now.Month(), now.Day(), backupHour, 0, 0, 0, time.Local)
	if d.After(now) {
		d = time.Date(now.Year(), now.Month(), now.Day()-1, backupHour, 0, 0, 0, time.Local)
	}
	return d
}

// tick makes the night's backup when it's due: at 03:00, or as soon as the
// NAS is on again after that. A failed one is tried again every hour.
func (b *backups) tick(now time.Time) {
	dir, _ := backupFolder(b.app)
	// A new, empty Hearth has nothing to keep yet, and may be about to get a backup restored.
	if dir == "" || firstHousehold(b.app) == "" {
		return
	}
	st, busy := b.state()
	due := st.Last.Before(lastDue(now)) || st.Folder != dir
	justFailed := st.Error != "" && st.Where == dir && now.Sub(st.Tried) < 55*time.Minute && now.After(st.Tried)
	// The admin page may be making or restoring a backup: that isn't a failure, only later.
	if busy || !due || justFailed || b.app.Store().Has(core.StoreKeyActiveBackup) {
		return
	}
	if b.start() {
		b.run(now)
	}
}

// start claims the next run; false if a backup is being made already.
func (b *backups) start() bool {
	b.mu.Lock()
	defer b.mu.Unlock()
	if b.busy {
		return false
	}
	b.busy = true
	return true
}

// run makes a backup now (after start), and remembers and tells how it went.
func (b *backups) run(now time.Time) {
	defer func() {
		b.mu.Lock()
		b.busy = false
		b.mu.Unlock()
	}()

	dir, own := backupFolder(b.app)
	size, problem := b.backUp(now, dir, own)
	was, _ := b.state()
	if problem == "" {
		b.change(func(s *backupState) { *s = backupState{Last: now, Size: size, Folder: dir, Tried: now, Where: dir} })
		if !was.Warned.IsZero() {
			tellOwner(b.app, "Backups work again", "The latest one was just made.", "white_check_mark")
		}
		return
	}
	// Also in the package's log, for whoever looks there.
	log.Println("backup failed:", problem)
	b.app.Logger().Error("backup failed", "problem", problem)
	// Warn at once, then once a day while it keeps failing.
	warn := was.Warned.IsZero() || now.Sub(was.Warned) >= 23*time.Hour
	b.change(func(s *backupState) {
		s.Error, s.Tried, s.Where = problem, now, dir
		if warn {
			s.Warned = now
		}
	})
	if warn {
		since := "There is no backup yet."
		if !was.Last.IsZero() {
			since = "The last good one is from " + was.Last.In(time.Local).Format("2 January, 15:04") + "."
		}
		tellOwner(b.app, "The backup failed", problem+" "+since, "rotating_light")
	}
}

// backUp makes one backup in dir and clears out old ones; what went wrong,
// in plain words, or "".
func (b *backups) backUp(now time.Time, dir string, own bool) (int64, string) {
	if dir == "" {
		return 0, "Backups are off."
	}
	if p := readyBackupFolder(b.app, dir, own); p != "" {
		return 0, p
	}
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Hour)
	defer cancel()
	// Under another name until it's whole and checked, so that a file with a
	// backup's name always is one. Leftovers are from a run that was cut off.
	if old, err := filepath.Glob(filepath.Join(dir, ".hearth-*.part")); err == nil {
		for _, f := range old {
			_ = os.Remove(f)
		}
	}
	name := "hearth-" + now.In(time.Local).Format(backupStamp) + ".zip"
	part := filepath.Join(dir, "."+strings.TrimSuffix(name, ".zip")+".part")
	defer os.Remove(part)
	if err := b.make(ctx, part); err != nil {
		return 0, "The backup couldn't be made (" + reason(err) + ")."
	}
	size, err := checkBackup(part)
	if err != nil {
		return 0, "The backup was made but can't be read back (" + reason(err) + "). The disk may have a problem."
	}
	if err := os.Rename(part, filepath.Join(dir, name)); err != nil {
		return 0, "The backup couldn't be saved (" + reason(err) + ")."
	}
	clearOut(b.app, dir)
	return size, ""
}

// write has PocketBase back itself up (a consistent copy, while Hearth goes
// on working), then moves the file out of Hearth's data to the folder.
func (b *backups) write(ctx context.Context, to string) error {
	const name = "hearth-nightly.zip"
	if err := b.app.CreateBackup(ctx, name); err != nil {
		return err
	}
	fsys, err := b.app.NewBackupsFilesystem()
	if err != nil {
		return err
	}
	defer fsys.Close()
	defer func() { _ = fsys.Delete(name) }()
	in, err := fsys.GetReader(name)
	if err != nil {
		return err
	}
	defer in.Close()
	out, err := os.Create(to)
	if err != nil {
		return err
	}
	_, err = io.Copy(out, in)
	return errors.Join(err, out.Sync(), out.Close())
}

// checkBackup reads a backup back in full (each file has a checksum) and
// makes sure the database is in it. It returns the backup's size.
func checkBackup(path string) (int64, error) {
	z, err := zip.OpenReader(path)
	if err != nil {
		return 0, err
	}
	defer z.Close()
	database := false
	for _, f := range z.File {
		r, err := f.Open()
		if err != nil {
			return 0, err
		}
		n, err := io.Copy(io.Discard, r)
		r.Close()
		if err != nil {
			return 0, fmt.Errorf("%s: %w", f.Name, err)
		}
		database = database || (f.Name == "data.db" && n > 0)
	}
	if !database {
		return 0, errors.New("the database is missing from it")
	}
	info, err := os.Stat(path)
	if err != nil {
		return 0, err
	}
	return info.Size(), nil
}

// clearOut deletes the backups no longer kept. Only files named like
// Hearth's own are ever touched.
func clearOut(app core.App, dir string) {
	entries, err := os.ReadDir(dir)
	if err != nil {
		return
	}
	var names []string
	for _, e := range entries {
		if e.Type().IsRegular() {
			names = append(names, e.Name())
		}
	}
	for _, n := range outdated(names) {
		if err := os.Remove(filepath.Join(dir, n)); err != nil {
			app.Logger().Warn("backups: old one not deleted", "name", n, "error", err)
		}
	}
}

// outdated picks the backups to delete: all but those of the last days, and
// the newest of each of the weeks before those. It counts days with backups,
// so the old ones stay while no new ones are made. More than one from a day
// all stay for now: after a new install, the one to restore may be the older.
func outdated(names []string) []string {
	type file struct {
		name string
		at   time.Time
	}
	var files []file
	for _, n := range names {
		if m := backupName.FindStringSubmatch(n); m != nil {
			if at, err := time.Parse(backupStamp, m[1]); err == nil {
				files = append(files, file{n, at})
			}
		}
	}
	sort.Slice(files, func(i, j int) bool { return files[i].at.After(files[j].at) })
	nights, weeks := map[string]bool{}, map[string]bool{}
	var out []string
	for _, f := range files {
		night := f.at.Format(dayFormat)
		y, w := f.at.ISOWeek()
		week := fmt.Sprint(y, "-", w)
		switch {
		case nights[night] || len(nights) < keepNights:
			nights[night] = true
		case !weeks[week] && len(weeks) < keepWeeks:
			weeks[week] = true
		default:
			out = append(out, f.name)
		}
	}
	return out
}

// firstHousehold is the first one made on this server: the family the NAS
// belongs to, who look after it. "" before there is one.
func firstHousehold(app core.App) string {
	first, err := app.FindRecordsByFilter("households", "id != ''", "created", 1, 0)
	if err != nil || len(first) == 0 {
		return ""
	}
	return first[0].Id
}

// tellOwner sends news about the server to the household it belongs to.
// Not with the "warning" tag: that is "something ran out", which people may mute.
func tellOwner(app core.App, title, message, tags string) {
	if hid := firstHousehold(app); hid != "" {
		sendNews(app, hid, News{Title: title, Body: message, Tags: tags, Open: "household"})
	}
}

func registerBackupHooks(app core.App) *backups {
	b := newBackups(app)
	app.OnServe().BindFunc(func(se *core.ServeEvent) error {
		b.load()
		return se.Next()
	})
	// How backups went is about this install: a restored one starts afresh.
	app.OnBackupCreate().BindFunc(func(e *core.BackupEvent) error {
		e.Exclude = append(e.Exclude, backupStateFile)
		return e.Next()
	})
	// PocketBase's schedule runs in UTC; 03:00 is where the server is.
	app.Cron().MustAdd("hearthBackups", "*/5 * * * *", func() { b.tick(time.Now()) })
	return b
}

// BackupStatus is what the apps show.
type BackupStatus struct {
	// Mine: this household looks after the server; the rest is empty if not.
	Mine    bool   `json:"mine"`
	On      bool   `json:"on"`
	Running bool   `json:"running"`
	Folder  string `json:"folder,omitempty"`
	Last    string `json:"last,omitempty"` // RFC 3339
	Size    int64  `json:"size,omitempty"`
	Error   string `json:"error,omitempty"`
}

func (b *backups) status(hid string) BackupStatus {
	if hid == "" || hid != firstHousehold(b.app) {
		return BackupStatus{}
	}
	dir, own := backupFolder(b.app)
	st, busy := b.state()
	out := BackupStatus{Mine: true, On: dir != "", Running: busy, Folder: dir}
	if own {
		out.Folder = "hearth/Backups" // as it's called in File Station
	}
	if !st.Last.IsZero() {
		out.Last, out.Size = st.Last.UTC().Format(time.RFC3339), st.Size
	}
	if out.On {
		out.Error = st.Error
	}
	return out
}

func registerBackups(auth *router.RouterGroup[*core.RequestEvent], b *backups) {
	auth.GET("/backups", func(e *core.RequestEvent) error {
		return e.JSON(http.StatusOK, b.status(e.Auth.GetString("household")))
	})
	// Makes one now, in the background: ask GET /backups how it went.
	auth.POST("/backups/now", func(e *core.RequestEvent) error {
		s := b.status(e.Auth.GetString("household"))
		if !s.Mine {
			return e.ForbiddenError("Only the household this server belongs to can do that.", nil)
		}
		if !s.On {
			return e.BadRequestError("Backups are off. Choose a folder on the admin page first (Collections, settings, backup_folder).", nil)
		}
		if b.start() {
			go b.run(time.Now())
		}
		s.Running = true
		return e.JSON(http.StatusAccepted, s)
	})
}
