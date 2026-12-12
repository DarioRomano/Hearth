package app.hearth.data

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Small helpers for shopping and cooking: scaling a recipe's quantities,
 * finding the timers in its steps, and the order of a shop's aisles. The
 * web app has the same rules (web/src/lib/cooking.ts).
 */
object Cooking {
    private val fractions = mapOf('¼' to 0.25, '½' to 0.5, '¾' to 0.75, '⅓' to 1.0 / 3, '⅔' to 2.0 / 3, '⅛' to 0.125, '⅜' to 0.375, '⅝' to 0.625, '⅞' to 0.875)
    private val nice = listOf(0.25 to "¼", 1.0 / 3 to "⅓", 0.5 to "½", 2.0 / 3 to "⅔", 0.75 to "¾")
    private val amount = Regex("""\d+\s+\d+/\d+|\d+/\d+|\d*[¼½¾⅓⅔⅛⅜⅝⅞]|\d+(?:[.,]\d+)?""")

    private fun value(s: String): Double? {
        val t = s.trim()
        Regex("""^(\d+)\s+(\d+)/(\d+)$""").find(t)?.let { m -> val (w, a, b) = m.destructured; return w.toDouble() + a.toDouble() / b.toDouble() }
        Regex("""^(\d+)/(\d+)$""").find(t)?.let { m -> val (a, b) = m.destructured; return a.toDouble() / b.toDouble() }
        fractions[t.lastOrNull()]?.let { f -> return (t.dropLast(1).toDoubleOrNull() ?: 0.0) + f }
        return t.replace(',', '.').toDoubleOrNull()
    }

    /** A number as a cook writes it: 1½, ⅓, 250, 0.3. */
    fun formatAmount(n: Double): String {
        if (n >= 10) return n.roundToInt().toString()
        val whole = floor(n).toInt()
        val rest = n - whole
        for ((f, s) in nice) if (abs(rest - f) < 0.04) return (if (whole > 0) whole.toString() else "") + s
        if (rest < 0.04) return whole.toString()
        if (rest > 0.96) return (whole + 1).toString()
        return ((n * 10).roundToInt() / 10.0).toString()
    }

    /** Scales every amount in a quantity: ("200g", 1.5) → "300g", ("1-2 tbsp", 2) → "2-4 tbsp". */
    fun scaleQuantity(quantity: String, factor: Double): String {
        if (quantity.isBlank() || factor == 1.0 || !factor.isFinite() || factor <= 0) return quantity
        return amount.replace(quantity) { m -> value(m.value)?.let { formatAmount(it * factor) } ?: m.value }
    }

    /** How many a recipe serves, from its text ("4", "Serves 4-6"); 0 when it doesn't say. */
    fun servingsOf(text: String?): Int = Regex("""\d+""").find(text.orEmpty())?.value?.toIntOrNull() ?: 0

    data class StepTimer(val label: String, val seconds: Int)

    private val time = Regex(
        """(\d+(?:[.,]\d+)?|[½¼¾]|an?|one|half an?)(?:\s*(?:-|–|to)\s*(\d+(?:[.,]\d+)?))?\s*(seconds?|secs?|minutes?|mins?|hours?|hrs?)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** The times in a step ("simmer for 20-25 minutes") as timers, the longer end of a range. */
    fun timersIn(step: String): List<StepTimer> = time.findAll(step).mapNotNull { m ->
        val word = m.groupValues[1].lowercase()
        var n = m.groupValues[2].takeIf { it.isNotEmpty() }?.let(::value) ?: when {
            word == "a" || word == "an" || word == "one" -> 1.0
            word.startsWith("half") -> 0.5
            else -> value(word)
        } ?: return@mapNotNull null
        val unit = m.groupValues[3].lowercase()
        n *= if (unit.startsWith("h")) 3600.0 else if (unit.startsWith("m")) 60.0 else 1.0
        if (n <= 0 || n > 24 * 3600) null else StepTimer(m.value, n.roundToInt())
    }.toList()

    /** 90 → "1:30", 3725 → "1:02:05". */
    fun clock(seconds: Long): String {
        val s = seconds.coerceAtLeast(0)
        val h = s / 3600; val m = (s % 3600) / 60; val r = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, r) else "%d:%02d".format(m, r)
    }

    /** Aisles in the order a shop is usually walked through (as the server names them). */
    val AISLES = listOf("Fruit & veg", "Bakery", "Dairy & eggs", "Meat & fish", "Cupboard", "Frozen", "Snacks & sweets", "Drinks", "Household", "Personal care", "Other")

    /** Groups things by aisle, in shop order, keeping each aisle's own order. */
    fun <T> byAisle(items: List<T>, aisleOf: (T) -> String): List<Pair<String, List<T>>> {
        val groups = items.groupBy { aisleOf(it).takeIf { a -> a in AISLES } ?: "Other" }
        return AISLES.mapNotNull { a -> groups[a]?.let { a to it } }
    }

    /** Lines pasted at once: one item per line, blanks left out. */
    fun pastedLines(text: String): List<String> = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
}
