package app.hearth.data

import app.hearth.data.model.Recipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InboxTest {
    private fun draft(id: String) = Draft(id, Recipe(title = id), "", emptyList(), null)

    @Test
    fun saysWhereADraftIsFrom() {
        assertEquals("Nonna's book, pages 12 to 13", InboxRepository.whereFrom("Nonna's book", "old/Nonna.pdf", 12, 13))
        assertEquals("Nonna, page 4", InboxRepository.whereFrom("Nonna", "Nonna.PDF", 4, 4))
        assertEquals("Zia Rosa, IMG_2.jpg", InboxRepository.whereFrom("Zia Rosa", "Zia Rosa/IMG_2.jpg", 1, 1))
        assertEquals("card.jpg", InboxRepository.whereFrom("", "card.jpg", 1, 1))
    }

    @Test
    fun goesOnToTheNextDraft() {
        val all = listOf(draft("a"), draft("b"), draft("c"))
        assertEquals("b", InboxRepository.next(all, "a")?.id)
        assertEquals("a", InboxRepository.next(all, "c")?.id)
        assertEquals("a", InboxRepository.next(all, "gone")?.id)
        assertNull(InboxRepository.next(listOf(draft("a")), "a"))
    }
}
