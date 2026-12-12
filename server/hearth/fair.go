package hearth

import (
	"time"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/migrations"
)

// Points stay fair: ticking the same item off, unticking it and ticking it
// again, or flagging and restocking the same thing over and over, earns its
// points once a day, not every time. Each award notes what it was for in
// "ref" (hidden: the log shows only its label).
const sameThingAgainAfter = 18 * time.Hour

func init() {
	migrations.Register(func(app core.App) error {
		activity, err := app.FindCollectionByNameOrId("activity")
		if err != nil {
			return err
		}
		activity.Fields.Add(&core.TextField{Name: "ref", Hidden: true, Max: 100})
		activity.AddIndex("idx_activity_ref", false, "household, user, kind, ref", "")
		return app.Save(activity)
	}, func(app core.App) error {
		activity, err := app.FindCollectionByNameOrId("activity")
		if err != nil {
			return err
		}
		activity.RemoveIndex("idx_activity_ref")
		activity.Fields.RemoveByName("ref")
		return app.Save(activity)
	}, "1766217600_hearth_fair.go")
}

// awardOnce awards points for something (ref: what it was, e.g. "item:<id>")
// unless the same person already got points of this kind for it lately.
func awardOnce(app core.App, household, user, kind string, points int, label, ref string) {
	since := time.Now().UTC().Add(-sameThingAgainAfter).Format("2006-01-02 15:04:05.000Z")
	if _, err := app.FindFirstRecordByFilter("activity",
		"household = {:h} && user = {:u} && kind = {:k} && ref = {:r} && created >= {:since}",
		dbx.Params{"h": household, "u": user, "k": kind, "r": ref, "since": since}); err == nil {
		return
	}
	saveAward(app, household, user, kind, points, label, ref)
}
