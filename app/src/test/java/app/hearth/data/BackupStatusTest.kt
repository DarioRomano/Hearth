package app.hearth.data

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class BackupStatusTest {
    private fun read(s: String) = Json { ignoreUnknownKeys = true }.decodeFromString(BackupStatus.serializer(), s)

    @Test
    fun readsWhatTheServerSays() {
        val s = read("""{"mine":true,"on":true,"running":false,"folder":"hearth/Backups","last":"2026-12-26T02:00:00Z","size":84400000,"error":"No room."}""")
        assertEquals(1798250400000, s.lastAt)
        assertEquals("No room.", s.error)
        assertEquals("84 MB", fileSize(s.size))
        // Another household on the same server.
        val other = read("""{"mine":false,"on":false,"running":false}""")
        assertFalse(other.mine)
        assertNull(other.lastAt)
    }

    @Test
    fun sizes() {
        assertEquals("under 1 MB", fileSize(40_000))
        assertEquals("1.3 GB", fileSize(1_250_000_000))
    }
}
