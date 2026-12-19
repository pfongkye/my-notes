package dev.pfongkye.ideas.ai.ondevice

/**
 * Word error rate between two transcripts: word edits (substitutions, insertions, deletions) divided by
 * the number of words in the reference. Case and punctuation are ignored. It can exceed 1.0 when the
 * hypothesis has many extra words. The "reference" is whatever text the caller trusts: the test screen
 * passes the cloud transcript, which is not ground truth, so the result measures agreement only.
 */
object WordErrorRate {
    fun words(text: String): List<String> =
        text.lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").split(' ').filter { it.isNotEmpty() }

    /** Returns null when the reference has no words, since the rate is then undefined. */
    fun compute(reference: String, hypothesis: String): Double? {
        val ref = words(reference)
        if (ref.isEmpty()) return null
        return editDistance(ref, words(hypothesis)).toDouble() / ref.size
    }

    private fun editDistance(a: List<String>, b: List<String>): Int {
        var previous = IntArray(b.size + 1) { it }
        for (i in 1..a.size) {
            val current = IntArray(b.size + 1)
            current[0] = i
            for (j in 1..b.size) {
                val substitution = previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(substitution, previous[j] + 1, current[j - 1] + 1)
            }
            previous = current
        }
        return previous[b.size]
    }
}
