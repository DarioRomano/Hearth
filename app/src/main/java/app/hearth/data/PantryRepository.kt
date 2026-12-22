package app.hearth.data

import app.hearth.data.model.PantryItem
import app.hearth.data.remote.PocketBase
import app.hearth.data.remote.PocketBase.Companion.quote
import app.hearth.data.remote.str
import app.hearth.data.remote.toPantryItem
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The household's staples. The server matches names loosely, so flagging
 * "Eggs" twice (or "egg" from another phone) is the same item.
 */
class PantryRepository(private val pb: PocketBase) {
    fun pantry(hid: String): Flow<List<PantryItem>> = pb.observe("pantry") {
        pb.list("pantry", "household = ${quote(hid)}").map { it.toPantryItem() }.sortedBy { it.name.lowercase() }
    }

    /** Adds a staple; its id. */
    suspend fun addStaple(hid: String, name: String): String =
        pb.hearth("pantry/staple", buildJsonObject { put("name", name.trim()) })?.let { (it as? kotlinx.serialization.json.JsonObject)?.str("id") }.orEmpty()

    /** Marks [name] as run out, creating the staple if it is new. */
    suspend fun flagRanOut(hid: String, uid: String, name: String) {
        pb.hearth("pantry/flag", buildJsonObject { put("name", name.trim()) })
    }

    suspend fun markRestocked(hid: String, itemId: String) {
        pb.update("pantry", itemId, buildJsonObject {
            put("out_of_stock", false); put("flagged_by", ""); put("flagged_at", "")
        })
    }

    /** Called when an item is ticked off a list: if it is a flagged staple, it's back in stock. */
    suspend fun markBoughtByName(hid: String, name: String) {
        pb.hearth("pantry/bought", buildJsonObject { put("name", name.trim()) })
    }

    suspend fun delete(hid: String, itemId: String) = pb.delete("pantry", itemId)

    /** Another emoji for a staple. */
    suspend fun setIcon(itemId: String, icon: String) {
        pb.update("pantry", itemId, buildJsonObject { put("icon", icon.trim()) })
    }
}
