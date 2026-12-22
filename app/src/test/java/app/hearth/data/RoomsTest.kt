package app.hearth.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test

class RoomsTest {
    private val home = listOf(Device("a"), Device("b", room = "Kitchen"), Device("c", room = "Hall"), Device("e", room = "Kitchen"))

    @Test fun `devices go under their rooms, the rest last`() =
        assertEquals("Kitchen:be Hall:c :a", byRoom(home).joinToString(" ") { (r, l) -> r + ":" + l.joinToString("") { it.id } })

    @Test fun `a device moves within its room`() {
        assertEquals("ebca", moveDevice(home, "e", -1).joinToString(""))
        assertEquals("beca", moveDevice(home, "b", -1).joinToString(""))
    }

    @Test fun `a room moves, but not past those without one`() {
        assertEquals("cbea", moveRoom(home, "Hall", -1).joinToString(""))
        assertEquals("beca", moveRoom(home, "Hall", 1).joinToString(""))
    }

    /** What Android does with a half-filled event when the phone turns. */
    @Test fun `a half-filled event can be kept`() {
        val draft = EventDraft(title = "Swimming", allDay = false, endTime = LocalTime.of(17, 0), who = listOf("a", "b"))
        val bytes = ByteArrayOutputStream().also { ObjectOutputStream(it).writeObject(draft) }.toByteArray()
        assertEquals(draft, ObjectInputStream(ByteArrayInputStream(bytes)).readObject())
    }
}
