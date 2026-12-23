package dev.pfongkye.ideas.expenses

import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

/** Amounts are whole numbers of minor units (cents) so sums never drift. Pure JVM. */
object Money {
    /** Formats [minor] as a price in [currencyCode] for [locale], for example "1,50 €" or "$1.50". */
    fun format(minor: Long, currencyCode: String, locale: Locale = Locale.getDefault()): String {
        val currency = runCatching { Currency.getInstance(currencyCode) }.getOrNull()
        val digits = currency?.defaultFractionDigits?.coerceAtLeast(0) ?: 2
        val format = NumberFormat.getCurrencyInstance(locale)
        if (currency != null) format.currency = currency
        format.minimumFractionDigits = digits
        format.maximumFractionDigits = digits
        return format.format(java.math.BigDecimal.valueOf(minor, digits))
    }

    /** Number of minor unit digits of [currencyCode] (0 for JPY, 3 for KWD), or 2 when the code is unknown. */
    fun digitsOf(currencyCode: String): Int =
        runCatching { Currency.getInstance(currencyCode).defaultFractionDigits }.getOrNull()?.takeIf { it >= 0 } ?: 2

    /** The plain editable text of [minor], with a point, for example "12.40". */
    fun plain(minor: Long, digits: Int = 2): String = java.math.BigDecimal.valueOf(minor, digits).toPlainString()

    /**
     * Reads a typed amount into minor units, or null when it is not a number. A comma or a point is the decimal
     * mark when one or two digits follow it. Three digits after a single mark mean thousands ("1,234" is 1234), except for a currency with 3 minor digits.
     * [digits] is the number of minor unit digits of the currency, see [digitsOf].
     * Spaces, currency signs and codes around the number are ignored.
     */
    fun parse(text: String, digits: Int = 2): Long? {
        val cleaned = text.trim().replace(Regex("[^0-9.,]"), "")
        if (cleaned.isEmpty() || cleaned.none { it.isDigit() }) return null
        val lastMark = cleaned.lastIndexOfAny(charArrayOf('.', ','))
        var whole = cleaned.filter { it.isDigit() }
        var fraction = ""
        if (lastMark >= 0) {
            val after = cleaned.substring(lastMark + 1)
            val before = cleaned.substring(0, lastMark).filter { it.isDigit() }
            val thousands = after.length == 3 && digits < 3 && before.isNotEmpty() && before.trimStart('0').isNotEmpty()
            if (!thousands) {
                whole = before
                fraction = after
            }
        }
        val wholeValue = if (whole.isEmpty()) 0L else whole.toLongOrNull() ?: return null
        var scale = 1L
        repeat(digits) { scale *= 10 }
        val fractionValue = fraction.padEnd(digits, '0').take(digits).takeIf { it.isNotEmpty() }?.toLong() ?: 0L
        return wholeValue * scale + fractionValue
    }
}
