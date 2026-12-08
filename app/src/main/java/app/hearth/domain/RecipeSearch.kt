package app.hearth.domain

import app.hearth.data.model.Recipe

object RecipeSearch {
    /**
     * Keeps recipes that carry every selected tag and match every word of the
     * query in their title, description, tags or ingredients.
     */
    fun filter(recipes: List<Recipe>, query: String, selectedTags: Set<String>): List<Recipe> {
        val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
        return recipes.filter { recipe ->
            val tags = recipe.tags.map(Names::tag).toSet()
            if (!tags.containsAll(selectedTags)) return@filter false
            if (words.isEmpty()) return@filter true
            val haystack = buildString {
                append(recipe.title.lowercase()).append('\n')
                append(recipe.description.lowercase()).append('\n')
                tags.forEach { append(it).append('\n') }
                recipe.ingredients.forEach { append(it.name.lowercase()).append('\n') }
            }
            words.all { haystack.contains(it.removePrefix("#")) }
        }.sortedBy { it.title.lowercase() }
    }

    /** Every tag in use, most used first. */
    fun allTags(recipes: List<Recipe>): List<String> =
        recipes.flatMap { r -> r.tags.map(Names::tag).distinct() }
            .groupingBy { it }.eachCount()
            .entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key }
}
