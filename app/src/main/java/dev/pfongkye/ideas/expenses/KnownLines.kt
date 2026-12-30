package dev.pfongkye.ideas.expenses

/**
 * Receipt lines against the products the user already has. A line is known when its key is the key or an alias of a
 * product, or when [ProductMatcher] is sure enough to link it by itself ([MatchLevel.AUTO]). Pure JVM.
 */
internal object KnownLines {
    /** The product of [line], or null. [exact] is true when its key is a product key or alias, so the name is already right. */
    private fun find(line: ReceiptLine, known: List<KnownProduct>): Pair<KnownProduct, Boolean>? {
        val key = ProductNormaliser.key(line.name)
        if (key.isEmpty()) return null
        known.firstOrNull { key in it.keys }?.let { return it to true }
        val match = ProductMatcher.best(key, line.quantity.unit.orEmpty(), line.unitPriceMinor, known)
        return match?.takeIf { it.level == MatchLevel.AUTO }?.let { it.product to false }
    }

    /** True when there is at least one line and every line is known. */
    fun allKnown(lines: List<ReceiptLine>, known: List<KnownProduct>): Boolean =
        lines.isNotEmpty() && known.isNotEmpty() && lines.all { find(it, known) != null }

    /**
     * Lines with a name misread by the OCR replaced by the name of the product they match. Other lines are untouched.
     * Only for the offline parser, whose names come from OCR. Model-produced names are kept as the model read them: saving
     * still links the line to the matching product, so nothing is lost by leaving the receipt wording.
     */
    fun correct(lines: List<ReceiptLine>, known: List<KnownProduct>): List<ReceiptLine> {
        if (known.isEmpty()) return lines
        return lines.map { line ->
            val (product, exact) = find(line, known) ?: return@map line
            if (exact || product.name == line.name) line else line.copy(name = product.name)
        }
    }
}
