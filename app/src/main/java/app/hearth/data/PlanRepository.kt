package app.hearth.data

import app.hearth.data.remote.ApiException
import app.hearth.data.remote.PocketBase
import app.hearth.data.remote.PocketBase.Companion.quote
import app.hearth.data.remote.str
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * The household's meal plan (server/hearth/plan.go works the week out:
 * ratings, how it adds up, hints and lighter alternatives; this reads it and
 * makes the changes: suggesting, voting, picking).
 */
class PlanRepository(private val pb: PocketBase) {
    fun plan(from: LocalDate): Flow<Plan?> = pb.observe("meals", "meal_votes", "recipes", "cookings", "recipe_ratings") {
        pb.send("GET", "api/hearth/plan", query = mapOf("from" to from.toString()))
            ?.let { pb.json.decodeFromJsonElement(Plan.serializer(), it) }
    }

    /** Every recipe's rating, by recipe id. */
    fun health(): Flow<Map<String, Health>> = pb.observe("recipes") {
        pb.send("GET", "api/hearth/health")
            ?.let { pb.json.decodeFromJsonElement(MapSerializer(String.serializer(), Health.serializer()), it) }.orEmpty()
    }

    suspend fun suggest(hid: String, uid: String, day: String, title: String, recipeId: String? = null): String =
        pb.create("meals", buildJsonObject {
            put("household", hid); put("added_by", uid); put("day", day); put("title", title.trim()); put("recipe", recipeId.orEmpty())
        }).str("id")

    /** Picks (or unpicks) a meal; says what it earned. */
    suspend fun pick(mealId: String, picked: Boolean = true): PickResult =
        pb.hearth("plan/pick", buildJsonObject { put("meal", mealId); put("picked", picked) })
            ?.let { pb.json.decodeFromJsonElement(PickResult.serializer(), it) } ?: PickResult()

    /** Puts a lighter recipe on the plan instead of a meal, or on an open day, picked. */
    suspend fun swap(recipeId: String, instead: String?, day: String?): PickResult =
        pb.hearth("plan/swap", buildJsonObject { put("recipe", recipeId); put("instead", instead.orEmpty()); put("day", day.orEmpty()) })
            ?.let { pb.json.decodeFromJsonElement(PickResult.serializer(), it) } ?: PickResult()

    /** Votes for a meal, or takes the vote back. */
    suspend fun toggleVote(hid: String, uid: String, meal: PlanMeal) {
        if (uid in meal.votes) {
            pb.list("meal_votes", "meal = ${quote(meal.id)} && user = ${quote(uid)}").forEach { pb.delete("meal_votes", it.str("id")) }
        } else {
            pb.create("meal_votes", buildJsonObject { put("household", hid); put("meal", meal.id); put("user", uid) })
        }
    }

    suspend fun remove(mealId: String) = pb.delete("meals", mealId)

    /**
     * What the week's dinners still need, to check before it goes on a list: worked out by
     * the server (server/hearth/weekshop.go), and again whenever something it depends on
     * changes. [listId] is null for a list that isn't made yet; [people] says how many to shop
     * for, by meal, where it isn't who's home (0 leaves the dinner out).
     */
    fun weekShop(from: String, listId: String?, people: Map<String, Int>): Flow<Result<WeekShop>> =
        pb.observe("meals", "meal_votes", "recipes", "pantry", "events", "items") {
            try {
                val answer = pb.hearth("plan/shop/preview", buildJsonObject {
                    put("from", from); put("list", listId.orEmpty())
                    putJsonObject("people") { people.forEach { (meal, n) -> put(meal, n) } }
                })
                Result.success(pb.json.decodeFromJsonElement(WeekShop.serializer(), answer!!))
            } catch (e: ApiException) {
                // The list may be gone; otherwise the server is older than the app.
                Result.failure(if (e.status == 404 && !e.message.orEmpty().startsWith("List")) ApiException(404, "Update Hearth on your NAS first: this needs a newer version.") else e)
            }
        }

    /** Puts what was ticked on a list, merged with what's on it. */
    suspend fun shop(from: String, listId: String, items: List<WeekItem>) {
        pb.hearth("plan/shop", buildJsonObject {
            put("from", from); put("list", listId)
            put("items", pb.json.encodeToJsonElement(ListSerializer(WeekItem.serializer()), items))
        })
    }

    /** The household's own rating for a recipe; "" lets Hearth work it out. */
    suspend fun setHealth(recipeId: String, level: String) {
        pb.update("recipes", recipeId, buildJsonObject { put("health", JsonPrimitive(level)) })
    }

    companion object {
        fun mondayOf(day: LocalDate): LocalDate = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    }
}

@Serializable
data class Health(
    val level: String = "sometimes",
    val good: List<String> = emptyList(),
    val watch: List<String> = emptyList(),
    val manual: Boolean = false,
    val score: Int = 0,
)

@Serializable
data class PlanMeal(
    val id: String,
    val title: String,
    val recipe: String? = null,
    val note: String? = null,
    val addedBy: String = "",
    val picked: Boolean = false,
    val votes: List<String> = emptyList(),
    val health: Health? = null,
)

@Serializable
data class PlanDay(
    val date: String, val meals: List<PlanMeal> = emptyList(), val chosen: String = "",
    /** Who's away that day (from the calendar). */
    val away: List<String> = emptyList(),
) {
    val chosenMeal: PlanMeal? get() = meals.firstOrNull { it.id == chosen }
}

@Serializable
data class Alternative(
    val recipe: String, val title: String, val level: String, val why: String = "",
    /** The household gave it a thumbs up. */
    val favourite: Boolean = false,
)

@Serializable
data class Hint(
    val id: String,
    val tone: String,
    val text: String,
    val meals: List<String> = emptyList(),
    val tips: List<String> = emptyList(),
    val alternatives: List<Alternative> = emptyList(),
    val instead: String? = null,
)

@Serializable
data class PlanSummary(
    val planned: Int = 0, val everyday: Int = 0, val sometimes: Int = 0, val treat: Int = 0,
    val redMeat: Int = 0, val fish: Int = 0, val legumes: Int = 0, val unrated: Int = 0,
)

@Serializable
data class PickResult(val meal: String? = null, val points: Int = 0, val paws: Int = 0, val bonuses: List<String> = emptyList()) {
    /** What it earned, in words; "" for nothing. */
    val earned: String
        get() = (listOfNotNull(paws.takeIf { it > 0 }?.let { "+$it paw points for the cats" }) + bonuses).joinToString(". ")
}

/** How the week's plan is doing on its paw-point bonuses. */
@Serializable
data class WeekGoals(
    val picked: Int = 0, val treats: Int = 0, val everyday: Int = 0, val balanced: Boolean = false,
    val fish: Boolean = false, val beans: Boolean = false, val fishBeans: Boolean = false,
    val balancedPaws: Int = 15, val fishBeansPaws: Int = 5, val swapPaws: Int = 5, val everydayPaws: Int = 3,
)

@Serializable
data class Plan(
    val from: String,
    val days: List<PlanDay> = emptyList(),
    val summary: PlanSummary = PlanSummary(),
    val hints: List<Hint> = emptyList(),
    val ideas: List<Alternative> = emptyList(),
    val goals: WeekGoals = WeekGoals(),
)

/** A dinner the week's shopping is for. */
@Serializable
data class ShopMeal(
    val id: String,
    val date: String,
    val title: String,
    /** How many the recipe is written for; 0 when it doesn't say. */
    val serves: Int = 0,
    /** How many to shop for; 0 leaves the dinner out. */
    val people: Int = 0,
    /** How many of the household are home, and who isn't (from the calendar). */
    val home: Int = 0,
    val away: List<String> = emptyList(),
)

/** One thing the week needs, added up over its dinners. */
@Serializable
data class WeekItem(
    val key: String,
    val name: String,
    val quantity: String = "",
    val aisle: String = "",
    val recipes: List<String> = emptyList(),
    /** "buy", "home" (a staple in stock) or "listed" (put on the list before). */
    val state: String = "buy",
) {
    /** Whether it goes on the list: as ticked or unticked by hand, or else only what's to buy. */
    fun ticked(byHand: Map<String, Boolean>): Boolean = byHand[key] ?: (state == "buy")
}

@Serializable
data class WeekShop(val meals: List<ShopMeal> = emptyList(), val items: List<WeekItem> = emptyList())

/** What each rating is called: a nudge, not a verdict. */
val LEVEL_NAMES = mapOf("everyday" to "Everyday", "sometimes" to "Now and then", "treat" to "Treat")
