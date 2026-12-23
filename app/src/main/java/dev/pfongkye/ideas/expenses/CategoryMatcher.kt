package dev.pfongkye.ideas.expenses

/**
 * A category the parsers may pick. [label] is the text the user typed for a custom or renamed category, null for a
 * default one that still has its translated name. [key] is the default category it comes from, if any.
 */
data class ParserCategory(val id: Long, val key: String?, val label: String?)

/** Finds the active category a text points to. Pure JVM. */
object CategoryMatcher {
    /** Lower case, no accents, and a trailing plural "s" removed from each word, so "pets" and "Pet" compare equal. */
    fun comparable(text: String): String =
        ExpenseTextParser.normalize(text).split(' ').filter { it.isNotEmpty() }.joinToString(" ") { w ->
            if (w.length > 3 && w.endsWith("s")) w.dropLast(1) else w
        }

    /** A label can be found in free text only when it has a letter and at least 2 characters, so "5" or "a" match nothing. */
    private fun matchable(label: String): Boolean {
        val c = comparable(label)
        return c.length >= 2 && c.any { it.isLetter() }
    }

    /** The category whose typed label appears as whole words in [text] (longest label first), or null. */
    fun byLabel(text: String, categories: List<ParserCategory>): ParserCategory? {
        val haystack = " ${comparable(text)} "
        return categories
            .filter { it.label != null && matchable(it.label) }
            .sortedByDescending { it.label!!.length }
            .firstOrNull { " ${comparable(it.label!!)} " in haystack }
    }

    /** [categoryId] when it is one of the [categories], else null. A stored id may point to a category removed since. */
    fun activeId(categoryId: Long?, categories: List<ParserCategory>): Long? = categoryId?.takeIf { id -> categories.any { it.id == id } }

    /** The category of the first default keyword in [words] whose default category is still active. */
    fun byKeyword(words: List<String>, categories: List<ParserCategory>): ParserCategory? {
        val keys = categories.mapNotNull { it.key }.toSet()
        if (keys.isEmpty()) return null
        val key = words.firstNotNullOfOrNull { ExpenseCategories.keyFor(it, keys) } ?: return null
        return categories.firstOrNull { it.key == key }
    }

    /** The category the most words of [words] point to. */
    fun mostFrequentKeyword(words: List<String>, categories: List<ParserCategory>): ParserCategory? {
        val keys = categories.mapNotNull { it.key }.toSet()
        if (keys.isEmpty()) return null
        val key = words.mapNotNull { ExpenseCategories.keyFor(it, keys) }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: return null
        return categories.firstOrNull { it.key == key }
    }
}
