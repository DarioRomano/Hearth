package hearth

import (
	"reflect"
	"testing"
)

func TestKey(t *testing.T) {
	cases := map[string]string{
		"Tomatoes ": "tomato", "berries": "berry", "Peaches!": "peach", "glass": "glass",
		"Olive oil": "olive oil", "EGGS": "egg", "  ": "", "Bus": "bus", "couscous": "couscous",
	}
	for in, want := range cases {
		if got := Key(in); got != want {
			t.Errorf("Key(%q) = %q, want %q", in, got, want)
		}
	}
}

func TestPlanMerge(t *testing.T) {
	existing := []ExistingItem{
		{ID: "a", Name: "Onion", Quantity: "1", RecipeTitle: "Curry"},
		{ID: "b", Name: "milk", Quantity: "1 l", Checked: true},
	}
	updates, inserts := PlanMerge(existing, []Ingredient{
		{"2", "onions"}, {"500 ml", "Milk"}, {"1 tbsp", "butter"}, {"50 g", "Butter"}, {"3", " "},
	}, "Soup")
	if want := []ItemUpdate{{"a", "1 + 2", "Curry, Soup"}}; !reflect.DeepEqual(updates, want) {
		t.Errorf("updates = %+v, want %+v", updates, want)
	}
	want := []ItemInsert{{"Milk", "500 ml", "Soup"}, {"butter", "1 tbsp + 50 g", "Soup"}}
	if !reflect.DeepEqual(inserts, want) {
		t.Errorf("inserts = %+v, want %+v", inserts, want)
	}
}

func TestNormalizeCodeAndTags(t *testing.T) {
	if got := normalizeCode(" abc-23 4"); got != "ABC234" {
		t.Errorf("normalizeCode = %q", got)
	}
	if got := normalizeTags([]string{"Dinner", " #quick", "dinner", ""}); !reflect.DeepEqual(got, []string{"dinner", "quick"}) {
		t.Errorf("normalizeTags = %v", got)
	}
	if len(newInviteCode()) != 6 {
		t.Error("invite code length")
	}
}
