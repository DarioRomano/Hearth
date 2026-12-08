package app.hearth.data

import app.hearth.data.model.PantryItem
import app.hearth.domain.Names
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

/**
 * The household's staples. Each item's document id is derived from its name,
 * so flagging "Eggs" twice (or "egg" from another phone) is the same item.
 */
class PantryRepository(db: FirebaseFirestore) {
    private val paths = Paths(db)

    fun pantry(hid: String): Flow<List<PantryItem>> =
        paths.pantry(hid).observe().map { docs ->
            docs.map { it.toPantryItem() }.sortedBy { it.name.lowercase() }
        }

    suspend fun addStaple(hid: String, name: String) {
        paths.pantry(hid).document(Names.docId(name))
            .set(mapOf("name" to name.trim()), SetOptions.merge()).await()
    }

    /** Marks [name] as run out, creating the staple if it is new. */
    suspend fun flagRanOut(hid: String, uid: String, name: String) {
        paths.pantry(hid).document(Names.docId(name)).set(
            mapOf(
                "name" to name.trim(),
                "outOfStock" to true,
                "flaggedBy" to uid,
                "flaggedAt" to FieldValue.serverTimestamp(),
            ),
            SetOptions.merge(),
        ).await()
    }

    suspend fun markRestocked(hid: String, itemId: String) {
        paths.pantry(hid).document(itemId).update(
            mapOf("outOfStock" to false, "flaggedBy" to null, "flaggedAt" to null),
        ).await()
    }

    /** Called when an item is ticked off a list: if it is a flagged staple, it's back in stock. */
    suspend fun markBoughtByName(hid: String, name: String) {
        val ref = paths.pantry(hid).document(Names.docId(name))
        val snapshot = ref.get().await()
        if (snapshot.exists() && snapshot.getBoolean("outOfStock") == true) {
            markRestocked(hid, ref.id)
        }
    }

    suspend fun delete(hid: String, itemId: String) {
        paths.pantry(hid).document(itemId).delete().await()
    }
}
