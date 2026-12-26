package hearth

import "strings"

type Ingredient struct {
	Quantity string `json:"quantity"`
	Name     string `json:"name"`
}

type ExistingItem struct {
	ID, Name, Quantity, RecipeTitle string
	Checked                         bool
}

type ItemUpdate struct{ ID, Quantity, RecipeTitle string }
type ItemInsert struct{ Name, Quantity, RecipeTitle string }

// PlanMerge works out how to add ingredients to a list without duplicates:
// an ingredient already on the list (and not yet bought) gets its quantity
// appended ("1 + 2") instead of a second row.
func PlanMerge(existing []ExistingItem, add []Ingredient, recipeTitle string) ([]ItemUpdate, []ItemInsert) {
	all := make([]recipeIngredient, len(add))
	for i, ing := range add {
		all[i] = recipeIngredient{ing, recipeTitle}
	}
	return planMergeAll(existing, all)
}

// recipeIngredient is something to add and the recipe it's for (or several: "Soup, Curry").
type recipeIngredient struct {
	Ingredient
	RecipeTitle string
}

// planMergeAll is PlanMerge for the ingredients of several recipes at once.
func planMergeAll(existing []ExistingItem, add []recipeIngredient) ([]ItemUpdate, []ItemInsert) {
	open := map[string]ExistingItem{}
	for _, it := range existing {
		if !it.Checked {
			if _, dup := open[Key(it.Name)]; !dup {
				open[Key(it.Name)] = it
			}
		}
	}
	var updateOrder, insertOrder []string
	updates := map[string]*ItemUpdate{}
	inserts := map[string]*ItemInsert{}

	for _, ing := range add {
		name := strings.TrimSpace(ing.Name)
		if name == "" {
			continue
		}
		key, qty := Key(name), strings.TrimSpace(ing.Quantity)
		if cur, ok := open[key]; ok {
			u := updates[cur.ID]
			if u == nil {
				u = &ItemUpdate{ID: cur.ID, Quantity: cur.Quantity, RecipeTitle: cur.RecipeTitle}
				updates[cur.ID] = u
				updateOrder = append(updateOrder, cur.ID)
			}
			u.Quantity = combine(u.Quantity, qty)
			u.RecipeTitle = mergeTitles(u.RecipeTitle, ing.RecipeTitle)
		} else if ins := inserts[key]; ins != nil {
			ins.Quantity = combine(ins.Quantity, qty)
			ins.RecipeTitle = mergeTitles(ins.RecipeTitle, ing.RecipeTitle)
		} else {
			inserts[key] = &ItemInsert{Name: name, Quantity: qty, RecipeTitle: ing.RecipeTitle}
			insertOrder = append(insertOrder, key)
		}
	}
	var us []ItemUpdate
	for _, id := range updateOrder {
		us = append(us, *updates[id])
	}
	var is []ItemInsert
	for _, k := range insertOrder {
		is = append(is, *inserts[k])
	}
	return us, is
}

func combine(a, b string) string {
	switch {
	case strings.TrimSpace(a) == "":
		return b
	case strings.TrimSpace(b) == "":
		return a
	}
	return a + " + " + b
}

// mergeTitles adds the recipes in b to those in a, each once.
func mergeTitles(a, b string) string {
	if a == "" {
		return b
	}
	for _, t := range strings.Split(b, ", ") {
		if t != "" && !strings.Contains(", "+a+", ", ", "+t+", ") {
			a += ", " + t
		}
	}
	return a
}
