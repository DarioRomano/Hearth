package app.hearth.data

import app.hearth.data.remote.ApiException
import app.hearth.ui.spending.compared
import app.hearth.ui.spending.typedAmount
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class ReceiptsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val sent = mutableListOf<String>()
    private var answer: (String) -> Receipt = { Receipt(id = "r", shop = it, total = 1.0) }
    private var asked = 0
    private fun kotlinx.coroutines.CoroutineScope.receipts() =
        Receipts(tmp.root, this, read = { jpeg, _ -> String(jpeg).let { sent += it; answer(it) } }, later = { asked++ })

    @Test fun `a photo is all it takes`() = runBlocking {
        val r = receipts()
        r.add("list1") { "Billa".toByteArray() }.join()
        val done = r.state.value as Receipts.State.Done
        assertEquals("Billa" to "list1", done.receipt.shop to done.listId)
        assertEquals(0, r.waiting.value)
        assertTrue(r.sendWaiting())
        assertEquals(listOf("Billa"), sent)
    }

    @Test fun `without a connection it waits on the phone, also when the app is closed`() = runBlocking {
        answer = { throw ApiException(0, "Can't reach it") }
        val r = receipts()
        r.add(null) { "one".toByteArray() }.join()
        assertTrue(r.state.value is Receipts.State.Waiting)
        r.seen()
        r.add(null) { "two".toByteArray() }.join()
        assertEquals(2, r.waiting.value)
        assertFalse(r.sendWaiting())
        assertTrue(asked > 0)

        val reopened = receipts()
        assertEquals(2, reopened.waiting.value)
        sent.clear()
        answer = { Receipt(id = it) }
        assertTrue(reopened.sendWaiting())
        assertEquals(listOf("one", "two"), sent)
        assertEquals(0, reopened.waiting.value)
        assertEquals(Receipts.State.Idle, reopened.state.value) // nothing pops up for those
    }

    @Test fun `a hiccup with one photo doesn't hold up the next`() = runBlocking {
        answer = { throw ApiException(502, "Try again") }
        val r = receipts()
        r.add(null) { "bad".toByteArray() }.join()
        r.add(null) { "good".toByteArray() }.join()
        answer = { if (it == "bad") throw ApiException(502, "Try again") else Receipt(id = it) }
        assertFalse(r.sendWaiting())
        assertEquals(1, r.waiting.value)
    }

    @Test fun `what can't be read is said, also the next time the app opens`() = runBlocking {
        answer = { throw ApiException(0, "") }
        val r = receipts()
        r.add(null) { "a cat".toByteArray() }.join()
        answer = { throw ApiException(422, "That photo doesn't look like a receipt.") }
        assertTrue(r.sendWaiting())
        val reopened = receipts()
        assertTrue((reopened.state.value as Receipts.State.Failed).why.endsWith("doesn't look like a receipt."))
        reopened.seen()
        assertEquals(Receipts.State.Idle, receipts().state.value)
    }

    @Test fun `signing out forgets the photos`() = runBlocking {
        answer = { throw ApiException(0, "") }
        val r = receipts()
        r.add(null) { "one".toByteArray() }.join()
        r.clear()
        assertEquals(0, receipts().waiting.value)
    }

    @Test fun `the phone reads a receipt by itself`() {
        fun p(text: String, left: Int, top: Int) = ReceiptText.Piece(text, left, top, top + 20)
        // Text recognition gives the names and the prices as separate columns.
        val rows = ReceiptText.rows(listOf(
            p("BILLA AG", 100, 0), p("Hauptstr. 1, 1010 Wien", 80, 30), p("VOLLMILCH 1L", 10, 60), p("BIO BANANEN", 10, 90),
            p("Zwischensumme", 10, 120), p("Rabatt", 10, 150), p("SUMME EUR", 10, 180), p("Karte", 10, 210), p("08.12.26 17:42", 10, 240),
            p("1,49 B", 300, 63), p("2,19 B", 300, 88), p("3,68", 300, 121), p("-0,20", 300, 152), p("3,48", 300, 179), p("3,48", 300, 212),
        ))
        val r = ReceiptText.parse(rows, "USD")!!
        assertEquals(3.48, r.total, 0.001)
        assertEquals(listOf("BILLA AG", "2026-12-08", "17:42", "EUR"), listOf(r.shop, r.date, r.time, r.currency))
        assertEquals(listOf("VOLLMILCH 1L" to 1.49, "BIO BANANEN" to 2.19), r.lines!!.map { it.text to it.price })
        assertNull(ReceiptText.parse(listOf("BILLA AG", "MILCH 1,49"), "EUR"))
        // The amount on the line below its label.
        assertEquals(12.0, ReceiptText.parse(listOf("Shop", "TOTAL", "12.00 €"), "EUR")!!.total, 0.001)
    }

    @Test fun `amounts as they're typed, and months compared`() {
        assertEquals(listOf(12.5, 12.5, 1234.5, 1234.0, -3.0, null), listOf("12,50", "12.50", "1.234,5", "1.234", "-3", "").map(::typedAmount))
        assertTrue(compared(Spending(month = "2026-12", total = 50.0, before = 80.0, soFar = true)).endsWith("less than by this day in November"))
        assertEquals("", compared(Spending(month = "2026-12", total = 50.0)))
    }
}
