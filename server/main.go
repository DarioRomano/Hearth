// Hearth server: PocketBase (SQLite, auth, realtime) plus Hearth's routes,
// serving the web app from the same port.
package main

import (
	"embed"
	"io/fs"
	"log"
	"os"
	_ "time/tzdata" // time zones, also where the system has none (the container)

	"github.com/pocketbase/pocketbase"
	"github.com/pocketbase/pocketbase/apis"
	"github.com/pocketbase/pocketbase/core"
	"hearth/hearth"
)

// The web app's production build (web/dist), copied here before `go build`.
//
//go:embed all:webdist
var webdist embed.FS

func main() {
	// Never dev mode (SQL logging), even when the binary runs from a temp folder.
	app := pocketbase.NewWithConfig(pocketbase.Config{DefaultDev: false})
	hearth.Register(app, hearth.ConfigFromEnv())

	app.OnServe().BindFunc(func(se *core.ServeEvent) error {
		site, err := fs.Sub(webdist, "webdist")
		if err != nil {
			return err
		}
		if _, err := fs.Stat(site, "index.html"); err != nil {
			log.Println("web app not bundled; build it with `npm run build` in web/ (see README)")
		}
		se.Router.GET("/{path...}", apis.Static(site, true))
		return se.Next()
	})

	if err := app.Start(); err != nil {
		log.Println(err)
		os.Exit(1)
	}
}
