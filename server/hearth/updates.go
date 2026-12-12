package hearth

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"os"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/tools/router"
)

// Updates. Every release on GitHub carries hearth-release.json (see the
// release workflow): what the newest Hearth is and where its package and
// app are. From it Hearth
//   - is a package source for DSM's Package Center (/api/hearth/packages), so
//     a new version shows up there with an Update button, and
//   - tells the apps when the NAS runs an older version than there is.
// The Android app reads the same file to offer its own update.

// Version is this server's version ("1.3.0-0045"), set when it is built
// (-ldflags "-X hearth/hearth.Version=..."); "" in development.
var Version string

// DefaultReleaseURL is the newest release's manifest. GitHub sends the
// "latest" download address on to the newest release.
const DefaultReleaseURL = "https://github.com/DarioRomano/Hearth/releases/latest/download/hearth-release.json"

// Release is what hearth-release.json says.
type Release struct {
	Version string `json:"version"` // "1.3.0"
	Package string `json:"package"` // the Synology package's version: "1.3.0-0045"
	Notes   string `json:"notes"`   // the release page
	SPK     string `json:"spk"`
	SPKMD5  string `json:"spkMd5"`
	SPKSize int64  `json:"spkSize"`
	APK     string `json:"apk"`
	APKSize int64  `json:"apkSize"`
	APKSHA  string `json:"apkSha256"`
	Code    int    `json:"versionCode"` // the Android app's versionCode
	Icon    string `json:"icon"`
}

// releases fetches the manifest now and then and keeps the last good one.
type releases struct {
	url     string
	client  *http.Client
	mu      sync.Mutex
	last    *Release
	at      time.Time // when last was fetched
	tried   time.Time // when GitHub was last asked
	fetches sync.WaitGroup
}

var latest = &releases{url: DefaultReleaseURL, client: &http.Client{Timeout: 20 * time.Second}}

// get returns what is known about the newest release right away (nil before
// GitHub first answered); when that is over half an hour old it asks GitHub
// again in the background, at most every five minutes. Nobody waits for GitHub.
func (r *releases) get() *Release {
	r.mu.Lock()
	defer r.mu.Unlock()
	if (r.last == nil || time.Since(r.at) > 30*time.Minute) && time.Since(r.tried) > 5*time.Minute {
		r.tried = time.Now()
		r.fetches.Add(1)
		go func() {
			defer r.fetches.Done()
			ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
			defer cancel()
			if rel, err := r.fetch(ctx); err == nil {
				r.mu.Lock()
				r.last, r.at = rel, time.Now()
				r.mu.Unlock()
			}
		}()
	}
	return r.last
}

func (r *releases) fetch(ctx context.Context) (*Release, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, r.url, nil)
	if err != nil {
		return nil, err
	}
	resp, err := r.client.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("release manifest: %d", resp.StatusCode)
	}
	var rel Release
	if err := json.NewDecoder(io.LimitReader(resp.Body, 1<<20)).Decode(&rel); err != nil {
		return nil, err
	}
	// Links must lead to GitHub over https, whatever the file says.
	for _, u := range []string{rel.SPK, rel.APK} {
		if u != "" && !strings.HasPrefix(u, "https://github.com/") {
			return nil, fmt.Errorf("release manifest: unexpected link %q", u)
		}
	}
	if parseVersion(rel.Version) == nil {
		return nil, fmt.Errorf("release manifest: version %q", rel.Version)
	}
	return &rel, nil
}

// parseVersion reads "1.3.0" or "1.3.0-0045" into numbers; nil if it isn't one.
func parseVersion(v string) []int {
	v = strings.TrimPrefix(strings.TrimSpace(v), "v")
	if v == "" {
		return nil
	}
	var out []int
	for _, part := range strings.FieldsFunc(v, func(r rune) bool { return r == '.' || r == '-' }) {
		n, err := strconv.Atoi(part)
		if err != nil {
			return nil
		}
		out = append(out, n)
	}
	return out
}

// newer reports whether version a is newer than b (missing parts count as 0).
func newer(a, b string) bool {
	x, y := parseVersion(a), parseVersion(b)
	if x == nil || y == nil {
		return false
	}
	for i := 0; i < max(len(x), len(y)); i++ {
		var p, q int
		if i < len(x) {
			p = x[i]
		}
		if i < len(y) {
			q = y[i]
		}
		if p != q {
			return p > q
		}
	}
	return false
}

// updateInfo is what /api/hearth/config says about versions.
func updateInfo() map[string]any {
	out := map[string]any{"version": Version}
	rel := latest.get()
	if rel == nil {
		return out
	}
	out["latest"] = map[string]any{
		"version": rel.Version, "notes": rel.Notes,
		"apk": rel.APK, "apkSize": rel.APKSize, "apkSha256": rel.APKSHA, "versionCode": rel.Code,
	}
	// The NAS is behind when the newest package is newer than this one.
	if Version != "" && newer(rel.Package, Version) && newer(rel.Version, strings.SplitN(Version, "-", 2)[0]) {
		out["serverUpdate"] = rel.Version
	}
	return out
}

// registerUpdates adds the package source: DSM's Package Center asks it, by
// GET or POST, which packages it offers (the format SynoCommunity's spkrepo
// serves). It needs no sign-in, like any package source, and says nothing
// but what the public release page says.
func registerUpdates(g *router.RouterGroup[*core.RequestEvent]) {
	if u := strings.TrimSpace(os.Getenv("HEARTH_RELEASE_URL")); u != "" {
		latest.url = u
	}
	source := func(e *core.RequestEvent) error {
		packages := []map[string]any{}
		if rel := latest.get(); rel != nil && rel.SPK != "" && rel.Package != "" {
			entry := map[string]any{
				"package": "hearth", "version": rel.Package, "dname": "Hearth",
				"desc": "Shopping lists, recipes, meal planning and notes for your household.",
				"link": rel.SPK, "md5": rel.SPKMD5, "size": rel.SPKSize,
				"qinst":    false, // the first install asks for the admin account
				"qupgrade": true, "qstart": true, "startable": "yes",
				"deppkgs": "WebStation", "maintainer": "Hearth", "changelog": "See " + rel.Notes,
				"thumbnail": []string{}, "snapshot": []string{},
				"beta": false,
			}
			if rel.Icon != "" {
				entry["thumbnail"] = []string{rel.Icon}
				entry["thumbnail_retina"] = []string{rel.Icon, rel.Icon}
			}
			packages = append(packages, entry)
		}
		return e.JSON(http.StatusOK, map[string]any{"packages": packages, "keyrings": []string{}})
	}
	g.GET("/packages", source)
	g.POST("/packages", source)
}
