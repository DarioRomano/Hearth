package app.hearth.domain

import app.hearth.data.model.Ingredient
import app.hearth.data.model.ListItem
import org.junit.Assert.assertEquals
import org.junit.Test

class ListMergeTest {
    private fun item(id: String, name: String, qty: String = "", checked: Boolean = false, recipe: String? = null) =
        ListItem(id, name, qty, checked, "u", recipe, 0)

    @Test fun `new ingredients are inserted`() {
        val plan = ListMerge.plan(emptyList(), listOf(Ingredient("2", "onions"), Ingredient("", "salt")), "Soup")
        assertEquals(listOf(ListMerge.Insert("onions", "2", "Soup"), ListMerge.Insert("salt", "", "Soup")), plan.inserts)
        assertEquals(emptyList<ListMerge.Update>(), plan.updates)
    }

    @Test fun `ingredient already on the list gets its quantity appended`() {
        val plan = ListMerge.plan(listOf(item("a", "Onion", "1", recipe = "Curry")), listOf(Ingredient("2", "onions")), "Soup")
        assertEquals(listOf(ListMerge.Update("a", "1 + 2", "Curry, Soup")), plan.updates)
        assertEquals(emptyList<ListMerge.Insert>(), plan.inserts)
    }

    @Test fun `bought items are not merged into`() {
        val plan = ListMerge.plan(listOf(item("a", "milk", "1 l", checked = true)), listOf(Ingredient("500 ml", "milk")), null)
        assertEquals(listOf(ListMerge.Insert("milk", "500 ml", null)), plan.inserts)
    }

    @Test fun `duplicates within one recipe are combined`() {
        val plan = ListMerge.plan(emptyList(), listOf(Ingredient("1 tbsp", "butter"), Ingredient("50 g", "Butter")), "Cake")
        assertEquals(listOf(ListMerge.Insert("butter", "1 tbsp + 50 g", "Cake")), plan.inserts)
    }

    @Test fun `blank names are skipped`() {
        assertEquals(0, ListMerge.plan(emptyList(), listOf(Ingredient("2", " ")), null).inserts.size)
    }
}
