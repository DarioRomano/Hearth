package app.hearth.data

import app.hearth.data.model.Ingredient
import app.hearth.data.model.ListItem
import app.hearth.data.model.ShoppingList
import app.hearth.data.remote.PocketBase
import app.hearth.data.remote.PocketBase.Companion.quote
import app.hearth.data.remote.str
import app.hearth.data.remote.toJson
import app.hearth.data.remote.toListItem
import app.hearth.data.remote.toShoppingList
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Shopping lists. The server only returns lists that are shared or the user's own. */
class ShoppingRepository(private val pb: PocketBase) {
    fun lists(hid: String, uid: String): Flow<List<ShoppingList>> = pb.observe("lists") {
        pb.list("lists", "household = ${quote(hid)}", "-updated").map { it.toShoppingList() }
    }

    fun list(hid: String, listId: String): Flow<ShoppingList?> = pb.observe("lists") {
        pb.getOne("lists", listId)?.toShoppingList()
    }

    fun items(hid: String, listId: String): Flow<List<ListItem>> = pb.observe("items") {
        pb.list("items", "list = ${quote(listId)}", "created").map { it.toListItem() }
    }

    suspend fun createList(hid: String, uid: String, name: String, shared: Boolean): String =
        pb.create("lists", buildJsonObject {
            put("household", hid); put("owner", uid); put("name", name.trim()); put("shared", shared)
        }).str("id")

    /** Only the owner may change [shared]; for anyone else it is left as it is. */
    suspend fun updateList(hid: String, listId: String, name: String, shared: Boolean?) {
        pb.update("lists", listId, buildJsonObject {
            put("name", name.trim())
            if (shared != null) put("shared", shared)
        })
    }

    /** Deleting a list deletes its items too (cascade on the server). */
    suspend fun deleteList(hid: String, listId: String) = pb.delete("lists", listId)

    suspend fun addItem(hid: String, listId: String, uid: String, name: String, quantity: String) {
        addIngredients(hid, listId, uid, listOf(Ingredient(quantity, name)), recipeTitle = null)
    }

    /** Adds ingredients; the server merges them into items already on the list. */
    suspend fun addIngredients(hid: String, listId: String, uid: String, ingredients: List<Ingredient>, recipeTitle: String?) {
        pb.hearth("lists/$listId/add", buildJsonObject {
            put("ingredients", ingredients.toJson())
            recipeTitle?.let { put("recipeTitle", it) }
        })
    }

    suspend fun updateItem(hid: String, listId: String, itemId: String, name: String, quantity: String) {
        pb.update("items", itemId, buildJsonObject { put("name", name.trim()); put("quantity", quantity.trim()) })
    }

    suspend fun setChecked(hid: String, listId: String, itemId: String, checked: Boolean) {
        pb.update("items", itemId, buildJsonObject { put("checked", checked) })
    }

    suspend fun deleteItem(hid: String, listId: String, itemId: String) = pb.delete("items", itemId)

    suspend fun clearChecked(hid: String, listId: String) {
        pb.list("items", "list = ${quote(listId)} && checked = true").forEach { pb.delete("items", it.str("id")) }
    }
}
