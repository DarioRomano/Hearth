package app.hearth.data

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import app.hearth.MainActivity
import app.hearth.R
import app.hearth.data.remote.ApiException
import app.hearth.data.remote.PocketBase
import app.hearth.data.remote.str
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** How this phone gets the household's news. */
enum class NewsMode {
    Off,
    /** Asks the NAS about every quarter of an hour. */
    NowAndThen,
    /** Keeps a connection to the NAS open (NewsService). */
    RightAway,
}

/** Something the household's phones are told: "Alex is at the shop". */
data class NewsItem(val id: String, val kind: String, val title: String, val body: String, val open: String, val at: Long)

/**
 * The household's news as notifications, fetched straight from the NAS: no
 * other app or service in between. The server only gives a phone its own
 * household's news.
 */
class News(private val context: Context, private val pb: PocketBase) {
    private val prefs = context.getSharedPreferences("news", Context.MODE_PRIVATE)
    private val showing = Mutex()

    private val _mode = MutableStateFlow(
        NewsMode.entries.firstOrNull { it.name == prefs.getString("mode", null) } ?: NewsMode.Off,
    )
    val mode: StateFlow<NewsMode> = _mode.asStateFlow()

    /** What stands in the way of getting news, for the Household page; null when all is well. */
    private val _problem = MutableStateFlow<String?>(null)
    val problem: StateFlow<String?> = _problem.asStateFlow()

    /** Whether to ask for news at all: it's on, and someone in a household is signed in. */
    val wanted: Boolean get() = _mode.value != NewsMode.Off && pb.user.value?.household != null

    /** Whether to keep the connection open. */
    val listens: Boolean get() = wanted && _mode.value == NewsMode.RightAway
    val listening: Flow<Boolean> = combine(_mode, pb.user) { _, _ -> listens }.distinctUntilChanged()

    /** When the NAS last answered, to tell a connection that works from one that only looks open. */
    @Volatile var lastAnswer = 0L
        private set

    fun setMode(mode: NewsMode) {
        // Turned on: start from now, not from what happened while it was off.
        if (_mode.value == NewsMode.Off) prefs.edit { remove("cursor") }
        prefs.edit { putString("mode", mode.name) }
        _mode.value = mode
        if (mode != NewsMode.Off) makeChannels(context) // so Android's settings list them already
        _problem.value = null
    }

    /** Tells the NAS this phone no longer listens, so "at the shop" doesn't count on it. */
    suspend fun tellOff() {
        pb.hearth("news/off")
    }

    /** Signed out: nothing of the old account stays on the phone. */
    fun forget() {
        prefs.edit { remove("cursor"); remove("shown"); remove("refreshed") }
        lastAnswer = 0
        _problem.value = null
        val manager = NotificationManagerCompat.from(context)
        manager.activeNotifications.filter { it.id == NEWS_ID }.forEach { manager.cancel(it.tag, it.id) }
    }

    /**
     * Fetches what's new and shows it. With [waitSeconds] the server answers
     * as soon as there's something, or after that long.
     */
    suspend fun fetch(waitSeconds: Int = 0) {
        keepSignedIn()
        val me = pb.user.value?.id
        val cursor = prefs.getString("cursor", "").orEmpty()
        val answer = try {
            pb.poll("api/hearth/news", mapOf("after" to cursor, "wait" to waitSeconds.toString()))?.jsonObject
        } catch (e: ApiException) {
            if (e.status == 404) _problem.value = "The NAS needs a newer Hearth for this. Update it in DSM's Package Center."
            throw e
        } ?: return
        lastAnswer = System.currentTimeMillis()
        _problem.value = null
        // Turned off, signed out or someone else signed in while waiting for the answer.
        if (!wanted || pb.user.value?.id != me) return
        val items = (answer["news"] as? JsonArray).orEmpty().map { parse(it.jsonObject) }
        showing.withLock {
            // The connection and the regular look can both bring the same news: show it once.
            val shown = prefs.getString("shown", "").orEmpty().split(',').filter { it.isNotBlank() }
            items.filter { it.id !in shown }.forEach(::show)
            prefs.edit {
                putString("cursor", answer.str("cursor"))
                putString("shown", (shown + items.map { it.id }).distinct().takeLast(100).joinToString(","))
            }
        }
    }

    private fun parse(o: JsonObject) = NewsItem(
        o.str("id"), o.str("kind"), o.str("title"), o.str("body"), o.str("open"), o.str("at").toLongOrNull() ?: 0,
    )

    /**
     * The sign-in lasts five days and is otherwise only renewed by opening the
     * app; a phone that just listens would be signed out.
     */
    private suspend fun keepSignedIn() {
        val now = System.currentTimeMillis()
        if (now - prefs.getLong("refreshed", 0) < 24 * 3600_000L) return
        try {
            pb.refreshAuth()
            prefs.edit { putLong("refreshed", now) }
        } catch (e: ApiException) {
            Log.i("Hearth", "Sign-in not renewed yet: ${e.message}")
        }
    }

    // ---- Notifications ----

    /** Android's permission, and its switch for the app. */
    val allowed: Boolean get() = NotificationManagerCompat.from(context).areNotificationsEnabled()

    /** Whether Android leaves Hearth's connection open while the phone sleeps. */
    val unrestricted: Boolean
        get() = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    @SuppressLint("MissingPermission") // checked just before
    private fun show(item: NewsItem) {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        makeChannels(context)
        val channel = if (item.kind in KINDS) item.kind else "other"
        val n = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(item.title)
            .setContentText(item.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(item.body))
            .setContentIntent(opens(context, item.open, item.id.hashCode()))
            .setAutoCancel(true)
            .setPriority(if (channel == "shop") NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .apply { if (item.at > 0) setWhen(item.at).setShowWhen(true) }
            .build()
        NotificationManagerCompat.from(context).notify(item.id, NEWS_ID, n)
    }

    companion object {
        const val NEWS_ID = 1
        const val LISTENING_ID = 2
        const val LISTENING = "listening"

        /** The kinds of news, each of which can be silenced in Android's settings. */
        private val KINDS = linkedMapOf(
            "shop" to "Someone is at the shop",
            "ranout" to "Something ran out",
            "dinner" to "Tonight's dinner",
            "reminder" to "Calendar reminders",
            "other" to "Other news",
        )

        fun makeChannels(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannels(
                KINDS.map { (id, name) ->
                    NotificationChannel(
                        id, name,
                        if (id == "shop") NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_DEFAULT,
                    )
                } + NotificationChannel(LISTENING, "Connected to the NAS", NotificationManager.IMPORTANCE_MIN).apply {
                    description = "Android shows this while Hearth keeps its connection open. You can turn it off here; notifications still arrive."
                    setShowBadge(false)
                },
            )
        }

        fun opens(context: Context, route: String, code: Int): PendingIntent = PendingIntent.getActivity(
            context, code,
            Intent(context, MainActivity::class.java).putExtra(MainActivity.OPEN, route)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
