package app.hearth.data

import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EventDraftTest {
    private val day = LocalDate.of(2026, 12, 30)

    @Test fun `moving a stay keeps its length`() {
        val trip = EventDraft(day = day, endDay = day.plusDays(3))
        assertEquals(LocalDate.of(2027, 1, 8), trip.movedTo(LocalDate.of(2027, 1, 5)).endDay)
        assertNull(EventDraft(day = day).movedTo(day.plusDays(1)).endDay)
    }

    @Test fun `an event past midnight ends the next day`() {
        val party = EventDraft(day = day, allDay = false, time = LocalTime.of(21, 0), endTime = LocalTime.of(1, 0))
        assertEquals(day.plusDays(1), party.lastDay)
        assertEquals(day, party.copy(endTime = LocalTime.of(23, 0)).lastDay)
    }
}
