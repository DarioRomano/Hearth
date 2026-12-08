package app.hearth.data

import app.hearth.data.model.Ingredient
import app.hearth.data.model.ListItem
import app.hearth.data.model.ShoppingList
import app.hearth.domain.ListMerge
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class ShoppingRepository(private val db: FirebaseFirestore) {
    private val paths = Paths(db)

    fun lists(hid: String, uid: String): Flow<List<ShoppingList>> =
        visibleTo(paths.lists(hid), uid).map { docs ->
            docs.map { it.toShoppingList() }.sortedByDescending { it.updatedAt }
        }

    fun list(hid: String, listId: String): Flow<ShoppingList?> =
        paths.lists(hid).document(listId).observe().map { it?.toShoppingList() }

    fun items(hid: String, listId: String): Flow<List<ListItem>> =
        paths.items(hid, listId).orderBy("createdAt", Query.Direction.ASCENDING).observe()
            .map { docs -> docs.map { it.toListItem() } }

    suspend fun createList(hid: String, uid: String, name: String, shared: Boolean): String {
        val ref = paths.lists(hid).document()
        ref.set(
            mapOf(
                "name" to name.trim(),
                "ownerId" to uid,
                "shared" to shared,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        ).logFailures()
        return ref.id
    }

    suspend fun updateList(hid: String, listId: String, name: String, shared: Boolean) {
        paths.lists(hid).document(listId).update(
            mapOf("name" to name.trim(), "shared" to shared, "updatedAt" to FieldValue.serverTimestamp()),
        ).await()
    }

    suspend fun deleteList(hid: String, listId: String) {
        val items = paths.items(hid, listId).get().await()
        items.documents.chunked(400).forEach { chunk ->
            db.runBatch { batch -> chunk.forEach { batch.delete(it.reference) } }.await()
        }
        paths.lists(hid).document(listId).delete().await()
    }

    suspend fun addItem(hid: String, listId: String, uid: String, name: String, quantity: String) {
        addIngredients(hid, listId, uid, listOf(Ingredient(quantity, name)), recipeTitle = null)
    }

    /** Adds ingredients, merging into items that are already on the list. */
    suspend fun addIngredients(
        hid: String,
        listId: String,
        uid: String,
        ingredients: List<Ingredient>,
        recipeTitle: String?,
    ) {
        val existing = paths.items(hid, listId).get().await().documents.map { it.toListItem() }
        val plan = ListMerge.plan(existing, ingredients, recipeTitle)
        db.runBatch { batch ->
            plan.updates.forEach { u ->
                batch.update(
                    paths.items(hid, listId).document(u.itemId),
                    mapOf("quantity" to u.quantity, "recipeTitle" to u.recipeTitle),
                )
            }
            plan.inserts.forEach { ins ->
                batch.set(
                    paths.items(hid, listId).document(),
                    mapOf(
                        "name" to ins.name,
                        "quantity" to ins.quantity,
                        "checked" to false,
                        "addedBy" to uid,
                        "recipeTitle" to ins.recipeTitle,
                        "createdAt" to FieldValue.serverTimestamp(),
                    ),
                )
            }
            batch.update(paths.lists(hid).document(listId), "updatedAt", FieldValue.serverTimestamp())
        }.await()
    }

    suspend fun updateItem(hid: String, listId: String, itemId: String, name: String, quantity: String) {
        paths.items(hid, listId).document(itemId)
            .update(mapOf("name" to name.trim(), "quantity" to quantity.trim())).await()
    }

    suspend fun setChecked(hid: String, listId: String, itemId: String, checked: Boolean) {
        paths.items(hid, listId).document(itemId).update("checked", checked).await()
    }

    suspend fun deleteItem(hid: String, listId: String, itemId: String) {
        paths.items(hid, listId).document(itemId).delete().await()
    }

    suspend fun clearChecked(hid: String, listId: String) {
        val checked = paths.items(hid, listId).whereEqualTo("checked", true).get().await()
        db.runBatch { batch -> checked.documents.forEach { batch.delete(it.reference) } }.await()
    }
}
