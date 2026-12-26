package app.hearth.data

import app.hearth.data.model.Friend
import app.hearth.data.model.SentRecipe
import app.hearth.data.remote.PocketBase
import app.hearth.data.remote.PocketBase.Companion.quote
import app.hearth.data.remote.str
import app.hearth.data.remote.strings
import app.hearth.data.remote.toRecipe
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Swapping recipes with other households on the same server
 * (server/hearth/friends.go). Nothing else is shared between them.
 */
class FriendsRepository(private val pb: PocketBase) {
    fun friends(): Flow<List<Friend>> = pb.observe("friendships") {
        (pb.send("GET", "api/hearth/friends") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map(::toFriend)
    }

    /** Recipes other households sent, waiting to be kept or turned down. */
    fun waiting(hid: String): Flow<List<SentRecipe>> = pb.observe("sent_recipes") {
        pb.list("sent_recipes", "household = ${quote(hid)}", "-created").map { o ->
            SentRecipe(o.toRecipe { file -> pb.fileUrl(o, file) }, fromName = o.str("from_name"), sender = o.str("sender"))
        }
    }

    /** A code for another household to connect with. It works once, for a week. */
    suspend fun makeCode(): String = (pb.hearth("friends/code") as JsonObject).str("code")

    suspend fun connect(code: String): Friend =
        toFriend(pb.hearth("friends/connect", buildJsonObject { put("code", code) }) as JsonObject)

    suspend fun disconnect(friendId: String) { pb.hearth("friends/$friendId/disconnect") }

    suspend fun send(recipeId: String, friendId: String) {
        pb.hearth("recipes/$recipeId/send", buildJsonObject { put("to", friendId) })
    }

    /** Puts a sent recipe into the household's own book; returns the new recipe's id. */
    suspend fun keep(sentId: String): String = (pb.hearth("sent/$sentId/keep") as JsonObject).str("id")

    suspend fun turnDown(sentId: String) = pb.delete("sent_recipes", sentId)

    private fun toFriend(o: JsonObject) = Friend(o.str("id"), o.str("name"), o.strings("people"))
}
