package app.hearth.data

import app.hearth.data.remote.ApiException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLDecoder
import java.util.concurrent.TimeUnit
import app.hearth.data.remote.PocketBase
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** The Haku & Milo game (server/hearth/game.go works it out; this reads it). */
class GameRepository(private val pb: PocketBase) {
    // Purchases spend paw points; the household holds what the cats wear.
    fun game(): Flow<Game?> = pb.observe("activity", "users", "purchases", "households") {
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

    /** Buys something for the cats with paw points. */
    suspend fun buy(item: String) {
        pb.hearth("shop/buy", buildJsonObject { put("item", item) })
    }

    /** Puts an outfit on a cat or gives it a favourite toy; an empty item takes it off. */
    suspend fun wear(cat: String, item: String, kind: String? = null) {
        pb.hearth("shop/wear", buildJsonObject { put("cat", cat); put("item", item); kind?.let { put("kind", it) } })
    }

    /**
     * Connects the TV whose code was scanned: makes a key for it here and
     * hands PiDash this Hearth's address and that key, with the code from
     * the screen. Returns the household's name, as PiDash saw it.
     */
    suspend fun pairTv(link: TvLink): String {
        val key = dashboardToken() ?: throw ApiException(0, "Hearth didn't make a key for the TV. Try again.")
        val body = buildJsonObject { put("code", link.code); put("url", pb.serverUrl); put("key", key) }.toString()
        val request = Request.Builder().url(link.at.trimEnd('/') + "/api/hearth/pair")
            .post(body.toRequestBody("application/json".toMediaType())).build()
        return withContext(Dispatchers.IO) {
            try {
                tvHttp.newCall(request).execute().use { r ->
                    val text = r.body.string()
                    if (!r.isSuccessful) throw ApiException(r.code, text.trim().ifBlank { "The TV said no (${r.code})." })
                    (pb.json.parseToJsonElement(text) as? JsonObject)?.get("household")?.jsonPrimitive?.content.orEmpty()
                }
            } catch (e: ApiException) {
                throw e
            } catch (e: IOException) {
                throw ApiException(0, "Can't reach the TV at ${link.at}. Check that the phone is on the same Wi-Fi as the TV.")
            }
        }
    }

    private val tvHttp = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(40, TimeUnit.SECONDS).build()
}

/** What the code on the TV holds: where PiDash is on the home network, and a one-time code. */
data class TvLink(val at: String, val code: String) {
    companion object {
        /** Reads "hearth://pair-tv?at=http://192.168.1.50:8080&code=ABCDEFGHJK"; null for anything else. */
        fun parse(text: String): TvLink? {
            val t = text.trim()
            if (!t.startsWith("hearth://pair-tv?")) return null
            val query = t.substringAfter('?').split('&').associate {
                URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
            }
            val at = query["at"].orEmpty()
            val code = query["code"].orEmpty()
            if (!Regex("^https?://[^/?#\\s]+$").matches(at) || !Regex("^[A-Za-z0-9]{6,16}$").matches(code)) return null
            return TvLink(at, code)
        }
    }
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
    val paws: Paws = Paws(),
    val shop: List<ShopItem> = emptyList(),
    /** cat -> what it wears and plays with */
    val wardrobe: Map<String, Worn>? = null,
    /** How last week went; null before there was one. */
    val recap: Recap? = null,
)

/** Last week in a few numbers (server/hearth/more.go). */
@Serializable
data class Recap(
    val week: String = "", val dinners: Int = 0, val everyday: Int = 0, val treats: Int = 0, val healthiest: String? = null,
    val cooked: Int = 0, val bought: Int = 0, val ranOut: Int = 0, val points: Int = 0, val paws: Int = 0,
    val star: String? = null, val starPoints: Int = 0,
)

/** Paw points: earned by planning healthy dinners, spent on the cats. */
@Serializable
data class Paws(val balance: Int = 0, val earned: Int = 0, val spent: Int = 0, val week: Int = 0)

@Serializable
data class ShopItem(
    val id: String, val kind: String, val name: String, val desc: String = "", val price: Int = 0,
    val owned: Boolean = false, val wornBy: String? = null,
)

@Serializable
data class Worn(val outfit: String = "", val toy: String = "")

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
data class FeedItem(val who: String, val kind: String, val label: String = "", val points: Int = 0, val paws: Int = 0, val at: String = "")
