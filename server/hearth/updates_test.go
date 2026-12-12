package hearth

import (
	"io"
	"net/http"
	"net/http/httptest"
	"testing"
)

func TestNewer(t *testing.T) {
	for _, c := range []struct {
		a, b string
		want bool
	}{
		{"1.3.0", "1.2.9", true}, {"1.10.0", "1.9.0", true}, {"1.3.0-0045", "1.3.0-0044", true},
		{"1.3.0", "1.3.0", false}, {"1.2.0", "1.3.0", false}, {"v1.3.1", "1.3.0-0099", true},
		{"rubbish", "1.0.0", false}, {"1.3.0", "", false},
	} {
		if got := newer(c.a, c.b); got != c.want {
			t.Errorf("newer(%q, %q) = %v", c.a, c.b, got)
		}
	}
}

const manifest = `{"version":"9.1.0","package":"9.1.0-0101","notes":"https://github.com/DarioRomano/Hearth/releases/tag/v9.1.0",
 "spk":"https://github.com/DarioRomano/Hearth/releases/download/v9.1.0/hearth-9.1.0.spk","spkMd5":"0123abcd","spkSize":4200,
 "apk":"https://github.com/DarioRomano/Hearth/releases/download/v9.1.0/hearth-9.1.0.apk","apkSize":2100,"apkSha256":"beef","versionCode":90100,
 "icon":"https://github.com/DarioRomano/Hearth/releases/download/v9.1.0/hearth-icon.png"}`

// useManifest makes the server read body as the newest release's manifest.
func useManifest(t *testing.T, body string) {
	t.Helper()
	gh := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) { io.WriteString(w, body) }))
	t.Cleanup(gh.Close)
	old := latest
	latest = &releases{url: gh.URL, client: gh.Client()}
	t.Cleanup(func() { latest = old })
	latest.get()
	latest.fetches.Wait()
}

func TestPackageSourceAndUpdateNotice(t *testing.T) {
	useManifest(t, manifest)
	oldVersion := Version
	Version = "1.3.0-0045"
	defer func() { Version = oldVersion }()
	srv := server(t, nil, Config{AllowSignup: true})

	// Package Center asks by POST (with its build, arch and language) or GET, without signing in.
	for _, method := range []string{"GET", "POST"} {
		anon := &client{t: t, base: srv.URL}
		code, r := anon.do(method, "/api/hearth/packages?build=72806&arch=geminilake&language=enu", nil)
		if code != 200 {
			t.Fatalf("%s: %d %v", method, code, r)
		}
		pkgs := r["packages"].([]any)
		if len(pkgs) != 1 {
			t.Fatalf("%s: %v", method, r)
		}
		p := pkgs[0].(map[string]any)
		if p["package"] != "hearth" || p["version"] != "9.1.0-0101" || p["md5"] != "0123abcd" || p["qupgrade"] != true ||
			p["link"] != "https://github.com/DarioRomano/Hearth/releases/download/v9.1.0/hearth-9.1.0.spk" {
			t.Errorf("%s: %v", method, p)
		}
	}
	// Behind DSM's web server too.
	if code, _ := (&client{t: t, base: srv.URL}).do("GET", "/hearth/api/hearth/packages", nil); code != 200 {
		t.Errorf("under /hearth: %d", code)
	}

	// The apps hear that the NAS is behind, and of the newest app.
	cfg := (&client{t: t, base: srv.URL}).must(200, "GET", "/api/hearth/config", nil)
	if cfg["version"] != "1.3.0-0045" || cfg["serverUpdate"] != "9.1.0" || cfg["latest"].(map[string]any)["versionCode"] != 90100.0 {
		t.Errorf("config %v", cfg)
	}
	Version = "9.1.0-0101"
	if cfg := (&client{t: t, base: srv.URL}).must(200, "GET", "/api/hearth/config", nil); cfg["serverUpdate"] != nil {
		t.Errorf("up to date, but %v", cfg["serverUpdate"])
	}
}

func TestManifestMustPointAtGitHub(t *testing.T) {
	useManifest(t, `{"version":"9.9.9","package":"9.9.9-1","spk":"http://evil.example/hearth.spk"}`)
	if latest.get() != nil {
		t.Error("a manifest with a link elsewhere was taken")
	}
	srv := server(t, nil, Config{AllowSignup: true})
	r := (&client{t: t, base: srv.URL}).must(200, "GET", "/api/hearth/packages", nil)
	if len(r["packages"].([]any)) != 0 {
		t.Errorf("offered %v", r)
	}
}
