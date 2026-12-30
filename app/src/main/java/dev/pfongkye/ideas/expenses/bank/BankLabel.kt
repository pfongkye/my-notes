package dev.pfongkye.ideas.expenses.bank

import dev.pfongkye.ideas.expenses.ProductNormaliser

/**
 * Cleans the text a French bank prints for a card payment ("CB CARREFOUR MARKET 12/03 CARTE 4974XXXXXXXX1234") down to
 * the merchant, so it can be compared with the title of an expense and with a later movement of the same purchase.
 * The steps are fixed and offline.
 */
object BankLabel {
    private val cardNumber = Regex("""(?i)\b(?:x{2,}|\*{2,}|\d{4}[x*]{2,})[x*\d]*\b|\b\d{6,}\b""")
    private val date = Regex("""\b\d{1,2}[/.]\d{1,2}(?:[/.]\d{2,4})?\b""")
    private val prefixWords = Regex(
        """(?i)\b(?:cb|prlv|prelevement|prélèvement|carte|vir|virement|paiement|pmt|achat|sepa|inst|facture|fact|retrait|dab)\b\*?""",
    )
    private val spaces = Regex("""\s+""")

    /** The merchant text with the payment words, dates and card numbers removed. Case is kept, for a draft title. */
    fun clean(raw: String): String =
        raw.replace(cardNumber, " ").replace(date, " ").replace(prefixWords, " ").replace(Regex("""[*#]"""), " ")
            .replace(spaces, " ").trim()

    /** The comparison key of [raw]: [clean], then the same normaliser the products use. */
    fun key(raw: String): String = ProductNormaliser.key(clean(raw))

    /**
     * True when two labels can be the same merchant: they share a word of at least 3 characters, or a word of one starts
     * with a word of the other (at least 4 characters), which covers "CARREFOUR" and "CARREFOUR MARKET LYON".
     */
    fun similar(a: String, b: String): Boolean {
        val ta = key(a).split(' ').filter { it.length >= 3 }
        val tb = key(b).split(' ').filter { it.length >= 3 }
        return ta.any { x -> tb.any { y -> x == y || (minOf(x.length, y.length) >= 4 && (x.startsWith(y) || y.startsWith(x))) } }
    }
}
