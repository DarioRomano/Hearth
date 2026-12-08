package app.hearth.domain

import app.hearth.data.model.Ingredient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IngredientParserTest {
    @Test fun `splits number and unit from name`() {
        assertEquals(Ingredient("2 1/2 cups", "plain flour, sifted"), IngredientParser.parse("2 1/2 cups plain flour, sifted"))
    }

    @Test fun `handles attached units`() {
        assertEquals(Ingredient("200g", "butter"), IngredientParser.parse("200g butter"))
        assertEquals(Ingredient("1.5kg", "potatoes"), IngredientParser.parse("1.5kg potatoes"))
    }

    @Test fun `handles unicode fractions and of`() {
        assertEquals(Ingredient("½ tsp", "salt"), IngredientParser.parse("½ tsp salt"))
        assertEquals(Ingredient("1 pinch", "nutmeg"), IngredientParser.parse("1 pinch of nutmeg"))
    }

    @Test fun `strips bullets`() {
        assertEquals(Ingredient("3", "eggs"), IngredientParser.parse("• 3 eggs"))
        assertEquals(Ingredient("", "salt and pepper"), IngredientParser.parse("- salt and pepper"))
    }

    @Test fun `no quantity keeps whole line as name`() {
        assertEquals(Ingredient("", "milk"), IngredientParser.parse("milk"))
        assertEquals(Ingredient("", "2"), IngredientParser.parse("2"))
    }

    @Test fun `recognises ingredient lines`() {
        assertTrue(IngredientParser.looksLikeIngredient("2 eggs"))
        assertTrue(IngredientParser.looksLikeIngredient("- olive oil"))
        assertFalse(IngredientParser.looksLikeIngredient("Preheat the oven to 180C and grease a tin."))
        assertFalse(IngredientParser.looksLikeIngredient("1. Preheat the oven"))
    }
}
