package hearth

import (
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/migrations"
	"github.com/pocketbase/pocketbase/tools/types"
)

// Access rules. A user belongs to at most one household (users.household);
// everything a household owns carries a household relation and is visible
// only to its members. Lists and notes can also be private to their owner.
const (
	ruleMember = `@request.auth.id != "" && household = @request.auth.household`
	// Moving a record to another household is never allowed.
	ruleKeepHousehold = `(@request.body.household:isset = false || @request.body.household = household)`

	ruleVisibleOwned = ruleMember + ` && (shared = true || owner = @request.auth.id)`
	ruleCreateOwned  = ruleMember + ` && owner = @request.auth.id`
	// Only the owner may change who can see it; nobody can change the owner.
	ruleUpdateOwned = ruleVisibleOwned + ` && ` + ruleKeepHousehold +
		` && (@request.body.owner:isset = false || @request.body.owner = owner)` +
		` && (@request.body.shared:isset = false || owner = @request.auth.id)`

	ruleItemVisible = `@request.auth.id != "" && list.household = @request.auth.household && (list.shared = true || list.owner = @request.auth.id)`
)

func init() {
	migrations.Register(func(app core.App) error {
		users, err := app.FindCollectionByNameOrId("users")
		if err != nil {
			return err
		}

		households := core.NewBaseCollection("households")
		households.Fields.Add(
			&core.TextField{Name: "name", Required: true, Max: 100},
			&core.TextField{Name: "invite_code", Required: true, Max: 12},
			&core.AutodateField{Name: "created", OnCreate: true},
			&core.AutodateField{Name: "updated", OnCreate: true, OnUpdate: true},
		)
		households.AddIndex("idx_households_invite", true, "invite_code", "")
		households.ListRule = types.Pointer(`id = @request.auth.household`)
		households.ViewRule = types.Pointer(`id = @request.auth.household`)
		// Created, joined and left through /api/hearth routes only.
		households.UpdateRule = types.Pointer(`id = @request.auth.household && @request.body.invite_code:isset = false`)
		if err := app.Save(households); err != nil {
			return err
		}

		users.Fields.Add(&core.RelationField{Name: "household", CollectionId: households.Id, MaxSelect: 1})
		users.ListRule = types.Pointer(`id = @request.auth.id || (household != "" && household = @request.auth.household)`)
		users.ViewRule = users.ListRule
		users.CreateRule = types.Pointer(`@request.body.household:isset = false`)
		users.UpdateRule = types.Pointer(`id = @request.auth.id && @request.body.household:isset = false`)
		if err := app.Save(users); err != nil {
			return err
		}

		household := func() *core.RelationField {
			return &core.RelationField{Name: "household", CollectionId: households.Id, MaxSelect: 1, Required: true, CascadeDelete: true}
		}
		userRef := func(name string) *core.RelationField {
			return &core.RelationField{Name: name, CollectionId: users.Id, MaxSelect: 1}
		}
		timestamps := []core.Field{
			&core.AutodateField{Name: "created", OnCreate: true},
			&core.AutodateField{Name: "updated", OnCreate: true, OnUpdate: true},
		}

		lists := core.NewBaseCollection("lists")
		lists.Fields.Add(household(), &core.TextField{Name: "name", Required: true, Max: 200}, userRef("owner"), &core.BoolField{Name: "shared"})
		lists.Fields.Add(timestamps...)
		setRules(lists, ruleVisibleOwned, ruleCreateOwned, ruleUpdateOwned, ruleVisibleOwned)
		if err := app.Save(lists); err != nil {
			return err
		}

		items := core.NewBaseCollection("items")
		items.Fields.Add(
			&core.RelationField{Name: "list", CollectionId: lists.Id, MaxSelect: 1, Required: true, CascadeDelete: true},
			&core.TextField{Name: "name", Required: true, Max: 200},
			&core.TextField{Name: "quantity", Max: 100},
			&core.BoolField{Name: "checked"},
			userRef("added_by"),
			&core.TextField{Name: "recipe_title", Max: 500},
		)
		items.Fields.Add(timestamps...)
		setRules(items, ruleItemVisible, ruleItemVisible, ruleItemVisible+` && @request.body.list:isset = false`, ruleItemVisible)
		if err := app.Save(items); err != nil {
			return err
		}

		notes := core.NewBaseCollection("notes")
		notes.Fields.Add(
			household(), userRef("owner"),
			&core.TextField{Name: "title", Max: 300},
			&core.TextField{Name: "body", Max: 100000},
			&core.BoolField{Name: "shared"},
			&core.BoolField{Name: "pinned"},
		)
		notes.Fields.Add(timestamps...)
		setRules(notes, ruleVisibleOwned, ruleCreateOwned, ruleUpdateOwned, ruleVisibleOwned)
		if err := app.Save(notes); err != nil {
			return err
		}

		recipes := core.NewBaseCollection("recipes")
		recipes.Fields.Add(
			household(),
			&core.TextField{Name: "title", Required: true, Max: 300},
			&core.TextField{Name: "description", Max: 5000},
			&core.TextField{Name: "servings", Max: 100},
			&core.JSONField{Name: "ingredients", MaxSize: 200000},
			&core.JSONField{Name: "steps", MaxSize: 200000},
			&core.JSONField{Name: "tags", MaxSize: 20000},
			&core.TextField{Name: "source", Max: 50},
			userRef("created_by"),
			&core.FileField{
				Name: "photo", MaxSelect: 1, MaxSize: 20 << 20,
				MimeTypes: []string{"image/jpeg", "image/png", "image/webp", "image/heic"},
				Thumbs:    []string{"600x0"},
			},
		)
		recipes.Fields.Add(timestamps...)
		setRules(recipes, ruleMember, ruleMember, ruleMember+` && `+ruleKeepHousehold, ruleMember)
		if err := app.Save(recipes); err != nil {
			return err
		}

		pantry := core.NewBaseCollection("pantry")
		pantry.Fields.Add(
			household(),
			&core.TextField{Name: "name", Required: true, Max: 200},
			// Normalised name (see Key), so "Eggs" and "egg" are the same item.
			&core.TextField{Name: "key", Required: true, Max: 200},
			&core.BoolField{Name: "out_of_stock"},
			userRef("flagged_by"),
			&core.DateField{Name: "flagged_at"},
		)
		pantry.Fields.Add(timestamps...)
		pantry.AddIndex("idx_pantry_key", true, "household, `key`", "")
		// Created through /api/hearth/pantry routes, which normalise the key.
		pantry.ListRule = types.Pointer(ruleMember)
		pantry.ViewRule = types.Pointer(ruleMember)
		pantry.UpdateRule = types.Pointer(ruleMember + ` && ` + ruleKeepHousehold + ` && @request.body.key:isset = false`)
		pantry.DeleteRule = types.Pointer(ruleMember)
		return app.Save(pantry)
	}, nil, "1765180800_hearth_schema.go")
}

func setRules(c *core.Collection, view, create, update, del string) {
	c.ListRule = types.Pointer(view)
	c.ViewRule = types.Pointer(view)
	c.CreateRule = types.Pointer(create)
	c.UpdateRule = types.Pointer(update)
	c.DeleteRule = types.Pointer(del)
}
