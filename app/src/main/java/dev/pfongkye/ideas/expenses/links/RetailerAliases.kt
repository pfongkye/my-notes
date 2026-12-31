package dev.pfongkye.ideas.expenses.links

import java.text.Normalizer

/**
 * The names one retailer goes by, so the shop printed on a receipt ("INTERMARCHE SUPER") and the text of a bank movement
 * ("CB ITM SA 12/03") are recognised as the same merchant even though they share no word.
 *
 * To add a retailer, add one entry to [groups]: a canonical key and every fragment (lower case, no accent, words
 * separated by one space) that can name it. A fragment matches whole words only, so "u express" does not match inside
 * "futur express". Keep fragments specific: a group must not make two different shops look alike.
 */
object RetailerAliases {
    val groups: Map<String, List<String>> = mapOf(
        "intermarche" to listOf("intermarche", "itm", "itm sa", "les mousquetaires", "mousquetaires", "ex"),
        "carrefour" to listOf("carrefour", "carrefour market", "carrefour city", "carrefour express"),
        "leclerc" to listOf("leclerc", "e leclerc", "centre leclerc"),
        "auchan" to listOf("auchan", "auchan supermarche"),
        "lidl" to listOf("lidl"),
        "monoprix" to listOf("monoprix", "monop"),
        "systemeu" to listOf("super u", "systeme u", "hyper u", "u express", "marche u"),
        "casino" to listOf("casino", "geant casino", "geant", "petit casino", "casino supermarche"),
        "franprix" to listOf("franprix"),
    )

    /** Lower case, no accents, every other character a space, words separated by one space. */
    fun normalise(text: String): String =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()

    /** The canonical keys of the retailers [text] names. Empty when it names none we know. */
    fun keysIn(text: String): Set<String> {
        val padded = " ${normalise(text)} "
        return groups.filter { (_, fragments) -> fragments.any { " $it " in padded } }.keys
    }

    /** True when both texts name the same known retailer. */
    fun sameRetailer(a: String, b: String): Boolean = keysIn(a).intersect(keysIn(b)).isNotEmpty()
}
