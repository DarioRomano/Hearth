package app.hearth.data

import app.hearth.data.remote.PocketBase
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** The Haku & Milo game (server/hearth/game.go works it out; this reads it). */
class GameRepository(private val pb: PocketBase) {
    fun game(): Flow<Game?> = pb.observe("activity", "users") {
        pb.send("GET", "api/hearth/game")?.let { pb.json.decodeFromJsonElement(Game.serializer(), it) }
    }

    /** Bongo Haku ("haku") or cuddle Milo ("milo"); returns the points earned. */
    suspend fun pet(cat: String): Int =
        pb.hearth("pets/$cat")?.jsonObject?.get("points")?.jsonPrimitive?.content?.toIntOrNull() ?: 0

    /** Returns the points earned, or null when it was already counted today. */
    suspend fun cooked(recipeId: String): Int? {
        val o = pb.hearth("recipes/$recipeId/cooked")?.jsonObject ?: return null
        if (o["already"]?.jsonPrimitive?.content == "true") return null
        return o["points"]?.jsonPrimitive?.content?.toIntOrNull()
    }

    /** A new key for a TV dashboard (PiDash), or null after disconnecting it. */
    suspend fun dashboardToken(off: Boolean = false): String? =
        pb.hearth("dashboard-token", buildJsonObject { put("off", off) })?.jsonObject?.get("token")?.jsonPrimitive?.content
            ?.ifBlank { null }

    val serverUrl: String get() = pb.serverUrl
}

@Serializable
data class Game(
    val household: String = "",
    val members: List<GameMember> = emptyList(),
    val quests: List<Quest> = emptyList(),
    val pets: Map<String, PetMood> = emptyMap(),
    val toys: List<Toy> = emptyList(),
    val achievements: List<Achievement> = emptyList(),
    val feed: List<FeedItem> = emptyList(),
    val questsDone: Int = 0,
    val tv: Boolean = false,
    val totalPoints: Int = 0,
)

@Serializable
data class GameMember(
    val id: String, val name: String, val xp: Int = 0, val level: Int = 1, val title: String = "",
    val levelFrom: Int = 0, val levelTo: Int = 30, val weekPoints: Int = 0, val days: List<Int> = emptyList(),
    val streak: Int = 0, val bestStreak: Int = 0,
)

@Serializable
data class Quest(
    val id: String, val title: String, val desc: String, val perMember: Boolean = false,
    val pets: List<String> = emptyList(), val treat: String = "", val progress: Int = 0, val goal: Int = 1, val done: Boolean = false,
)

@Serializable
data class PetMood(val name: String, val mood: String, val line: String, val happiness: Int = 0, val treats: Int = 0, val fan: String? = null)

@Serializable
data class Toy(val id: String, val pet: String, val name: String, val desc: String, val treats: Int, val unlocked: Boolean)

@Serializable
data class Achievement(val id: String, val title: String, val desc: String, val by: List<String> = emptyList())

@Serializable
data class FeedItem(val who: String, val kind: String, val label: String = "", val points: Int = 0, val at: String = "")
