package dev.pfongkye.ideas.expenses

import java.text.Normalizer

/**
 * Turns the name printed on a receipt into the stable key of a product, so "GALBANI MASCARPONE 2" and "Galbani
 * Mascarpone 500g" are one product. The steps are fixed and offline: lower case, no accents, every character that is not
 * a letter or a digit becomes a space, spaces collapse, then the size tokens at the end go ("500g", "1kg", "75cl",
 * "x6", "2", a lone "kg"). Words such as "piece" or "vrac" stay. When nothing but size tokens is left the cleaned name is
 * the key, so a key is never empty for a name that has a letter or a digit.
 */
object ProductNormaliser {
    private val size = Regex("""^(\d+([.,]\d+)?(kg|g|mg|l|cl|ml|pc|pcs|p)?|x\d+|\d+x\d*[a-z]*|kg|g|l|cl|ml)$""")

    fun key(name: String): String {
        val plain = Normalizer.normalize(name.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
        val tokens = plain.split(' ').filter { it.isNotEmpty() }.toMutableList()
        while (tokens.size > 1 && size.matches(tokens.last())) tokens.removeAt(tokens.lastIndex)
        return if (tokens.size == 1 && size.matches(tokens[0])) plain else tokens.joinToString(" ")
    }
}
