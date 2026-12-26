package hearth

import (
	"archive/zip"
	"context"
	"errors"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"syscall"
	"testing"
	"time"

	"github.com/pocketbase/pocketbase/core"
)

func setBackupFolder(t *testing.T, app core.App, dir string) {
	t.Helper()
	r, err := app.FindFirstRecordByFilter("settings", "id != ''")
	if err != nil {
		t.Fatal(err)
	}
	r.Set("backup_folder", dir)
	if err := app.Save(r); err != nil {
		t.Fatal(err)
	}
}

func backupFiles(t *testing.T, dir string) []string {
	t.Helper()
	entries, err := os.ReadDir(dir)
	if err != nil {
		t.Fatal(err)
	}
	var out []string
	for _, e := range entries {
		out = append(out, e.Name())
	}
	return out
}

// caughtNews catches what's sent to phones.
func caughtNews(t *testing.T, app core.App) chan string {
	t.Helper()
	got := make(chan string, 20)
	srv := httptest.NewServer(http.HandlerFunc(func(_ http.ResponseWriter, r *http.Request) {
		body, _ := io.ReadAll(r.Body)
		got <- r.URL.Query().Get("title") + " | " + string(body)
	}))
	t.Cleanup(srv.Close)
	r, _ := app.FindFirstRecordByFilter("settings", "id != ''")
	r.Set("ntfy_url", srv.URL+"/topic")
	if err := app.Save(r); err != nil {
		t.Fatal(err)
	}
	return got
}

func nextNews(t *testing.T, got chan string) string {
	t.Helper()
	select {
	case s := <-got:
		return s
	case <-time.After(5 * time.Second):
		t.Fatal("no message was sent")
		return ""
	}
}

func noNews(t *testing.T, got chan string) {
	t.Helper()
	select {
	case s := <-got:
		t.Fatalf("unexpected message: %s", s)
	case <-time.After(150 * time.Millisecond):
	}
}

func TestNightlyBackup(t *testing.T) {
	app, srv := serverWithApp(t, func(scanKey) recognizer { return nil }, Config{AllowSignup: true})
	newHome(t, srv, "Ada", "Home")
	dir := t.TempDir()
	setBackupFolder(t, app, dir)
	b := newBackups(app)

	night := time.Date(2026, 12, 26, 3, 0, 0, 0, time.Local)
	b.tick(night)
	if got := backupFiles(t, dir); len(got) != 1 || got[0] != "hearth-2026-12-26-0300.zip" {
		t.Fatalf("files: %v", got)
	}
	z, err := zip.OpenReader(filepath.Join(dir, "hearth-2026-12-26-0300.zip"))
	if err != nil {
		t.Fatal(err)
	}
	defer z.Close()
	if _, err := z.Open("data.db"); err != nil {
		t.Error("the database isn't in the backup")
	}
	if _, err := z.Open(backupStateFile); err == nil {
		t.Error("the backups' own state is in the backup")
	}
	if left := backupFiles(t, filepath.Join(app.DataDir(), "backups")); len(left) != 0 {
		for _, f := range left {
			if strings.HasSuffix(f, ".zip") {
				t.Errorf("left behind in Hearth's data: %v", left)
			}
		}
	}
	// Once a night.
	b.tick(night.Add(5 * time.Minute))
	b.tick(night.Add(23 * time.Hour))
	if got := backupFiles(t, dir); len(got) != 1 {
		t.Fatalf("files: %v", got)
	}
	// Off at 03:00: made when it's on again. Remembered across a restart.
	b = newBackups(app)
	b.load()
	b.tick(night.Add(20 * time.Hour))
	if got := backupFiles(t, dir); len(got) != 1 {
		t.Fatalf("files after a restart: %v", got)
	}
	b.tick(night.Add(30 * time.Hour))
	if got := backupFiles(t, dir); len(got) != 2 {
		t.Fatalf("files after the NAS was off: %v", got)
	}
	// Another folder gets one right away.
	other := t.TempDir()
	setBackupFolder(t, app, other)
	b.tick(night.Add(31 * time.Hour))
	if got := backupFiles(t, other); len(got) != 1 {
		t.Fatalf("files in the new folder: %v", got)
	}
	setBackupFolder(t, app, "off")
	b.tick(night.Add(80 * time.Hour))
	if got := backupFiles(t, other); len(got) != 1 {
		t.Fatalf("made one while off: %v", got)
	}
}

func TestBackupFailureWarns(t *testing.T) {
	app, srv := serverWithApp(t, func(scanKey) recognizer { return nil }, Config{AllowSignup: true})
	ada := newHome(t, srv, "Ada", "Home")
	brother := newHome(t, srv, "Ben", "Elsewhere")
	got := caughtNews(t, app)
	dir := t.TempDir()
	setBackupFolder(t, app, dir)
	b := newBackups(app)
	night := time.Date(2026, 12, 26, 3, 0, 0, 0, time.Local)
	b.tick(night)
	noNews(t, got)

	good := b.make
	b.make = func(context.Context, string) error {
		return &os.PathError{Op: "write", Path: "/secret", Err: syscall.ENOSPC}
	}
	night = night.AddDate(0, 0, 1)
	b.tick(night)
	if m := nextNews(t, got); !strings.Contains(m, "Home: The backup failed") || !strings.Contains(m, "no space left on device") || !strings.Contains(m, "26 December, 03:00") {
		t.Errorf("message: %s", m)
	}
	if f := backupFiles(t, dir); len(f) != 1 {
		t.Errorf("files after a failure: %v", f)
	}
	// Tried again each hour, but said once a day.
	b.tick(night.Add(time.Hour))
	noNews(t, got)
	b.tick(night.Add(24 * time.Hour))
	nextNews(t, got)
	b.make = good
	b.tick(night.Add(24*time.Hour + 5*time.Minute)) // too soon after the last try
	if st, _ := b.state(); st.Error == "" {
		t.Error("tried again right away")
	}
	b.tick(night.Add(25 * time.Hour))
	if m := nextNews(t, got); !strings.Contains(m, "work again") {
		t.Errorf("message: %s", m)
	}

	// A backup that can't be read back is a failure, and leaves nothing.
	b.make = func(_ context.Context, to string) error { return os.WriteFile(to, []byte("PK broken"), 0o600) }
	before := len(backupFiles(t, dir))
	b.tick(night.Add(48 * time.Hour))
	if m := nextNews(t, got); !strings.Contains(m, "can't be read back") {
		t.Errorf("message: %s", m)
	}
	if n := len(backupFiles(t, dir)); n != before {
		t.Errorf("a broken backup was kept: %v", backupFiles(t, dir))
	}

	// Only the household the server belongs to hears about it.
	if s := brother.must(200, "GET", "/api/hearth/backups", nil); s["mine"] != false || s["folder"] != nil {
		t.Errorf("another household sees: %v", s)
	}
	brother.must(403, "POST", "/api/hearth/backups/now", nil)
	if s := ada.must(200, "GET", "/api/hearth/backups", nil); s["mine"] != true || s["on"] != true || s["folder"] != dir {
		t.Errorf("status: %v", s)
	}
}

func TestBackUpNow(t *testing.T) {
	app, srv := serverWithApp(t, func(scanKey) recognizer { return nil }, Config{AllowSignup: true})
	ada := newHome(t, srv, "Ada", "Home")
	ada.must(400, "POST", "/api/hearth/backups/now", nil) // off without a folder
	wait := func() map[string]any {
		for range 100 {
			if s := ada.must(200, "GET", "/api/hearth/backups", nil); s["running"] == false {
				return s
			}
			time.Sleep(50 * time.Millisecond)
		}
		t.Fatal("still running")
		return nil
	}
	dir := t.TempDir()
	setBackupFolder(t, app, dir)
	if s := ada.must(202, "POST", "/api/hearth/backups/now", nil); s["running"] != true {
		t.Errorf("answer: %v", s)
	}
	if s := wait(); s["last"] == nil || s["error"] != nil || s["size"].(float64) <= 0 {
		t.Errorf("status: %v", s)
	}
	for folder, says := range map[string]string{
		"backups":                          "full path",
		filepath.Join(dir, "nothing-here"): "no folder",
		app.DataDir():                      "inside Hearth's own data",
	} {
		setBackupFolder(t, app, folder)
		ada.must(202, "POST", "/api/hearth/backups/now", nil)
		if s := wait(); s["error"] == nil || !strings.Contains(s["error"].(string), says) {
			t.Errorf("%s: %v", folder, s["error"])
		}
	}
}

func TestSharedFolderBackups(t *testing.T) {
	app, srv := serverWithApp(t, func(scanKey) recognizer { return nil }, Config{AllowSignup: true})
	share := filepath.Join(t.TempDir(), "hearth")
	t.Setenv("HEARTH_SHARE", share)
	b := newBackups(app)
	b.tick(time.Now())
	if st, _ := b.state(); st.Error != "" {
		t.Errorf("tried with nothing to back up: %q", st.Error)
	}
	newHome(t, srv, "Ada", "Home")
	b.tick(time.Now())
	if st, _ := b.state(); !strings.Contains(st.Error, "shared folder \"hearth\" isn't there") {
		t.Errorf("without the shared folder: %q", st.Error)
	}
	if err := os.Mkdir(share, 0o755); err != nil {
		t.Fatal(err)
	}
	b.tick(time.Now().Add(time.Hour))
	if got := backupFiles(t, filepath.Join(share, "Backups")); len(got) != 1 {
		t.Errorf("files: %v", got)
	}
}

func TestFolderProblem(t *testing.T) {
	dir := t.TempDir()
	if p := folderProblem(dir, true); p != "" {
		t.Errorf("a good folder: %s", p)
	}
	if left := backupFiles(t, dir); len(left) != 0 {
		t.Errorf("left behind: %v", left)
	}
	t.Setenv("HEARTH_SHARE", "/x")
	if p := notAllowed("write to", "/volume1/b", true); !strings.Contains(p, "System internal user") || !strings.Contains(p, "Read/Write") {
		t.Error(p)
	}
	if os.Getuid() != 0 { // root may write anywhere
		if err := os.Chmod(dir, 0o500); err != nil {
			t.Fatal(err)
		}
		if p := folderProblem(dir, true); !strings.Contains(p, "isn't allowed to write") {
			t.Errorf("no permission: %s", p)
		}
		if p := folderProblem(dir, false); p != "" {
			t.Errorf("reading is allowed: %s", p)
		}
	}
	if r := reason(errors.New("plain")); r != "plain" {
		t.Error(r)
	}
}

func TestOutdated(t *testing.T) {
	// A year of nights, cleared out each night as Hearth does.
	var kept []string
	day := time.Date(2026, 1, 1, 3, 0, 0, 0, time.UTC)
	for i := range 365 {
		kept = append(kept, "hearth-"+day.AddDate(0, 0, i).Format(backupStamp)+".zip")
		gone := map[string]bool{}
		for _, n := range outdated(kept) {
			gone[n] = true
		}
		var left []string
		for _, n := range kept {
			if !gone[n] {
				left = append(left, n)
			}
		}
		kept = left
	}
	if len(kept) != keepNights+keepWeeks {
		t.Fatalf("kept %v", kept)
	}
	oldest, _ := time.Parse(backupStamp, backupName.FindStringSubmatch(kept[0])[1])
	if age := day.AddDate(0, 0, 364).Sub(oldest).Hours() / 24; age < 26 || age > 40 {
		t.Errorf("the oldest is %v days old: %v", age, kept)
	}
	// More than one on a recent day all stay (an older one may be the one to
	// restore after a new install); later only the newest does. Other files
	// are never touched.
	names := []string{"hearth-2026-12-01-0300.zip", "hearth-2026-12-01-1200.zip", "holiday.zip", "hearth-old.zip", "hearth-2026-12-01-0300.zip.bak"}
	if got := outdated(names); len(got) != 0 {
		t.Errorf("deletes %v", got)
	}
	for d := range 7 {
		names = append(names, "hearth-"+time.Date(2026, 12, 20+d, 3, 0, 0, 0, time.UTC).Format(backupStamp)+".zip")
	}
	if got := outdated(names); len(got) != 1 || got[0] != "hearth-2026-12-01-0300.zip" {
		t.Errorf("deletes %v", got)
	}
}

func TestLastDue(t *testing.T) {
	at := func(d, h int) time.Time { return time.Date(2026, 12, d, h, 30, 0, 0, time.Local) }
	if d := lastDue(at(26, 2)); d.Day() != 25 || d.Hour() != 3 {
		t.Error(d)
	}
	if d := lastDue(at(26, 4)); d.Day() != 26 || d.Hour() != 3 {
		t.Error(d)
	}
}

// newHome signs someone up and starts a household for them.
func newHome(t *testing.T, srv *httptest.Server, name, home string) *client {
	t.Helper()
	c := signUp(t, srv.URL, name)
	c.must(200, "POST", "/api/hearth/household", map[string]any{"name": home})
	return c
}
