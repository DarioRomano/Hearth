package app.hearth.recognition

import app.hearth.data.model.Ingredient

/**
 * Keyword-based tags for recipes recognised on the device (Claude tags the
 * recipes it reads itself). Deliberately conservative: a missing tag is
 * better than a wrong one.
 */
object AutoTagger {
    private val titleRules = linkedMapOf(
        "dessert" to listOf("cake", "cookie", "brownie", "muffin", "pie", "tart", "pudding", "dessert",
            "ice cream", "crumble", "cheesecake", "mousse", "biscuit", "cupcake", "tiramisu"),
        "breakfast" to listOf("pancake", "porridge", "granola", "omelette", "omelet", "waffle", "breakfast",
            "french toast", "smoothie bowl", "overnight oats"),
        "soup" to listOf("soup", "broth", "chowder", "bisque", "gazpacho", "ramen"),
        "stew" to listOf("stew", "casserole", "chili", "chilli", "goulash", "tagine"),
        "salad" to listOf("salad", "slaw"),
        "pasta" to listOf("pasta", "spaghetti", "penne", "linguine", "lasagne", "lasagna", "fusilli",
            "tagliatelle", "rigatoni", "macaroni", "gnocchi", "ravioli"),
        "curry" to listOf("curry", "masala", "korma", "dal", "dhal"),
        "bread" to listOf("bread", "loaf", "focaccia", "bun", "rolls", "brioche", "sourdough"),
        "drink" to listOf("smoothie", "cocktail", "lemonade", "latte", "punch"),
    )

    private val ingredientRules = linkedMapOf(
        "chicken" to listOf("chicken"),
        "beef" to listOf("beef", "steak", "brisket"),
        "pork" to listOf("pork", "bacon", "ham", "pancetta", "chorizo", "prosciutto"),
        "lamb" to listOf("lamb"),
        "fish" to listOf("salmon", "tuna", "cod", "haddock", "trout", "mackerel", "sea bass", "fish"),
        "seafood" to listOf("shrimp", "prawn", "mussel", "clam", "squid", "scallop", "crab", "lobster"),
    )

    private val meat = listOf(
        "chicken", "beef", "steak", "pork", "bacon", "ham", "pancetta", "chorizo", "prosciutto", "salami",
        "sausage", "lamb", "mince", "turkey", "duck", "veal", "venison", "salmon", "tuna", "cod", "haddock",
        "trout", "mackerel", "fish", "anchov", "shrimp", "prawn", "mussel", "clam", "squid", "scallop",
        "crab", "lobster", "gelatin", "gelatine", "lard", "stock cube", "chicken stock", "beef stock",
    )

    private val minutes = Regex("(\\d+)\\s*(min|minute|minutes|mins)\\b")
    private val hours = Regex("\\b(\\d+)\\s*(hour|hours|hr|hrs)\\b")

    fun tags(title: String, ingredients: List<Ingredient>, steps: List<String>): List<String> {
        val t = title.lowercase()
        val ingredientText = ingredients.joinToString("\n") { it.name.lowercase() }
        val stepText = steps.joinToString("\n").lowercase()
        val all = "$t\n$ingredientText\n$stepText"
        val tags = mutableListOf<String>()

        titleRules.forEach { (tag, words) -> if (words.any { it in t }) tags += tag }
        ingredientRules.forEach { (tag, words) -> if (words.any { it in "$t\n$ingredientText" }) tags += tag }
        if (ingredients.isNotEmpty() && meat.none { it in "$t\n$ingredientText" }) tags += "vegetarian"
        if ("preheat" in stepText || "oven" in stepText || " bake" in " $stepText") tags += "baking"
        if (listOf("slow cooker", "crock pot", "crockpot").any { it in all }) tags += "slow-cook"
        if ("grill" in all || "barbecue" in all || "bbq" in all) tags += "grill"

        val total = minutes.findAll(stepText).sumOf { it.groupValues[1].toInt() }
        val hasHours = hours.containsMatchIn(stepText)
        if (!hasHours && total in 1..30) tags += "quick"
        return tags.distinct()
    }
}
