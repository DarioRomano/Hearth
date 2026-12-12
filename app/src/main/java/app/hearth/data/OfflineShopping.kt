package app.hearth.data

import app.hearth.data.model.ListItem
import app.hearth.data.model.ShoppingList
import app.hearth.data.remote.ApiException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Shopping without signal. The lists are kept on the phone, so they open in
 * a shop with no connection; ticking, adding and removing are done on the
 * phone straight away and sent to Hearth when the connection is back (in
 * the order they were done). [changed] is called when a kept list changes,
 * e.g. to refresh the home-screen widget.
 */
class OfflineShopping(
    private val dir: File,
    private val send: Sender,
    private val scope: CoroutineScope,
    private val changed: (listId: String) -> Unit = {},
    private val log: (String, Throwable?) -> Unit = { _, _ -> },
) {
    /** What reaches Hearth: the shopping repository, or a stand-in in tests. */
    interface Sender {
        suspend fun setChecked(listId: String, itemId: String, checked: Boolean, name: String)
        suspend fun add(listId: String, name: String, quantity: String)
        suspend fun delete(listId: String, itemId: String)
    }

    @Serializable
    sealed class Op {
        abstract val listId: String

        @Serializable @SerialName("check")
        data class Check(override val listId: String, val itemId: String, val checked: Boolean, val name: String) : Op()

        /** [checked]: bought before it ever reached Hearth, so it needn't go there at all. */
        @Serializable @SerialName("add")
        data class Add(
            override val listId: String, val tempId: String, val name: String, val quantity: String, val at: Long,
            val checked: Boolean = false,
        ) : Op()

        @Serializable @SerialName("delete")
        data class Delete(override val listId: String, val itemId: String) : Op()
    }

    private val json = Json { ignoreUnknownKeys = true; classDiscriminator = "op" }
    private val ops = MutableStateFlow(load())
    /** What was done on the phone and hasn't reached Hearth yet. */
    val pending: StateFlow<List<Op>> = ops.asStateFlow()
    private val flushing = Mutex()

    init {
        dir.mkdirs()
        // Tries again every so often while something is waiting.
        scope.launch {
            while (true) {
                if (ops.value.isNotEmpty()) flush()
                delay(20_000)
            }
        }
    }

    // ---- What's kept on the phone ----

    private fun itemsFile(listId: String) = File(dir, "items-${listId.filter { it.isLetterOrDigit() }}.json")
    private val listsFile get() = File(dir, "lists.json")

    fun keptItems(listId: String): List<ListItem>? = read(itemsFile(listId), ListSerializer(ListItem.serializer()))
    fun keptLists(): List<ShoppingList>? = read(listsFile, ListSerializer(ShoppingList.serializer()))

    /** A list's items: what was kept first (so it opens offline), then Hearth's as it answers. */
    fun items(listId: String, live: Flow<List<ListItem>>): Flow<List<ListItem>> = flow {
        keptItems(listId)?.let { emit(it) }
        emitAll(live.onEach { write(itemsFile(listId), ListSerializer(ListItem.serializer()), it); changed(listId) })
    }

    fun lists(live: Flow<List<ShoppingList>>): Flow<List<ShoppingList>> = flow {
        keptLists()?.let { emit(it) }
        emitAll(live.onEach { write(listsFile, ListSerializer(ShoppingList.serializer()), it) })
    }

    /** The items as they are on this phone: Hearth's, with what's waiting applied. */
    fun overlay(listId: String, items: List<ListItem>, waiting: List<Op> = ops.value): List<ListItem> {
        var out = items
        for (op in waiting.filter { it.listId == listId }) {
            out = when (op) {
                is Op.Check -> out.map { if (it.id == op.itemId) it.copy(checked = op.checked, pending = true) else it }
                is Op.Delete -> out.filter { it.id != op.itemId }
                is Op.Add -> out + ListItem(op.tempId, op.name, op.quantity, op.checked, "", null, op.at, pending = true)
            }
        }
        return out
    }

    // ---- Doing things ----

    suspend fun setChecked(listId: String, item: ListItem, checked: Boolean) {
        // Added offline and ticked before it reached Hearth: noted on the waiting add.
        if (ops.value.any { it is Op.Add && it.tempId == item.id }) {
            update { all -> all.map { if (it is Op.Add && it.tempId == item.id) it.copy(checked = checked) else it } }
            changed(listId)
            return
        }
        run(Op.Check(listId, item.id, checked, item.name)) { send.setChecked(listId, item.id, checked, item.name) }
    }

    suspend fun add(listId: String, name: String, quantity: String) =
        run(Op.Add(listId, "local-${System.nanoTime()}", name, quantity, System.currentTimeMillis())) { send.add(listId, name, quantity) }

    suspend fun delete(listId: String, item: ListItem) {
        // Something added offline and removed again never needs to reach Hearth.
        if (ops.value.any { it is Op.Add && it.tempId == item.id }) {
            update { all -> all.filterNot { it is Op.Add && it.tempId == item.id } }
            return
        }
        run(Op.Delete(listId, item.id)) { send.delete(listId, item.id) }
    }

    /** Takes back a removal that hasn't reached Hearth yet; false when it has. */
    fun cancelDelete(itemId: String): Boolean {
        val had = ops.value.any { it is Op.Delete && it.itemId == itemId }
        if (had) update { all -> all.filterNot { it is Op.Delete && it.itemId == itemId } }
        return had
    }

    /**
     * Sends it now if Hearth can be reached; without a connection it waits on
     * the phone. With other things waiting it goes after them, to keep the order.
     */
    private suspend fun run(op: Op, now: suspend () -> Unit) {
        if (ops.value.isEmpty()) {
            try {
                now()
                keep(op)
                return
            } catch (e: ApiException) {
                if (e.status != 0) throw e // Hearth answered: a real refusal, not a lost connection.
            }
        }
        update { it + op }
        scope.launch { flush() }
    }

    /** Sends what's waiting, in order; stops at the first thing that can't get through. */
    suspend fun flush() = flushing.withLock {
        while (true) {
            val op = ops.value.firstOrNull() ?: return@withLock
            try {
                when (op) {
                    is Op.Check -> send.setChecked(op.listId, op.itemId, op.checked, op.name)
                    is Op.Add -> if (!op.checked) send.add(op.listId, op.name, op.quantity) // bought already: nothing to add
                    is Op.Delete -> send.delete(op.listId, op.itemId)
                }
            } catch (e: ApiException) {
                if (e.status == 0) return@withLock // still offline: try again later
                log("Dropped a change Hearth refused: ${e.message}", e) // e.g. the item was deleted meanwhile
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                return@withLock
            }
            update { all -> all.drop(1) }
            keep(op)
        }
    }

    /**
     * What the phone keeps follows a change that reached Hearth, so the
     * widget is right before the list is next fetched. (Added things are left
     * to that fetch: only Hearth knows their ids.)
     */
    private fun keep(op: Op) {
        val kept = keptItems(op.listId)
        if (kept != null && op !is Op.Add) {
            val next = when (op) {
                is Op.Check -> kept.map { if (it.id == op.itemId) it.copy(checked = op.checked) else it }
                is Op.Delete -> kept.filter { it.id != op.itemId }
                else -> kept
            }
            write(itemsFile(op.listId), ListSerializer(ListItem.serializer()), next)
        }
        changed(op.listId)
    }

    /** Forgets everything kept and waiting (on signing out: the next person mustn't see it). */
    fun clear() {
        ops.value = emptyList()
        dir.listFiles()?.forEach { it.delete() }
    }

    private fun update(f: (List<Op>) -> List<Op>) {
        val next = f(ops.value)
        ops.value = next
        write(File(dir, "outbox.json"), ListSerializer(Op.serializer()), next)
    }

    private fun load(): List<Op> = read(File(dir, "outbox.json"), ListSerializer(Op.serializer())) ?: emptyList()

    private fun <T> read(file: File, s: kotlinx.serialization.KSerializer<T>): T? =
        runCatching { if (file.exists()) json.decodeFromString(s, file.readText()) else null }.getOrNull()

    private fun <T> write(file: File, s: kotlinx.serialization.KSerializer<T>, value: T) {
        runCatching {
            dir.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(json.encodeToString(s, value))
            tmp.renameTo(file)
        }.onFailure { log("Couldn't keep shopping on the phone", it) }
    }
}
