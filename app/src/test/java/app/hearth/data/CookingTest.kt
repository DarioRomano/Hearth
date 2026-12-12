package app.hearth.data

import app.hearth.data.Cooking.byAisle
import app.hearth.data.Cooking.clock
import app.hearth.data.Cooking.formatAmount
import app.hearth.data.Cooking.pastedLines
import app.hearth.data.Cooking.scaleQuantity
import app.hearth.data.Cooking.servingsOf
import app.hearth.data.Cooking.timersIn
import org.junit.Assert.assertEquals
import org.junit.Test

/** The same cases as the web app's cooking.test.ts, so both apps agree. */
class CookingTest {
    @Test fun `scales every amount and keeps the units`() {
        assertEquals("300g", scaleQuantity("200g", 1.5))
        assertEquals("1 tsp", scaleQuantity("1/2 tsp", 2.0))
        assertEquals("3 cups", scaleQuantity("1½ cups", 2.0))
        assertEquals("2-4 tbsp", scaleQuantity("1-2 tbsp", 2.0))
        assertEquals("1½ cloves", scaleQuantity("3 cloves", 0.5))
        assertEquals("3 cups", scaleQuantity("1 1/2 cups", 2.0))
        assertEquals("300 ml", scaleQuantity("400 ml", 0.75))
        assertEquals("a pinch", scaleQuantity("a pinch", 2.0))
        assertEquals("⅓", formatAmount(0.333))
        assertEquals("2½", formatAmount(2.5))
        assertEquals("1.2", formatAmount(1.2))
        assertEquals(4, servingsOf("Serves 4-6"))
        assertEquals(0, servingsOf(""))
    }

    @Test fun `finds timers in steps`() {
        assertEquals(listOf(1500, 300), timersIn("Simmer for 20-25 minutes, then rest 5 mins.").map { it.seconds })
        assertEquals(3600, timersIn("Bake for 1 hour.")[0].seconds)
        assertEquals(1800, timersIn("Leave for half an hour")[0].seconds)
        assertEquals(90, timersIn("Boil 90 seconds")[0].seconds)
        assertEquals(emptyList<Cooking.StepTimer>(), timersIn("Serve at once."))
        assertEquals("1:30", clock(90))
        assertEquals("1:02:05", clock(3725))
    }

    @Test fun `groups by aisle in shop order`() {
        val groups = byAisle(listOf("Drinks", "Fruit & veg", "", "Fruit & veg")) { it }
        assertEquals(listOf("Fruit & veg:2", "Drinks:1", "Other:1"), groups.map { "${it.first}:${it.second.size}" })
        assertEquals(listOf("milk", "2 eggs", "bread"), pastedLines("milk\n\n 2 eggs \r\nbread"))
    }
}
