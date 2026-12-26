package app.hearth.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class MemoryTest {
    @Test
    fun saysHowLongAgo() {
        val today = LocalDate.of(2026, 12, 25)
        mapOf(
            "2026-12-25" to "today", "2026-12-24" to "yesterday", "2026-12-12" to "13 days ago", "2026-12-11" to "2 weeks ago",
            "2026-10-20" to "2 months ago", "2025-12-01" to "over a year ago", "2024-01-01" to "2 years ago", "" to "",
        ).forEach { (day, words) -> assertEquals(words, MemoryRepository.agoInWords(day, today)) }
    }

    @Test
    fun knowsYourOwnThumb() {
        val m = Memory(up = listOf("ann"), down = listOf("bob"))
        assertEquals(listOf("up", "down", ""), listOf("ann", "bob", "cat").map(m::verdictOf))
    }
}
