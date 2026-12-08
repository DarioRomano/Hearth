package app.hearth.recognition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecipeTextParserTest {
    @Test fun `parses a cookbook page with headers`() {
        val lines = """
            Lemon Drizzle Cake
            A bright, easy bake for afternoon tea.
            Serves 8
            Ingredients
            225g butter
            225g caster sugar
            4 eggs
            zest of 1 lemon
            Method
            1. Preheat the oven to 180C and line a loaf
            tin with baking paper.
            2. Beat the butter and sugar until pale, then
            add the eggs one at a time.
            3. Bake for 45 minutes.
        """.trimIndent().lines()

        val r = RecipeTextParser.parse(lines)
        assertTrue(r.isRecipe)
        assertEquals("Lemon Drizzle Cake", r.title)
        assertEquals("8", r.servings)
        assertEquals("A bright, easy bake for afternoon tea.", r.description)
        assertEquals(
            listOf("225g" to "butter", "225g" to "caster sugar", "4" to "eggs", "" to "zest of 1 lemon"),
            r.ingredients.map { it.quantity to it.name },
        )
        assertEquals(3, r.steps.size)
        assertEquals("Preheat the oven to 180C and line a loaf tin with baking paper.", r.steps[0])
        assertTrue("dessert" in r.tags)
        assertTrue("baking" in r.tags)
        assertTrue("vegetarian" in r.tags)
    }

    @Test fun `parses a recipe card without headers`() {
        val lines = listOf(
            "Quick tomato pasta",
            "200 g spaghetti",
            "1 tin tomatoes",
            "2 cloves garlic",
            "Boil the pasta for 10 minutes.",
            "Fry the garlic, add tomatoes and simmer 5 minutes.",
        )
        val r = RecipeTextParser.parse(lines)
        assertEquals("Quick tomato pasta", r.title)
        assertEquals(listOf("spaghetti", "tomatoes", "garlic"), r.ingredients.map { it.name })
        assertEquals(2, r.steps.size)
        assertTrue("pasta" in r.tags)
        assertTrue("quick" in r.tags)
    }

    @Test fun `method header without ingredients header`() {
        val lines = listOf("Omelette", "3 eggs", "knob of butter", "Method", "Whisk the eggs.", "Cook in butter.")
        val r = RecipeTextParser.parse(lines)
        assertEquals(listOf("eggs"), r.ingredients.map { it.name })
        assertEquals(listOf("Whisk the eggs.", "Cook in butter."), r.steps)
        assertTrue("breakfast" in r.tags)
    }

    @Test fun `meat recipes are not tagged vegetarian`() {
        val r = RecipeTextParser.parse(listOf("Chicken soup", "Ingredients", "1 chicken", "2 carrots", "Method", "Simmer for 2 hours."))
        assertFalse("vegetarian" in r.tags)
        assertFalse("quick" in r.tags)
        assertTrue("chicken" in r.tags)
        assertTrue("soup" in r.tags)
    }

    @Test fun `random text is not a recipe`() {
        assertFalse(RecipeTextParser.parse(emptyList()).isRecipe)
    }
}
