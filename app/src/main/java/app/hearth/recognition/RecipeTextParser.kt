package app.hearth.recognition

import app.hearth.data.model.Ingredient
import app.hearth.domain.IngredientParser

/**
 * Turns the OCR'd lines of a photographed recipe into a structured draft.
 * The result is always shown to the user for review before it is saved.
 */
object RecipeTextParser {
    private val ingredientsHeader = Regex(
        "^(ingredients?|zutaten|ingrédients|ingredienti|ingredientes|you will need|what you need)\\b.{0,20}$",
        RegexOption.IGNORE_CASE,
    )
    private val stepsHeader = Regex(
        "^(method|directions?|instructions?|preparation|steps|zubereitung|préparation|procedure|" +
            "preparazione|preparación|how to make( it)?)\\b.{0,20}$",
        RegexOption.IGNORE_CASE,
    )
    private val servingsLine = Regex(
        "^(serves|servings|makes|yield|portions?|for)\\s*:?\\s*(\\d+(\\s*[-–]\\s*\\d+)?.*)$",
        RegexOption.IGNORE_CASE,
    )
    private val stepStart = Regex("^(step\\s*)?\\d+[.):]?\\s+", RegexOption.IGNORE_CASE)

    fun parse(rawLines: List<String>): RecognizedRecipe {
        val lines = rawLines.map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return RecognizedRecipe(isRecipe = false)

        var servings = ""
        val body = lines.filter { line ->
            val m = servingsLine.matchEntire(line)
            if (m != null && servings.isEmpty() && line.length < 40) {
                servings = m.groupValues[2].trim(); false
            } else {
                true
            }
        }

        val ingIdx = body.indexOfFirst { ingredientsHeader.matches(it) }
        val stepIdx = body.indexOfFirst { stepsHeader.matches(it) }

        val title = body.firstOrNull { line ->
            !ingredientsHeader.matches(line) && !stepsHeader.matches(line) &&
                !IngredientParser.looksLikeIngredient(line) && line.length <= 80
        }.orEmpty()

        val ingredients = mutableListOf<Ingredient>()
        val stepLines = mutableListOf<String>()
        val descriptionLines = mutableListOf<String>()

        if (ingIdx >= 0) {
            val ingEnd = if (stepIdx > ingIdx) stepIdx else body.size
            var i = ingIdx + 1
            while (i < ingEnd) {
                val line = body[i]
                // Without a "Method" header, the first long sentence ends the ingredient list.
                if (stepIdx <= ingIdx && !IngredientParser.looksLikeIngredient(line) && line.length > 45) break
                ingredients += IngredientParser.parse(line)
                i++
            }
            if (stepIdx > ingIdx) {
                stepLines += body.drop(stepIdx + 1)
            } else if (stepIdx in 0 until ingIdx) {
                stepLines += body.subList(stepIdx + 1, ingIdx)
                stepLines += body.drop(i)
            } else {
                stepLines += body.drop(i)
            }
            val introEnd = listOf(ingIdx, stepIdx).filter { it >= 0 }.min()
            descriptionLines += body.subList(0, introEnd).filter { it != title }
        } else {
            // No headers: ingredient-looking lines are ingredients, the rest are steps.
            val titleIdx = body.indexOf(title)
            body.forEachIndexed { idx, line ->
                val looksLikeIngredient = IngredientParser.looksLikeIngredient(line)
                when {
                    idx == titleIdx || idx == stepIdx -> Unit
                    stepIdx in 0 until idx -> stepLines += line
                    stepIdx >= 0 -> if (looksLikeIngredient) ingredients += IngredientParser.parse(line) else descriptionLines += line
                    looksLikeIngredient && stepLines.isEmpty() -> ingredients += IngredientParser.parse(line)
                    ingredients.isEmpty() -> descriptionLines += line
                    else -> stepLines += line
                }
            }
        }

        val steps = joinSteps(stepLines.filterNot { stepsHeader.matches(it) })
        val cleanIngredients = ingredients.filter { it.name.isNotBlank() }
        return RecognizedRecipe(
            isRecipe = cleanIngredients.isNotEmpty() || steps.isNotEmpty(),
            title = title,
            description = descriptionLines.joinToString(" ").take(500),
            servings = servings,
            ingredients = cleanIngredients.map { RecognizedIngredient(it.quantity, it.name) },
            steps = steps,
            tags = AutoTagger.tags(title, cleanIngredients, steps),
        )
    }

    /** OCR breaks sentences across lines; glue them back into steps. */
    private fun joinSteps(lines: List<String>): List<String> {
        val steps = mutableListOf<String>()
        for (line in lines) {
            val numbered = stepStart.containsMatchIn(line)
            val text = line.replace(stepStart, "").trim()
            if (text.isEmpty()) continue
            val previous = steps.lastOrNull()
            val continues = previous != null && !numbered &&
                !previous.endsWith('.') && !previous.endsWith('!') && !previous.endsWith(')') &&
                (text.first().isLowerCase() || previous.length < 300)
            if (continues) steps[steps.lastIndex] = "$previous $text" else steps += text
        }
        return steps
    }
}
