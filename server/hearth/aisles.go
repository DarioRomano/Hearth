package hearth

import "strings"

// Aisles, in the order a shop is usually walked through. Every item on a
// list is put in one (see Aisle), so the lists can be shown aisle by aisle.
var aisleOrder = []string{
	"Fruit & veg", "Bakery", "Dairy & eggs", "Meat & fish", "Cupboard", "Frozen",
	"Snacks & sweets", "Drinks", "Household", "Personal care", "Other",
}

const aisleOther = "Other"

// aisleWords: a word (as Key makes them, so singular) and its aisle. A name
// goes in the aisle of the last of its words that is known, because that word
// usually names the thing: "tomato sauce" is a sauce (Cupboard), "milk
// chocolate" a chocolate.
var aisleWords = map[string]string{}

func init() {
	for aisle, words := range map[string]string{
		"Fruit & veg": `apple banana orange lemon lime grape berry strawberry raspberry blueberry pear peach plum
			cherry mango pineapple melon watermelon kiwi avocado tomato potato onion shallot garlic ginger
			carrot celery cucumber courgette zucchini aubergine eggplant pepper chilli chili broccoli cauliflower
			cabbage kale spinach lettuce salad rocket arugula leek pea bean sprout mushroom corn sweetcorn pumpkin
			squash beetroot radish parsnip turnip herb basil parsley coriander cilantro mint dill thyme rosemary
			fennel asparagus artichoke fruit veg vegetable`,
		"Bakery": `bread loaf baguette roll bun bagel croissant pitta pita wrap tortilla naan crumpet muffin
			brioche sourdough cake pastry`,
		"Dairy & eggs": `milk cream butter cheese yoghurt yogurt egg mozzarella parmesan cheddar feta ricotta
			mascarpone halloumi creme fraiche buttermilk kefir quark margarine`,
		"Meat & fish": `chicken beef pork lamb mince sausage bacon ham turkey duck steak chorizo salami pepperoni
			prosciutto fish salmon tuna cod haddock prawn shrimp mussel crab mackerel sardine anchovy tofu tempeh`,
		"Cupboard": `pasta spaghetti penne rice noodle flour sugar salt oil vinegar sauce stock bouillon
			lentil chickpea can tin tinned canned soup cereal oat oats porridge muesli granola honey jam
			peanut nut almond walnut cashew seed spice cumin paprika cinnamon turmeric curry oregano
			mustard ketchup mayonnaise mayo soy paste coconut yeast baking powder cocoa vanilla quinoa
			couscous bulgur polenta breadcrumb cracker biscuit stuffing gravy pesto passata`,
		"Frozen":          `frozen ice`,
		"Snacks & sweets": `crisp chip chocolate sweet candy popcorn pretzel snack cookie`,
		"Drinks":          `water juice coffee tea beer wine lemonade cola soda drink`,
		"Household": `toilet paper towel kitchen foil cling film bin bag detergent washing liquid
			dishwasher tablet sponge bleach cleaner battery bulb light candle`,
		"Personal care": `shampoo conditioner soap toothpaste toothbrush deodorant razor tissue plaster
			sunscreen lotion nappy diaper wipe`,
	} {
		for _, w := range strings.Fields(words) {
			if other, dup := aisleWords[Key(w)]; dup && other != aisle {
				panic("aisles: " + w + " is in " + other + " and " + aisle)
			}
			aisleWords[Key(w)] = aisle
		}
	}
}

// Aisle says where in a shop an item is found, from its name.
func Aisle(name string) string {
	words := strings.Fields(Key(name))
	// Some things are known by two words.
	for _, two := range []struct{ name, aisle string }{
		{"ice cream", "Frozen"}, {"kitchen roll", "Household"}, {"toilet paper", "Household"},
		{"washing up liquid", "Household"}, {"peanut butter", "Cupboard"}, {"coconut milk", "Cupboard"},
		{"sweet potato", "Fruit & veg"}, {"baking soda", "Cupboard"}, {"orange juice", "Drinks"}, {"apple juice", "Drinks"}, {"spring onion", "Fruit & veg"}, {"creme fraiche", "Dairy & eggs"},
	} {
		if strings.Contains(" "+strings.Join(words, " ")+" ", " "+two.name+" ") {
			return two.aisle
		}
	}
	if strings.HasPrefix(Key(name), "frozen ") {
		return "Frozen"
	}
	for i := len(words) - 1; i >= 0; i-- {
		if a, ok := aisleWords[words[i]]; ok {
			return a
		}
	}
	return aisleOther
}
