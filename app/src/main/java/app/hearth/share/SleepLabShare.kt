package app.hearth.share

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.UriMatcher
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.util.Log
import app.hearth.HearthApp
import app.hearth.data.model.Recipe
import app.hearth.data.remote.ApiException
import app.hearth.data.remote.PocketBase
import app.hearth.data.remote.PocketBase.Companion.quote
import app.hearth.data.remote.str
import app.hearth.data.remote.time
import app.hearth.data.remote.toRecipe
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Lets SleepLab, a sleep and health app on the same phone, read what the
 * household cooked and which recipes are in the book. Read-only, and only for
 * the app signed with SleepLab's own key: any other app is refused.
 *
 * - `content://app.hearth.share/cooked?since=<ms>`: id, title, at, mine
 * - `content://app.hearth.share/recipes`: id, title, level, groups, main
 *
 * When it can't answer, the cursor is empty and its extras say why ([ERROR]).
 */
class SleepLabShare : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor {
        if (!isSleepLab(context!!, callingPackage)) throw SecurityException("Hearth only shares with SleepLab.")
        val cooked = when (MATCHER.match(uri)) {
            COOKED -> true
            RECIPES -> false
            else -> throw IllegalArgumentException("Unknown address: $uri")
        }
        val out = MatrixCursor(if (cooked) COOKED_COLUMNS else RECIPE_COLUMNS)
        fun failed(why: String) = out.apply { extras = Bundle().apply { putString(ERROR, why) } }
        val pb = (context!!.applicationContext as HearthApp).awaitContainer()?.pb ?: return failed(UNREACHABLE)
        val user = pb.user.value ?: return failed(SIGNED_OUT)
        val hid = user.household ?: return failed(SIGNED_OUT)
        return try {
            // The other app waits for this on a background thread.
            runBlocking {
                withTimeout(TIMEOUT_MS) {
                    if (cooked) cooked(pb, hid, user.id, uri.getQueryParameter("since")?.toLongOrNull() ?: 0).forEach { out.addRow(arrayOf<Any>(it.id, it.title, it.at, if (it.mine) 1 else 0)) }
                    else dishes(pb, hid).forEach { out.addRow(arrayOf<Any>(it.id, it.title, it.level, it.groups.joinToString(","), if (it.main) 1 else 0)) }
                }
            }
            out
        } catch (e: ApiException) {
            Log.w("Hearth", "Sharing with SleepLab", e)
            failed(if (e.status == 401) SIGNED_OUT else UNREACHABLE)
        } catch (e: TimeoutCancellationException) {
            failed(UNREACHABLE)
        }
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri = throw UnsupportedOperationException("Read-only")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?): Int = throw UnsupportedOperationException("Read-only")
    override fun delete(uri: Uri, selection: String?, args: Array<String>?): Int = throw UnsupportedOperationException("Read-only")

    data class Cooked(val id: String, val title: String, val at: Long, val mine: Boolean)
    data class Dish(val id: String, val title: String, val level: String, val groups: Set<String>, val main: Boolean)

    companion object {
        const val AUTHORITY = "app.hearth.share"
        const val ERROR = "error"
        const val SIGNED_OUT = "signed_out"
        const val UNREACHABLE = "unreachable"
        private const val TIMEOUT_MS = 25_000L
        private val COOKED_COLUMNS = arrayOf("id", "title", "at", "mine")
        private val RECIPE_COLUMNS = arrayOf("id", "title", "level", "groups", "main")
        private const val COOKED = 1
        private const val RECIPES = 2
        private val MATCHER = UriMatcher(UriMatcher.NO_MATCH).apply {
            addURI(AUTHORITY, "cooked", COOKED)
            addURI(AUTHORITY, "recipes", RECIPES)
        }

        private const val SLEEPLAB = "app.sleeplab"

        /** SHA-256 of the certificate SleepLab is signed with. Public, like every app's certificate. */
        private const val SLEEPLAB_CERT = "809bbcd66de5402334c9895b6360b02e94a3dd111f178022f0923412635521b5"

        /** Android vouches for the caller's package name; the certificate says who made it. */
        internal fun isSleepLab(context: Context, caller: String?, cert: String = SLEEPLAB_CERT): Boolean {
            if (caller != SLEEPLAB) return false
            val signers = try {
                context.packageManager.getPackageInfo(caller, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
            val signer = signers?.singleOrNull() ?: return false
            return MessageDigest.getInstance("SHA-256").digest(signer.toByteArray()).joinToString("") { "%02x".format(it) } == cert
        }

        private val STORED: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)

        /** What anyone in the household marked as cooked, from the activity log. */
        internal suspend fun cooked(pb: PocketBase, hid: String, uid: String, since: Long): List<Cooked> = pb.list(
            "activity",
            "household = ${quote(hid)} && kind = \"cooked\" && created >= ${quote(STORED.format(Instant.ofEpochMilli(since.coerceAtLeast(0))))}",
            "created",
        ).map { Cooked(it.str("id"), it.str("label"), it.time("created"), it.str("user") == uid) }

        /** The recipe book with Hearth's own health rating of each recipe. */
        internal suspend fun dishes(pb: PocketBase, hid: String): List<Dish> {
            val rated = pb.send("GET", "api/hearth/health") as? JsonObject
            return pb.list("recipes", "household = ${quote(hid)}", "title").map { o ->
                val r = o.toRecipe { null }
                val h = rated?.get(r.id) as? JsonObject
                Dish(r.id, r.title, h?.str("level").orEmpty().ifBlank { "sometimes" }, groups(r, h), forDinner(r.tags))
            }
        }

        /** Hearth's reasons for a rating (server/hearth/health.go), as food groups. */
        private val REASONS = mapOf(
            "lots of vegetables" to "veg", "some vegetables" to "veg", "beans or lentils" to "legumes", "whole grains" to "wholegrain", "fish" to "fish",
            "red meat" to "meat", "processed meat" to "processed", "deep-fried" to "fried", "sweet" to "sweet",
        )
        private val PROTEIN = Regex(
            """\b(eggs?|ei|eier|chicken|turkey|hähnchen\w*|hühner\w*|huhn|pute\w*|puten\w*|tofu|tempeh|yogh?urt|joghurt|skyr|quark|topfen|cottage cheese|halloumi|feta)\b""",
            RegexOption.IGNORE_CASE,
        )

        internal fun groups(r: Recipe, health: JsonObject?): Set<String> = buildSet {
            for (key in listOf("good", "watch")) (health?.get(key) as? JsonArray).orEmpty().forEach { e ->
                (e as? JsonPrimitive)?.content?.let(REASONS::get)?.let(::add)
            }
            if ((r.ingredients.map { it.name } + r.title).any(PROTEIN::containsMatchIn)) add("protein")
        }

        /** Leaves out desserts, bakes, drinks and breakfasts, like the meal plan (forDinner in health.go). */
        internal fun forDinner(tags: List<String>): Boolean {
            val t = tags.map { it.lowercase() }.toSet()
            if (t.any { it in setOf("dessert", "baking", "sweet", "snack", "drink", "drinks", "cake") }) return false
            return t.none { it == "breakfast" || it == "brunch" } || t.any { it in setOf("dinner", "lunch", "main", "supper") }
        }
    }
}
