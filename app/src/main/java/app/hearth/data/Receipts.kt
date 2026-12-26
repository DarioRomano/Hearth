package app.hearth.data

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.hearth.HearthApp
import app.hearth.data.remote.ApiException
import app.hearth.data.remote.PocketBase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.concurrent.TimeUnit

/** What a month of groceries came to (server/hearth/spending.go). */
@Serializable
data class Spending(
    val month: String = "", val currency: String = "EUR", val total: Double = 0.0,
    /** The month before; while this month is still going ([soFar]), only up to the same day. */
    val before: Double = 0.0, val soFar: Boolean = false,
    val months: List<MonthTotal> = emptyList(), val dearer: List<Dearer> = emptyList(),
    val other: List<CurrencyTotal> = emptyList(), val receipts: List<Receipt> = emptyList(),
    /** The first month with a receipt; empty when there are none. */
    val first: String = "",
    /** The NAS runs a Hearth from before spending was kept. */
    val unsupported: Boolean = false,
)

@Serializable data class MonthTotal(val month: String, val total: Double)
@Serializable data class CurrencyTotal(val currency: String, val total: Double)

/** Something that costs more than it did, in the same shop. */
@Serializable
data class Dearer(
    val name: String = "", val text: String = "", val icon: String = "", val shop: String = "", val unit: String = "",
    val was: Double = 0.0, val now: Double = 0.0, val since: String = "", val percent: Int = 0,
)

class SpendingRepository(private val pb: PocketBase) {
    fun month(month: String): Flow<Spending> = pb.observe("receipts") {
        try {
            pb.json.decodeFromJsonElement(Spending.serializer(), pb.send("GET", "api/hearth/spending", query = mapOf("month" to month))!!)
        } catch (e: ApiException) {
            if (e.status != 404) throw e
            Spending(month = month, unsupported = true)
        }
    }

    /** Puts right what was misread. */
    suspend fun correct(id: String, shop: String, day: String, total: Double) {
        pb.update("receipts", id, buildJsonObject { put("shop", shop.trim()); put("day", day); put("total", total) })
    }

    suspend fun delete(id: String) = pb.delete("receipts", id)
}

/**
 * Receipts on their way to Hearth. A photo is all it takes: it's kept on the
 * phone until Hearth has read it, so it isn't lost in a shop without signal,
 * or when the phone goes back in the pocket straight away.
 */
class Receipts(
    private val dir: File,
    private val scope: CoroutineScope,
    /** Has the photo read and saved; [listId] is the list it was taken from, or null. */
    private val read: suspend (jpeg: ByteArray, listId: String?) -> Receipt,
    /** Asks for [sendWaiting] to be called once there's a connection, also when the app is closed. */
    private val later: () -> Unit = {},
) {
    sealed interface State {
        data object Idle : State
        data object Reading : State
        data class Done(val receipt: Receipt, val listId: String?) : State
        /** Kept on the phone until Hearth can be reached. */
        data class Waiting(val why: String, val offline: Boolean) : State
        data class Failed(val why: String) : State
    }

    // A photo sent in the background that couldn't be read: said the next time the app is open.
    private val problem = File(dir, "problem.txt")
    private val _state = MutableStateFlow<State>(
        runCatching { problem.readText() }.getOrNull()?.takeIf { it.isNotBlank() }?.let { State.Failed(it) } ?: State.Idle,
    )
    val state: StateFlow<State> = _state.asStateFlow()
    private val _waiting = MutableStateFlow(files().size)
    /** How many photos Hearth hasn't read yet. */
    val waiting: StateFlow<Int> = _waiting.asStateFlow()
    private val sending = Mutex()

    private fun files(): List<File> = dir.listFiles { f -> f.name.endsWith(".jpg") }.orEmpty().sortedBy { it.name }

    fun seen() {
        problem.delete()
        _state.value = State.Idle
    }

    /** A photo was taken: [jpeg] prepares it. */
    fun add(listId: String?, jpeg: suspend () -> ByteArray) = scope.launch {
        _state.value = State.Reading
        _state.value = try {
            val bytes = jpeg()
            val file = File(dir, "${System.currentTimeMillis()}.jpg")
            withContext(Dispatchers.IO) {
                dir.mkdirs()
                val tmp = File(file.path + ".tmp")
                tmp.writeBytes(bytes)
                check(tmp.renameTo(file))
            }
            _waiting.value = files().size
            later() // in case the app is closed before it's through
            sending.withLock { send(file, listId) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            State.Failed(e.localizedMessage ?: "Couldn't use that photo")
        }
    }

    /** Sends what's waiting; false when some of it still has to wait. */
    suspend fun sendWaiting(): Boolean = sending.withLock {
        var all = true
        for (file in files()) {
            when (val s = send(file, null)) {
                is State.Waiting -> if (s.offline) return@withLock false else all = false
                is State.Failed -> {
                    val why = "A receipt you photographed earlier wasn't added. ${s.why}"
                    runCatching { problem.writeText(why) }
                    if (_state.value == State.Idle) _state.value = State.Failed(why)
                }
                else -> {}
            }
        }
        all
    }

    private suspend fun send(file: File, listId: String?): State {
        val bytes = withContext(Dispatchers.IO) { runCatching { file.readBytes() }.getOrNull() }
            ?: return State.Failed("The photo is gone from the phone.")
        val result = try {
            State.Done(read(bytes, listId), listId)
        } catch (e: ApiException) {
            // Refused for what it is, or not now: no connection, too many at once, a hiccup.
            val refused = e.status in 400..499 && e.status !in setOf(401, 408, 429)
            // Reached, but it never works out: not forever.
            val givenUp = e.status != 0 && System.currentTimeMillis() - file.lastModified() > GIVE_UP_MS
            if (refused || givenUp) State.Failed(e.message.orEmpty())
            else State.Waiting(if (e.status == 0) "Hearth can't be reached right now." else e.message.orEmpty(), offline = e.status == 0)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            State.Failed("The photo couldn't be read.")
        }
        if (result is State.Waiting) later() else file.delete()
        _waiting.value = files().size
        return result
    }

    /** Forgets everything (on signing out: the next person mustn't send it). */
    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
        _waiting.value = 0
        _state.value = State.Idle
    }

    private companion object {
        const val GIVE_UP_MS = 2 * 24 * 3600_000L
    }
}

/** Sends receipt photos taken without a connection, once there is one. */
class ReceiptWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        if ((applicationContext as HearthApp).container.receipts.sendWaiting()) Result.success() else Result.retry()

    companion object {
        fun schedule(context: Context) {
            val work = OneTimeWorkRequestBuilder<ReceiptWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                // The NAS may only answer at home: tries again and again, further apart.
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .setInitialDelay(1, TimeUnit.MINUTES)
                .build()
            try {
                WorkManager.getInstance(context).enqueueUniqueWork("receipts", ExistingWorkPolicy.KEEP, work)
            } catch (e: IllegalStateException) {
                Log.w("Hearth", "Can't schedule sending receipts", e)
            }
        }
    }
}
