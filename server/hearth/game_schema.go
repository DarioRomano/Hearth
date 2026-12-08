package hearth

import (
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/migrations"
	"github.com/pocketbase/pocketbase/tools/types"
)

// The game: everything people do is written to "activity" by the server
// (never by clients), and points, quests, achievements and the cats' moods
// are worked out from it (game.go). Users also get a theme and a switch for
// the wandering cats, and households a token for a TV dashboard (PiDash).
func init() {
	migrations.Register(func(app core.App) error {
		households, err := app.FindCollectionByNameOrId("households")
		if err != nil {
			return err
		}
		users, err := app.FindCollectionByNameOrId("users")
		if err != nil {
			return err
		}

		activity := core.NewBaseCollection("activity")
		activity.Fields.Add(
			&core.RelationField{Name: "household", CollectionId: households.Id, MaxSelect: 1, Required: true, CascadeDelete: true},
			// Empty for things done on the TV.
			&core.RelationField{Name: "user", CollectionId: users.Id, MaxSelect: 1},
			&core.TextField{Name: "kind", Required: true, Max: 40},
			&core.NumberField{Name: "points", OnlyInt: true},
			&core.TextField{Name: "label", Max: 200},
			&core.AutodateField{Name: "created", OnCreate: true},
		)
		activity.ListRule = types.Pointer(ruleMember)
		activity.ViewRule = types.Pointer(ruleMember)
		activity.AddIndex("idx_activity_household_created", false, "household, created", "")
		if err := app.Save(activity); err != nil {
			return err
		}

		households.Fields.Add(&core.TextField{Name: "dashboard_token", Hidden: true, Max: 80})
		if err := app.Save(households); err != nil {
			return err
		}
		users.Fields.Add(
			&core.SelectField{Name: "theme", Values: []string{"fridge", "ledger", "strawberry"}, MaxSelect: 1},
			&core.BoolField{Name: "hide_pets"},
		)
		return app.Save(users)
	}, func(app core.App) error {
		if c, err := app.FindCollectionByNameOrId("activity"); err == nil {
			if err := app.Delete(c); err != nil {
				return err
			}
		}
		return nil
	}, "1765353600_hearth_game.go")
}
