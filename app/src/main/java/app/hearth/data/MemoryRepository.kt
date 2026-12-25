package app.hearth.data

import app.hearth.data.remote.PocketBase
import app.hearth.data.remote.PocketBase.Companion.quote
import app.hearth.data.remote.str
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * What the household remembers about its recipes (server/hearth/memory.go):
 * everyone's thumbs, when each was cooked, and the notes for next time.
 */
class MemoryRepository(private val pb: PocketBase) {
    /** Every recipe that was cooked or rated, by recipe id. */
    fun all(): Flow<Map<String, Memory>> = pb.observe("cookings", "recipe_ratings") {
        pb.send("GET", "api/hearth/memory")
            ?.let { pb.json.decodeFromJsonElement(MapSerializer(String.serializer(), Memory.serializer()), it) }.orEmpty()
    }

    /** Each time a recipe was cooked, the latest first. */
    fun cookings(recipeId: String): Flow<List<PastCooking>> = pb.observe("cookings") {
        pb.list("cookings", "recipe = ${quote(recipeId)}", "-day,-created")
            .map { PastCooking(it.str("id"), it.str("user"), it.str("day"), it.str("note")) }
    }

    /** Your own thumb: "up", "down", or "" to take it back. */
    suspend fun rate(recipeId: String, verdict: String) {
        pb.hearth("recipes/$recipeId/rate", buildJsonObject { put("verdict", verdict) })
    }

    /**
     * Remembers that you cooked it today; again the same day only changes the
     * thumb or note that's given. Returns the points earned, or null when it
     * was already counted today.
     */
    suspend fun cooked(recipeId: String, verdict: String? = null, note: String? = null): Int? {
        val o = pb.hearth("recipes/$recipeId/cooked", buildJsonObject {
            verdict?.let { put("verdict", it) }
            note?.let { put("note", it) }
        })?.jsonObject ?: return null
        if (o["already"]?.jsonPrimitive?.content == "true") return null
        return o["points"]?.jsonPrimitive?.content?.toIntOrNull()
    }

    suspend fun setNote(cookingId: String, note: String) {
        pb.update("cookings", cookingId, buildJsonObject { put("note", note.trim()) })
    }

    suspend fun forget(cookingId: String) = pb.delete("cookings", cookingId)

    companion object {
        /** How long ago a day was: "yesterday", "3 weeks ago". The server says it the same way. */
        fun agoInWords(day: String, today: LocalDate = LocalDate.now()): String {
            val then = runCatching { LocalDate.parse(day) }.getOrNull() ?: return ""
            val days = ChronoUnit.DAYS.between(then, today)
            return when {
                days <= 0 -> "today"
                days == 1L -> "yesterday"
                days < 14 -> "$days days ago"
                days < 60 -> "${days / 7} weeks ago"
                days < 365 -> "${days / 30} months ago"
                days < 730 -> "over a year ago"
                else -> "${days / 365} years ago"
            }
        }
    }
}

@Serializable
data class Memory(
    /** The day it was last cooked; "" for never. */
    val last: String = "",
    /** On how many days it was cooked. */
    val times: Int = 0,
    val up: List<String> = emptyList(),
    val down: List<String> = emptyList(),
    /** More people like it than don't. */
    val favourite: Boolean = false,
) {
    fun verdictOf(uid: String): String = if (uid in up) "up" else if (uid in down) "down" else ""
}

/** One time someone cooked a recipe, with their note for next time. */
data class PastCooking(val id: String, val user: String, val day: String, val note: String)
