package app.hearth.recognition

import app.hearth.data.model.Ingredient
import app.hearth.data.model.Recipe
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A recipe read from a photo; the same shape the server's /api/hearth/scan returns. */
@Serializable
data class RecognizedRecipe(
    @SerialName("is_recipe") val isRecipe: Boolean = true,
    val title: String = "",
    val description: String = "",
    val servings: String = "",
    val ingredients: List<RecognizedIngredient> = emptyList(),
    val steps: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
) {
    fun toRecipe() = Recipe(
        title = title.trim(),
        description = description.trim(),
        servings = servings.trim(),
        ingredients = ingredients.map { Ingredient(it.quantity.trim(), it.name.trim()) }.filter { it.name.isNotEmpty() },
        steps = steps.map { it.trim() }.filter { it.isNotEmpty() },
        tags = tags,
    )

    companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        fun fromJson(text: String): RecognizedRecipe = json.decodeFromString(serializer(), text.trim())
    }
}

@Serializable
data class RecognizedIngredient(val quantity: String = "", val name: String = "")

class RecognitionException(message: String, cause: Throwable? = null) : Exception(message, cause)
