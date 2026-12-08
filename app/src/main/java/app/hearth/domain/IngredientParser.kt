package app.hearth.domain

import app.hearth.data.model.Ingredient

/**
 * Splits a free-text ingredient line such as "2 1/2 cups plain flour, sifted"
 * into a quantity ("2 1/2 cups") and a name ("plain flour, sifted").
 */
object IngredientParser {
    private val units = setOf(
        "g", "gr", "gram", "grams", "kg", "kilo", "kilos", "kilogram", "kilograms",
        "mg", "ml", "l", "litre", "litres", "liter", "liters", "dl", "cl",
        "oz", "ounce", "ounces", "lb", "lbs", "pound", "pounds",
        "cup", "cups", "c", "tbsp", "tbs", "tbl", "tablespoon", "tablespoons", "el",
        "tsp", "teaspoon", "teaspoons", "tl",
        "pinch", "pinches", "dash", "dashes", "handful", "handfuls",
        "clove", "cloves", "can", "cans", "tin", "tins", "jar", "jars",
        "pack", "packs", "packet", "packets", "bunch", "bunches", "slice", "slices",
        "piece", "pieces", "pc", "pcs", "stick", "sticks", "sprig", "sprigs",
        "pint", "pints", "quart", "quarts", "gallon", "gallons", "head", "heads",
        "large", "medium", "small",
    )

    private val numberToken = Regex(
        "^(\\d+([.,]\\d+)?|\\d+/\\d+|\\d+-\\d+|[¼½¾⅓⅔⅛⅜⅝⅞]|\\d+[¼½¾⅓⅔⅛⅜⅝⅞])$",
    )
    private val numberWithUnit = Regex("^(\\d+([.,]\\d+)?)([a-zA-Z]+)$") // "200g", "1.5kg"
    private val bullet = Regex("^\\s*([-•*·▪●◦]|\\d+[.)])\\s+")

    fun parse(line: String): Ingredient {
        val cleaned = line.replace(bullet, "").trim()
        if (cleaned.isEmpty()) return Ingredient("", "")
        val tokens = cleaned.split(Regex("\\s+"))
        var i = 0
        val quantity = mutableListOf<String>()
        while (i < tokens.size && numberToken.matches(tokens[i])) {
            quantity += tokens[i]; i++
        }
        if (quantity.isEmpty() && i < tokens.size) {
            val m = numberWithUnit.matchEntire(tokens[i])
            if (m != null && m.groupValues[3].lowercase() in units) {
                quantity += tokens[i]; i++
            }
        }
        if (quantity.isNotEmpty()) {
            while (i < tokens.size && tokens[i].lowercase().trimEnd('.') in units) {
                quantity += tokens[i]; i++
            }
            if (i < tokens.size && tokens[i].lowercase() == "of") i++
        }
        val name = tokens.drop(i).joinToString(" ")
        return if (name.isEmpty()) Ingredient("", cleaned) else Ingredient(quantity.joinToString(" "), name)
    }

    /** True when a line starts like an ingredient ("2 eggs", "200g butter", "- salt"). */
    fun looksLikeIngredient(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.length > 80) return false
        if (bullet.containsMatchIn(trimmed) && !Regex("^\\d+[.)]").containsMatchIn(trimmed)) return true
        return parse(trimmed).quantity.isNotEmpty() && trimmed.split(' ').size <= 10
    }
}
