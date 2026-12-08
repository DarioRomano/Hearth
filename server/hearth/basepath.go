package hearth

import (
	"net/http"
	"strings"

	"github.com/pocketbase/pocketbase/core"
)

// BasePath is where Hearth also answers when it sits behind DSM's web server
// (the Synology package registers it there as an alias), so it can be reached
// on DSM's own address, and with that through QuickConnect:
// https://<nas>:5001/hearth/ is the same as http://<nas>:8090/.
const BasePath = "/hearth"

// registerBasePath makes every route answer under BasePath too, whether or
// not the proxy in front keeps the prefix, and keeps proxies from holding
// back the live updates (server-sent events).
func registerBasePath(app core.App) {
	app.OnServe().BindFunc(func(se *core.ServeEvent) error {
		if err := se.Next(); err != nil {
			return err
		}
		if se.Server != nil {
			se.Server.Handler = withBasePath(se.Server.Handler)
		}
		return nil
	})
}

func withBasePath(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch p := r.URL.Path; {
		case p == BasePath:
			http.Redirect(w, r, BasePath+"/", http.StatusMovedPermanently)
			return
		case strings.HasPrefix(p, BasePath+"/"):
			r2 := r.Clone(r.Context())
			r2.URL.Path = strings.TrimPrefix(p, BasePath)
			if r.URL.RawPath != "" {
				r2.URL.RawPath = strings.TrimPrefix(r.URL.RawPath, BasePath)
			}
			r2.RequestURI = r2.URL.RequestURI()
			r = r2
		}
		if r.URL.Path == "/api/realtime" {
			// nginx (DSM's web server) would otherwise buffer the event stream.
			w.Header().Set("X-Accel-Buffering", "no")
		}
		next.ServeHTTP(w, r)
	})
}
