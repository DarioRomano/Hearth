package app.hearth.data

import app.hearth.data.model.ListItem
import app.hearth.data.remote.ApiException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/** Shopping in a shop without signal, and catching up when it's back. */
class OfflineShoppingTest {
    private val dir = Files.createTempDirectory("offline").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    @After fun stop() { scope.cancel(); dir.deleteRecursively() }

    /** Hearth, standing in: offline throws as PocketBase does without a connection. */
    private class FakeHearth : OfflineShopping.Sender {
        var online = true
        val done = mutableListOf<String>()
        private fun reach() { if (!online) throw ApiException(0, "Can't reach your NAS") }
        override suspend fun setChecked(listId: String, itemId: String, checked: Boolean, name: String) { reach(); done += "check $itemId $checked" }
        override suspend fun add(listId: String, name: String, quantity: String) { reach(); done += "add $name" }
        override suspend fun delete(listId: String, itemId: String) {
            reach()
            if (itemId == "gone") throw ApiException(404, "Not found")
            done += "delete $itemId"
        }
    }

    private fun item(id: String, name: String, checked: Boolean = false) = ListItem(id, name, "", checked, "", null, 0)

    @Test fun `online, things go straight to Hearth`() = runBlocking {
        val hearth = FakeHearth()
        val off = OfflineShopping(dir, hearth, scope)
        off.setChecked("l", item("a", "milk"), true)
        off.add("l", "eggs", "6")
        assertEquals(listOf("check a true", "add eggs"), hearth.done)
        assertTrue(off.pending.value.isEmpty())
    }

    @Test fun `offline, changes show at once, wait, and go in order when the connection is back`() = runBlocking {
        val hearth = FakeHearth().apply { online = false }
        val off = OfflineShopping(dir, hearth, scope)
        val onServer = listOf(item("a", "milk"), item("b", "bread"), item("c", "jam"))
        off.setChecked("l", onServer[0], true)
        off.add("l", "eggs", "6")
        off.delete("l", onServer[1])
        val shown = off.overlay("l", onServer)
        assertEquals(listOf("milk", "jam", "eggs"), shown.map { it.name })
        assertTrue(shown.first { it.name == "milk" }.checked)
        assertTrue(shown.first { it.name == "eggs" }.pending)
        assertEquals(3, off.pending.value.size)
        assertTrue(hearth.done.isEmpty())

        // The app was closed meanwhile: what waits is still there.
        val again = OfflineShopping(dir, hearth, scope)
        assertEquals(3, again.pending.value.size)
        hearth.online = true
        again.flush()
        assertEquals(listOf("check a true", "add eggs", "delete b"), hearth.done)
        assertTrue(again.pending.value.isEmpty())
    }

    @Test fun `undo and refusals`() = runBlocking {
        val hearth = FakeHearth().apply { online = false }
        val off = OfflineShopping(dir, hearth, scope)
        // Removed offline, then Undo: nothing to send.
        off.delete("l", item("a", "milk"))
        assertTrue(off.cancelDelete("a"))
        assertFalse(off.cancelDelete("a"))
        // Added offline and removed again: nothing to send either.
        off.add("l", "eggs", "")
        val temp = off.overlay("l", emptyList()).single()
        off.delete("l", temp)
        assertTrue(off.pending.value.isEmpty())
        // Something Hearth refuses (already deleted elsewhere) is dropped, the rest goes on.
        off.delete("l", item("gone", "x"))
        off.add("l", "tea", "")
        hearth.online = true
        off.flush()
        assertEquals(listOf("add tea"), hearth.done)
        assertTrue(off.pending.value.isEmpty())
    }

    @Test fun `added and bought offline is shown as bought and never sent, and signing out forgets it all`() = runBlocking {
        val hearth = FakeHearth().apply { online = false }
        val off = OfflineShopping(dir, hearth, scope)
        off.add("l", "eggs", "6")
        val eggs = off.overlay("l", emptyList()).single()
        off.setChecked("l", eggs, true)
        assertTrue(off.overlay("l", emptyList()).single().checked)
        hearth.online = true
        off.flush()
        assertEquals(emptyList<String>(), hearth.done)
        hearth.online = false
        off.add("l", "tea", "")
        off.items("l", flowOf(listOf(item("a", "milk")))).toList()
        off.clear()
        assertTrue(off.pending.value.isEmpty())
        assertEquals(null, off.keptItems("l"))
    }

    @Test fun `a list opens from the phone first, then follows Hearth`() = runBlocking {
        val off = OfflineShopping(dir, FakeHearth(), scope)
        off.items("l", flowOf(listOf(item("a", "milk")))).toList()
        val seen = off.items("l", kotlinx.coroutines.flow.emptyFlow()).first()
        assertEquals(listOf("milk"), seen.map { it.name })
    }
}
