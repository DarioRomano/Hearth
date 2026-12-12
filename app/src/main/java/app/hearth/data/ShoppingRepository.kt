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

    /** Puts back an item that was removed (Undo), as it was. */
    suspend fun restore(listId: String, item: ListItem) {
        pb.create("items", buildJsonObject {
            put("list", listId); put("name", item.name); put("quantity", item.quantity); put("checked", item.checked)
            put("added_by", item.addedBy); item.recipeTitle?.let { put("recipe_title", it) }
        })
    }

    /** What the household often buys and isn't on this list yet, best first. */
    suspend fun frequent(listId: String): List<String> =
        (pb.send("GET", "api/hearth/frequent", query = mapOf("list" to listId)) as? kotlinx.serialization.json.JsonArray)
            ?.mapNotNull { (it as? kotlinx.serialization.json.JsonObject)?.str("name")?.ifBlank { null } }.orEmpty()

    /** Tells the household's phones that someone is at the shop; null when sent, else why not. */
    suspend fun atShop(listId: String): String? {
        val r = pb.hearth("at-shop", buildJsonObject { put("list", listId) }) as? kotlinx.serialization.json.JsonObject
        return if (r?.get("sent")?.toString() == "true") null else r?.str("why")?.ifBlank { null } ?: "Not sent"
    }
}
