package hearth

import (
	"strings"

	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/migrations"
)

// Staples have an emoji, so they're found at a glance when flagging what ran
// out. Hearth picks one from the name (as it picks the aisle); anyone in the
// household can choose another.

func init() {
	migrations.Register(func(app core.App) error {
		pantry, err := app.FindCollectionByNameOrId("pantry")
		if err != nil {
			return err
		}
		pantry.Fields.Add(&core.TextField{Name: "icon", Max: 16})
		if err := app.Save(pantry); err != nil {
			return err
		}
		all, err := app.FindAllRecords("pantry")
		if err != nil {
			return err
		}
		for _, r := range all {
			r.Set("icon", Emoji(r.GetString("name")))
			if err := app.SaveNoValidate(r); err != nil {
				return err
			}
		}
		return nil
	}, func(app core.App) error {
		pantry, err := app.FindCollectionByNameOrId("pantry")
		if err != nil {
			return err
		}
		pantry.Fields.RemoveByName("icon")
		return app.Save(pantry)
	}, "1766476800_hearth_icons.go")
}

func registerIconHooks(app core.App) {
	app.OnRecordCreate("pantry").BindFunc(func(e *core.RecordEvent) error {
		if strings.TrimSpace(e.Record.GetString("icon")) == "" {
			e.Record.Set("icon", Emoji(e.Record.GetString("name")))
		}
		return e.Next()
	})
}

// emojiWords: a word (as Key makes them) and its emoji. As with aisles, the
// last known word of a name decides: "olive oil" is oil, "oat milk" is milk.
var emojiWords = map[string]string{}

// aisleEmoji is what a staple gets when none of its words is known.
var aisleEmoji = map[string]string{
	"Fruit & veg": "🥬", "Bakery": "🍞", "Dairy & eggs": "🥛", "Meat & fish": "🥩", "Cupboard": "🥫", "Frozen": "🧊",
	"Snacks & sweets": "🍫", "Drinks": "🥤", "Household": "🧽", "Personal care": "🧴", "Other": "🛒",
}

func init() {
	for emoji, words := range map[string]string{
		"🥛": "milk buttermilk kefir", "🧀": "cheese cheddar parmesan mozzarella feta halloumi", "🥚": "egg",
		"🧈": "butter margarine", "🍦": "yoghurt yogurt cream", "🍞": "bread loaf toast", "🥐": "croissant pastry",
		"🥯": "bagel", "🫓": "wrap tortilla pitta pita naan", "🍝": "pasta spaghetti penne noodle", "🍚": "rice",
		"🌾": "flour oat oats", "🥣": "cereal muesli granola porridge", "🍬": "sugar sweet candy", "🧂": "salt",
		"🫙": "jam spread", "🍯": "honey syrup", "🫒": "oil olive", "🍶": "vinegar sauce soy",
		"🥫": "can tin tinned canned tomato passata soup bean chickpea lentil", "🌶️": "chilli chili pepper spice paprika",
		"☕": "coffee espresso", "🫖": "tea", "🧃": "juice", "🍷": "wine", "🍺": "beer", "💧": "water",
		"🥤": "cola soda lemonade drink", "🍎": "apple", "🍌": "banana", "🍋": "lemon lime", "🍊": "orange",
		"🍓": "strawberry berry raspberry blueberry", "🍇": "grape", "🍐": "pear", "🥑": "avocado",
		"🧅": "onion shallot", "🧄": "garlic", "🥔": "potato", "🥕": "carrot", "🥦": "broccoli",
		"🥬": "lettuce salad spinach kale cabbage", "🥒": "cucumber courgette zucchini", "🍄": "mushroom",
		"🌽": "corn sweetcorn", "🌿": "herb basil parsley coriander mint thyme", "🥩": "beef steak mince lamb pork",
		"🍗": "chicken turkey", "🥓": "bacon ham", "🌭": "sausage", "🐟": "fish salmon tuna cod",
		"🦐": "prawn shrimp", "🍫": "chocolate cocoa", "🍪": "biscuit cookie cracker", "🥜": "peanut nut",
		"🍿": "popcorn", "🥨": "pretzel crisp chip", "🧊": "ice frozen", "🧻": "paper towel roll tissue",
		"🧼": "soap detergent washing", "🧽": "sponge cleaner bleach", "🧴": "shampoo conditioner lotion sunscreen",
		"🪥": "toothpaste toothbrush", "🗑️": "bin", "🔋": "battery", "💡": "bulb", "🕯️": "candle",
		"🐱": "cat litter", "🐶": "dog", "🍼": "nappy diaper formula",
	} {
		for _, w := range strings.Fields(words) {
			if other, dup := emojiWords[Key(w)]; dup && other != emoji {
				panic("emoji: " + w + " is " + other + " and " + emoji)
			}
			emojiWords[Key(w)] = emoji
		}
	}
}

// Emoji picks an emoji for a staple from its name.
func Emoji(name string) string {
	words := strings.Fields(Key(name))
	for _, two := range []struct{ name, emoji string }{
		{"cat food", "🐱"}, {"dog food", "🐶"}, {"peanut butter", "🥜"}, {"ice cream", "🍦"},
		{"toilet paper", "🧻"}, {"kitchen roll", "🧻"}, {"washing up liquid", "🧼"}, {"olive oil", "🫒"},
		{"coconut milk", "🥥"}, {"coffee bean", "☕"}, {"gift wrap", "🎁"}, {"baking powder", "🧁"}, {"baking soda", "🧁"}, {"soy sauce", "🍶"}, {"sweet potato", "🍠"}, {"black pepper", "🧂"},
	} {
		if strings.Contains(" "+strings.Join(words, " ")+" ", " "+two.name+" ") {
			return two.emoji
		}
	}
	for i := len(words) - 1; i >= 0; i-- {
		if e, ok := emojiWords[words[i]]; ok {
			return e
		}
	}
	return aisleEmoji[Aisle(name)]
}
