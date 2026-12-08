package app.hearth.recognition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RecognizedRecipeTest {
    @Test fun `decodes Claude's JSON and converts to a recipe`() {
        val json = """
            {"is_recipe": true, "title": " Shakshuka ", "description": "Eggs in spiced tomato sauce.",
             "servings": "4",
             "ingredients": [{"quantity": "6", "name": "eggs"}, {"quantity": "", "name": " "}],
             "steps": ["Fry the onions.", " ", "Crack in the eggs."],
             "tags": ["breakfast", "vegetarian", "one-pot"]}
        """.trimIndent()
        val recipe = RecognizedRecipe.fromJson(json).toRecipe("photo-claude")
        assertEquals("Shakshuka", recipe.title)
        assertEquals(1, recipe.ingredients.size)
        assertEquals(listOf("Fry the onions.", "Crack in the eggs."), recipe.steps)
        assertEquals("photo-claude", recipe.source)
        assertEquals(3, recipe.tags.size)
    }

    @Test fun `not a recipe`() {
        assertFalse(RecognizedRecipe.fromJson("""{"is_recipe": false}""").isRecipe)
    }
}
