package app.hearth.domain

import app.hearth.data.model.Ingredient
import app.hearth.data.model.Recipe
import org.junit.Assert.assertEquals
import org.junit.Test

class NamesAndSearchTest {
    @Test fun `name keys ignore case plurals and punctuation`() {
        assertEquals(Names.key("tomato"), Names.key("Tomatoes "))
        assertEquals(Names.key("berry"), Names.key("berries"))
        assertEquals(Names.key("peach"), Names.key("Peaches!"))
        assertEquals("glass", Names.key("glass"))
        assertEquals("egg", Names.docId("Eggs"))
        assertEquals("olive-oil", Names.docId("Olive oil"))
    }

    private val recipes = listOf(
        Recipe(id = "1", title = "Chicken curry", tags = listOf("Dinner", "indian"), ingredients = listOf(Ingredient("1", "chicken"))),
        Recipe(id = "2", title = "Pancakes", tags = listOf("breakfast", "quick"), ingredients = listOf(Ingredient("2", "eggs"))),
        Recipe(id = "3", title = "Dal", tags = listOf("dinner", "vegetarian", "indian"), description = "Lentil comfort"),
    )

    @Test fun `filters by all selected tags`() {
        assertEquals(listOf("3"), RecipeSearch.filter(recipes, "", setOf("dinner", "vegetarian")).map { it.id })
        assertEquals(listOf("1", "3"), RecipeSearch.filter(recipes, "", setOf("indian")).map { it.id })
    }

    @Test fun `query matches title description tags and ingredients`() {
        assertEquals(listOf("2"), RecipeSearch.filter(recipes, "eggs", emptySet()).map { it.id })
        assertEquals(listOf("3"), RecipeSearch.filter(recipes, "lentil", emptySet()).map { it.id })
        assertEquals(listOf("2"), RecipeSearch.filter(recipes, "#quick", emptySet()).map { it.id })
        assertEquals(listOf("1"), RecipeSearch.filter(recipes, "curry chicken", emptySet()).map { it.id })
    }

    @Test fun `all tags are ordered by use`() {
        assertEquals(listOf("dinner", "indian", "breakfast", "quick", "vegetarian"), RecipeSearch.allTags(recipes))
    }
}
