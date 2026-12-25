package app.hearth.data.model

import kotlinx.serialization.Serializable

data class UserProfile(
    val uid: String,
    val displayName: String,
    val email: String,
    val householdId: String?,
)

data class Household(
    val id: String,
    val name: String,
    val inviteCode: String,
    /** uid -> display name */
    val members: Map<String, String>,
)

/** A shopping list. Private lists are only visible to their owner. */
@Serializable
data class ShoppingList(
    val id: String,
    val name: String,
    val ownerId: String,
    val shared: Boolean,
    val updatedAt: Long,
)

@Serializable
data class ListItem(
    val id: String,
    val name: String,
    val quantity: String,
    val checked: Boolean,
    val addedBy: String,
    /** Set when the item came from a recipe, so the list shows why it is there. */
    val recipeTitle: String?,
    val createdAt: Long,
    /** Where in a shop it is (the server works it out from the name); "" until it has. */
    val aisle: String = "",
    /** Made on this phone while offline, not on the server yet. */
    val pending: Boolean = false,
)

data class Note(
    val id: String,
    val title: String,
    val body: String,
    val ownerId: String,
    val shared: Boolean,
    val pinned: Boolean,
    val updatedAt: Long,
)

data class Ingredient(
    val quantity: String,
    val name: String,
) {
    override fun toString(): String = listOf(quantity, name).filter { it.isNotBlank() }.joinToString(" ")
}

data class Recipe(
    val id: String = "",
    val title: String = "",
    val description: String = "",
    val servings: String = "",
    val ingredients: List<Ingredient> = emptyList(),
    val steps: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    /** Where the recipe comes from: a book, website or person. Free text. */
    val source: String = "",
    val createdBy: String = "",
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    /** Address of the recipe's photo on the server, if it has one. */
    val photoUrl: String? = null,
)

/**
 * Something the household keeps at home. When it runs out it is flagged, and
 * flagged items show up on every shopping list until someone buys them.
 */
data class PantryItem(
    val id: String,
    val name: String,
    val outOfStock: Boolean,
    val flaggedBy: String?,
    val flaggedAt: Long?,
    /** An emoji to find it by; Hearth picks one from the name, anyone may change it. */
    val icon: String = "",
)

/** Another household on the same server, connected for swapping recipes. */
data class Friend(val id: String, val name: String, val people: List<String>) {
    /** "Luca, Sofia and Tom" */
    val peopleLabel: String
        get() = if (people.size < 2) people.joinToString("") else people.dropLast(1).joinToString(", ") + " and " + people.last()
}

/** A copy of a recipe another household sent; [recipe] has the copy's own id. */
data class SentRecipe(val recipe: Recipe, val fromName: String, val sender: String) {
    val id: String get() = recipe.id
    /** "Luca (Away)", or the household's name when the sender has none. */
    val from: String get() = if (sender.isBlank()) fromName else "$sender ($fromName)"
}
