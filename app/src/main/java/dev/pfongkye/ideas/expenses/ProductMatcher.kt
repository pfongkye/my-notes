package dev.pfongkye.ideas.expenses

/**
 * A product the matcher can compare a receipt line with. [keys] holds its own normalised key and every alias key.
 * [unit] is "" for pieces, "kg", "l" and so on, or null when no purchase tells it. [unitPriceMinor] is the unit price of
 * the latest purchase, or null when unknown.
 */
data class KnownProduct(
    val id: Long,
    val name: String,
    val keys: List<String>,
    val unit: String? = null,
    val unitPriceMinor: Long? = null,
)

/** How sure the matcher is: [AUTO] links without asking, [SUGGEST] is only offered to the user. */
enum class MatchLevel { AUTO, SUGGEST }

data class ProductMatch(val product: KnownProduct, val score: Double, val level: MatchLevel)

/**
 * Finds the known product a receipt name probably is, when its normalised key has no exact or alias match. Pure JVM,
 * offline, no index: a few hundred products with a few keys each is a few thousand comparisons of short words.
 *
 * Score. Both keys are cut into words. A word of one key pairs with the closest word of the other when their edit
 * similarity (1 - Levenshtein distance / longer length) is at least [WORD_MIN] (0.75, so one typo in a word of 4 to 7
 * letters, two in 8 or more). Words of 3 letters or less and words with a digit must be equal: "cola" vs "cole" or
 * "coca 1" vs "coca 2" are different things. The score is the mean of two ratios of the paired similarity: over the
 * shorter key (a dropped brand costs little) and over the average length (Dice, a missing word costs more). One word
 * typo of a one word name scores 0.9; "galbani mascarpone" vs "mascarpone" scores 0.75.
 *
 * Thresholds.
 * - [AUTO_MIN] 0.9, strict. The line is linked and its key stored as an alias. It needs all of: every word of both keys
 *   paired (no word left over, which is what separates "lait demi ecreme" from "lait ecreme" or "lait entier", whose
 *   extra or different word is the whole difference), a unit equal to the product's when both are known, and a unit
 *   price within [PRICE_RATIO] (30 %) of the product's last one when both are known. In practice only typos and
 *   spacing or punctuation variants of the same name pass.
 * - [SUGGEST_MIN] 0.6. Between this and an auto link, or when the unit price differs, the user is asked "Same as X?".
 *   Below, nothing is shown, since a wrong suggestion on every line is noise. "lait demi ecreme" vs "lait entier"
 *   scores 0.45 and is never offered.
 * A different known unit rules a product out in both cases: a weighed and a counted product are not the same.
 */
object ProductMatcher {
    const val AUTO_MIN = 0.9
    const val SUGGEST_MIN = 0.6
    const val WORD_MIN = 0.75
    const val PRICE_RATIO = 0.3
    private const val EPS = 1e-9

    /**
     * The best match of [key] among [products], or null. [unit] is "" for pieces (null counts as unknown) and
     * [unitPriceMinor] the price of one unit on the line. On a tie the lower product id wins, so the result is stable.
     */
    fun best(key: String, unit: String?, unitPriceMinor: Long?, products: List<KnownProduct>): ProductMatch? {
        val words = key.split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        var best: ProductMatch? = null
        for (product in products.sortedBy { it.id }) {
            if (product.unit != null && unit != null && product.unit != unit) continue
            val scored = product.keys.map { score(words, it.split(' ').filter(String::isNotEmpty)) }.maxByOrNull { it.first } ?: continue
            val (score, complete) = scored
            if (score < SUGGEST_MIN - EPS) continue
            val priceAgrees = pricesAgree(unitPriceMinor, product.unitPriceMinor)
            val level = if (score >= AUTO_MIN - EPS && complete && priceAgrees) MatchLevel.AUTO else MatchLevel.SUGGEST
            val candidate = ProductMatch(product, score, level)
            if (best == null || better(candidate, best)) best = candidate
        }
        return best
    }

    private fun better(a: ProductMatch, b: ProductMatch): Boolean =
        if (a.level != b.level) a.level == MatchLevel.AUTO else a.score > b.score

    private fun pricesAgree(line: Long?, known: Long?): Boolean {
        if (line == null || known == null || line <= 0 || known <= 0) return true
        return kotlin.math.abs(line - known).toDouble() / known <= PRICE_RATIO
    }

    /** The score of two word lists, and whether every word of both was paired. */
    internal fun score(a: List<String>, b: List<String>): Pair<Double, Boolean> {
        if (a.isEmpty() || b.isEmpty()) return 0.0 to false
        val (small, large) = if (a.size <= b.size) a to b else b to a
        val used = BooleanArray(large.size)
        var sum = 0.0
        var paired = 0
        for (word in small) {
            var bestIndex = -1
            var bestSim = 0.0
            for (i in large.indices) {
                if (used[i]) continue
                val sim = wordSimilarity(word, large[i])
                if (sim > bestSim) { bestSim = sim; bestIndex = i }
            }
            if (bestIndex >= 0) { used[bestIndex] = true; sum += bestSim; paired++ }
        }
        val coverage = sum / small.size
        val dice = 2 * sum / (a.size + b.size)
        return (coverage + dice) / 2 to (paired == small.size && a.size == b.size)
    }

    /** 1 for equal words, the edit similarity for close ones, 0 for words that must be equal or are too far. */
    internal fun wordSimilarity(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.length <= 3 || b.length <= 3 || a.any { it.isDigit() } || b.any { it.isDigit() }) return 0.0
        val sim = 1.0 - levenshtein(a, b).toDouble() / maxOf(a.length, b.length)
        return if (sim >= WORD_MIN) sim else 0.0
    }

    internal fun levenshtein(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }
}
