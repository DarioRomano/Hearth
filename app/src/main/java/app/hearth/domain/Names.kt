package app.hearth.domain

/** Helpers for comparing item names typed by different people. */
object Names {
    /** "Tomatoes " and "tomato" both become "tomato". */
    fun key(name: String): String {
        val words = name.lowercase()
            .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
            .split(' ')
            .filter { it.isNotBlank() }
            .map(::singular)
        return words.joinToString(" ")
    }

    /** A Firestore-safe document id derived from [key]. */
    fun docId(name: String): String = key(name).replace(' ', '-').ifEmpty { "item" }

    private fun singular(word: String): String = when {
        word.length <= 3 -> word
        word.endsWith("ies") -> word.dropLast(3) + "y"
        word.endsWith("oes") -> word.dropLast(2)
        word.endsWith("ches") || word.endsWith("shes") || word.endsWith("sses") -> word.dropLast(2)
        word.endsWith("ss") || word.endsWith("us") -> word
        word.endsWith("s") -> word.dropLast(1)
        else -> word
    }

    fun tag(raw: String): String = raw.trim().lowercase().replace(Regex("\\s+"), " ").removePrefix("#")
}
