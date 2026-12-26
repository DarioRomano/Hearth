package app.hearth.data

import java.time.LocalDate

/**
 * Makes sense of a receipt's text, for households without an AI key: the
 * phone recognises the words, and this finds the shop, the day, the total and
 * the things bought. Rougher than Claude or Gemini, but the total is what counts.
 */
object ReceiptText {
    /** A piece of recognised text and where it is on the photo. */
    data class Piece(val text: String, val left: Int, val top: Int, val bottom: Int)

    private val amount = Regex("""(-?\d{1,5}[.,]\s?\d{2})\s*(-?)\s*(?:€|EUR|CHF)?\s*(?:[A-Z*]\d?)?\s*$""")
    private val total = Regex("""\b(summe|gesamt(betrag|summe)?|total|totale|zu zahlen|zahlbetrag|betrag|importo|amount due|balance due|to pay)\b""", RegexOption.IGNORE_CASE)
    private val notTotal = Regex("""\b(sub ?total|subtotale|zwischensumme|netto|steuer|mwst|ust|iva|vat|tax|rabatt|ersparnis|gespart|punkte|discount|savings?)\b""", RegexOption.IGNORE_CASE)
    private val notBought = Regex("""\b(pfand|leergut|bar|karte|visa|mastercard|maestro|bankomat|gegeben|rückgeld|cash|card|change|contanti|resto)\b""", RegexOption.IGNORE_CASE)
    private val date = Regex("""\b(\d{1,2})[./-](\d{1,2})[./-](20\d{2}|\d{2})\b""")
    private val isoDate = Regex("""\b20\d{2}-\d{2}-\d{2}\b""")
    private val time = Regex("""\b([01]\d|2[0-3]):[0-5]\d\b""")

    /** Puts a product and its price, recognised as separate pieces, back on one line. */
    fun rows(pieces: List<Piece>): List<String> {
        val rows = mutableListOf<MutableList<Piece>>()
        for (p in pieces.sortedBy { it.top + it.bottom }) {
            val row = rows.lastOrNull()
            val middle = (p.top + p.bottom) / 2
            if (row != null && row.first().let { middle in it.top..it.bottom }) row += p else rows += mutableListOf(p)
        }
        return rows.map { row -> row.sortedBy { it.left }.joinToString(" ") { it.text } }
    }

    private fun amountIn(row: String): Double? = amount.find(row)?.let { m ->
        val n = m.groupValues[1].replace(" ", "").replace(',', '.').toDoubleOrNull()
        if (m.groupValues[2] == "-") n?.unaryMinus() else n
    }

    /** Null when there's no total to be found. */
    fun parse(rows: List<String>, currency: String): Receipt? {
        val at = rows.indices.firstOrNull { i ->
            total.containsMatchIn(rows[i]) && !notTotal.containsMatchIn(rows[i]) && (amountIn(rows[i]) ?: rows.getOrNull(i + 1)?.let(::onlyAmount)) != null
        } ?: return null
        val sum = amountIn(rows[at]) ?: onlyAmount(rows[at + 1]) ?: return null
        val lines = rows.take(at).mapNotNull { row ->
            val price = amountIn(row) ?: return@mapNotNull null
            val text = row.substring(0, amount.find(row)!!.range.first).trim()
            if (text.count { it.isLetter() } < 3 || notTotal.containsMatchIn(text) || notBought.containsMatchIn(text)) null
            else ReceiptLine(text = text, name = text, price = price)
        }
        val all = rows.joinToString("\n")
        return Receipt(
            shop = rows.firstOrNull { r -> r.count { it.isLetter() } >= 3 && amountIn(r) == null }.orEmpty().take(40),
            total = sum, date = dayIn(all), time = time.find(all)?.value.orEmpty(),
            currency = if ("CHF" in all) "CHF" else if ("€" in all || "EUR" in all) "EUR" else currency,
            lines = lines, onPhone = true,
        )
    }

    private fun onlyAmount(row: String): Double? = if (row.none { it.isLetter() && it !in "EUR" }) amountIn(row) else null

    private fun dayIn(text: String): String {
        isoDate.find(text)?.let { m -> runCatching { return LocalDate.parse(m.value).toString() } }
        for (m in date.findAll(text)) {
            val (d, mo, y) = m.destructured
            runCatching { return LocalDate.of(if (y.length == 2) 2000 + y.toInt() else y.toInt(), mo.toInt(), d.toInt()).toString() }
        }
        return ""
    }
}
