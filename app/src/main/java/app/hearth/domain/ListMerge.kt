package app.hearth.domain

import app.hearth.data.model.Ingredient
import app.hearth.data.model.ListItem

/**
 * Works out how to add recipe ingredients to a shopping list without
 * creating duplicates: an ingredient that is already on the list (and not yet
 * bought) has its quantity appended instead of getting a second row.
 */
object ListMerge {
    data class Update(val itemId: String, val quantity: String, val recipeTitle: String?)
    data class Insert(val name: String, val quantity: String, val recipeTitle: String?)
    data class Plan(val updates: List<Update>, val inserts: List<Insert>)

    fun plan(existing: List<ListItem>, toAdd: List<Ingredient>, recipeTitle: String?): Plan {
        val open = existing.filter { !it.checked }.associateBy { Names.key(it.name) }.toMutableMap()
        val updates = linkedMapOf<String, Update>()
        val inserts = linkedMapOf<String, Insert>()
        for (ingredient in toAdd) {
            val name = ingredient.name.trim()
            if (name.isEmpty()) continue
            val key = Names.key(name)
            val qty = ingredient.quantity.trim()
            val current = open[key]
            when {
                current != null -> {
                    val base = updates[current.id]?.quantity ?: current.quantity
                    updates[current.id] = Update(
                        itemId = current.id,
                        quantity = combine(base, qty),
                        recipeTitle = mergeTitles(updates[current.id]?.recipeTitle ?: current.recipeTitle, recipeTitle),
                    )
                }
                inserts[key] != null -> {
                    val prev = inserts.getValue(key)
                    inserts[key] = prev.copy(quantity = combine(prev.quantity, qty))
                }
                else -> inserts[key] = Insert(name, qty, recipeTitle)
            }
        }
        return Plan(updates.values.toList(), inserts.values.toList())
    }

    internal fun combine(a: String, b: String): String = when {
        a.isBlank() -> b
        b.isBlank() -> a
        else -> "$a + $b"
    }

    private fun mergeTitles(a: String?, b: String?): String? = when {
        a.isNullOrBlank() -> b
        b.isNullOrBlank() || a.split(", ").contains(b) -> a
        else -> "$a, $b"
    }
}
