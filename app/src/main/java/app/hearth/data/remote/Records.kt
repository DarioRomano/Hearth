package app.hearth.data.remote

import app.hearth.data.model.Household
import app.hearth.data.model.Ingredient
import app.hearth.data.model.ListItem
import app.hearth.data.model.Note
import app.hearth.data.model.PantryItem
import app.hearth.data.model.Recipe
import app.hearth.data.model.ShoppingList
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant

/** PocketBase dates look like "2026-12-08 09:35:25.123Z". */
internal fun parseTime(value: String): Long =
    if (value.isBlank()) 0 else runCatching { Instant.parse(value.trim().replace(' ', 'T')).toEpochMilli() }.getOrDefault(0)

internal fun JsonObject.time(key: String) = parseTime(str(key))

internal fun JsonObject.toShoppingList() = ShoppingList(
    id = str("id"), name = str("name"), ownerId = str("owner"), shared = bool("shared"), updatedAt = time("updated"),
)

internal fun JsonObject.toListItem() = ListItem(
    id = str("id"), name = str("name"), quantity = str("quantity"), checked = bool("checked"),
    addedBy = str("added_by"), recipeTitle = str("recipe_title").ifBlank { null }, createdAt = time("created"),
    aisle = str("aisle"),
)

internal fun JsonObject.toNote() = Note(
    id = str("id"), title = str("title"), body = str("body"), ownerId = str("owner"),
    shared = bool("shared"), pinned = bool("pinned"), updatedAt = time("updated"),
)

internal fun JsonObject.toPantryItem() = PantryItem(
    id = str("id"), name = str("name"), outOfStock = bool("out_of_stock"),
    flaggedBy = str("flagged_by").ifBlank { null }, flaggedAt = time("flagged_at").takeIf { it > 0 },
    icon = str("icon"),
)

internal fun JsonObject.toIngredients(key: String = "ingredients"): List<Ingredient> =
    (this[key] as? JsonArray)?.mapNotNull { e ->
        (e as? JsonObject)?.let { Ingredient(it.str("quantity"), it.str("name")) }
    }.orEmpty()

internal fun JsonObject.toRecipe(photoUrl: (String) -> String?) = Recipe(
    id = str("id"), title = str("title"), description = str("description"), servings = str("servings"),
    ingredients = toIngredients(), steps = strings("steps"), tags = strings("tags"), source = str("source"),
    createdBy = str("created_by"), createdAt = time("created"), updatedAt = time("updated"),
    photoUrl = str("photo").ifBlank { null }?.let(photoUrl),
)

internal fun JsonObject.toHousehold(members: List<JsonObject>) = Household(
    id = str("id"), name = str("name"), inviteCode = str("invite_code"),
    members = members.associate { it.str("id") to it.str("name").ifBlank { it.str("email") } },
)

internal fun List<Ingredient>.toJson(): JsonArray = buildJsonArray {
    forEach { add(buildJsonObject { put("quantity", it.quantity); put("name", it.name) }) }
}
