package app.hearth.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ShoppingHelpersTest {
    @Test fun `what's said becomes items`() {
        assertEquals(listOf("Milk", "eggs", "two loaves of bread"), Spoken.items("Milk, eggs and two loaves of bread."))
        assertEquals(listOf("Milch", "Eier"), Spoken.items("Milch und Eier"))
        assertEquals(listOf("olive oil"), Spoken.items("olive oil"))
    }

    @Test fun `a receipt read on the phone ticks off what it names`() {
        val items = listOf(ReceiptMatch("item", "i1", "milk"), ReceiptMatch("item", "i2", "bananas"))
        val staples = listOf(ReceiptMatch("staple", "s1", "coffee"))
        val got = ShoppingExtras.match(
            listOf("REWE Markt", "WHOLE MILK 1L 1,19", "BANANAS 1,99", "Coffee beans 7,49", "MILK 0,99", "TOTAL 11,66"),
            items, staples,
        )
        assertEquals(listOf("i1", "i2", "s1"), got.map { it.match!!.id })
    }
}
