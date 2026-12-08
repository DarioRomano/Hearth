package hearth

import (
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/migrations"
	"github.com/pocketbase/pocketbase/tools/types"
)

// Meal planning: the household suggests dinners for the days ahead, votes on
// them, and picks one per day (see plan.go). Recipes get a health rating the
// household can set by hand (health.go works one out otherwise).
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
		recipes, err := app.FindCollectionByNameOrId("recipes")
		if err != nil {
			return err
		}
		recipes.Fields.Add(&core.SelectField{Name: "health", MaxSelect: 1, Values: []string{healthEveryday, healthSometimes, healthTreat}})
		if err := app.Save(recipes); err != nil {
			return err
		}

		meals := core.NewBaseCollection("meals")
		meals.Fields.Add(
			&core.RelationField{Name: "household", CollectionId: households.Id, MaxSelect: 1, Required: true, CascadeDelete: true},
			// The day, as 2026-12-08.
			&core.TextField{Name: "day", Required: true, Pattern: `^\d{4}-\d{2}-\d{2}$`},
			// From the recipe book, or just a name ("Leftovers", "Takeaway").
			&core.RelationField{Name: "recipe", CollectionId: recipes.Id, MaxSelect: 1},
			&core.TextField{Name: "title", Required: true, Max: 300},
			&core.TextField{Name: "note", Max: 500},
			&core.RelationField{Name: "added_by", CollectionId: users.Id, MaxSelect: 1},
			// The one the household settled on for that day (POST /api/hearth/plan/pick).
			&core.BoolField{Name: "picked"},
			// Points were given for picking it (once per meal).
			&core.BoolField{Name: "counted", Hidden: true},
			&core.AutodateField{Name: "created", OnCreate: true},
			&core.AutodateField{Name: "updated", OnCreate: true, OnUpdate: true},
		)
		meals.AddIndex("idx_meals_day", false, "household, day", "")
		setRules(meals,
			ruleMember,
			ruleMember+` && added_by = @request.auth.id && @request.body.picked:isset = false && @request.body.counted:isset = false`,
			ruleMember+` && `+ruleKeepHousehold+` && @request.body.picked:isset = false && @request.body.counted:isset = false && @request.body.added_by:isset = false`,
			ruleMember)
		if err := app.Save(meals); err != nil {
			return err
		}

		votes := core.NewBaseCollection("meal_votes")
		votes.Fields.Add(
			&core.RelationField{Name: "household", CollectionId: households.Id, MaxSelect: 1, Required: true, CascadeDelete: true},
			&core.RelationField{Name: "meal", CollectionId: meals.Id, MaxSelect: 1, Required: true, CascadeDelete: true},
			&core.RelationField{Name: "user", CollectionId: users.Id, MaxSelect: 1, Required: true, CascadeDelete: true},
			&core.AutodateField{Name: "created", OnCreate: true},
		)
		votes.AddIndex("idx_meal_votes_once", true, "meal, user", "")
		votes.ListRule = types.Pointer(ruleMember)
		votes.ViewRule = types.Pointer(ruleMember)
		votes.CreateRule = types.Pointer(ruleMember + ` && user = @request.auth.id && meal.household = household`)
		votes.DeleteRule = types.Pointer(ruleMember + ` && user = @request.auth.id`)
		return app.Save(votes)
	}, func(app core.App) error {
		for _, name := range []string{"meal_votes", "meals"} {
			if c, err := app.FindCollectionByNameOrId(name); err == nil {
				if err := app.Delete(c); err != nil {
					return err
				}
			}
		}
		if recipes, err := app.FindCollectionByNameOrId("recipes"); err == nil {
			recipes.Fields.RemoveByName("health")
			return app.Save(recipes)
		}
		return nil
	}, "1765872000_hearth_meals.go")
}
