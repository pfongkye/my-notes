package dev.pfongkye.ideas.expenses

import java.time.LocalDate

/**
 * How a receipt was paid, in minor units. Every field is null when the receipt does not show it. [totalMinor] is the
 * amount paid in all. [cardMinor] is what left the bank account (the amount a bank movement should match), the
 * [voucherMinor] of meal vouchers or lunch cards, [cashMinor] and [otherMinor] (gift voucher, loyalty balance, credit
 * note) are paid some other way. [discountMinor] is the sum of the reductions printed on the receipt, it is not a payment.
 */
data class ReceiptPayments(
    val totalMinor: Long? = null,
    val cardMinor: Long? = null,
    val voucherMinor: Long? = null,
    val cashMinor: Long? = null,
    val otherMinor: Long? = null,
    val discountMinor: Long? = null,
) {
    /** True when nothing besides the total is known. */
    val isBlank: Boolean get() = cardMinor == null && voucherMinor == null && cashMinor == null && otherMinor == null && discountMinor == null

    /** This reading with the fields it lacks taken from [other]. The total of this reading is never replaced. */
    fun filledFrom(other: ReceiptPayments?): ReceiptPayments = if (other == null) this else ReceiptPayments(
        totalMinor = totalMinor ?: other.totalMinor,
        cardMinor = cardMinor ?: other.cardMinor,
        voucherMinor = voucherMinor ?: other.voucherMinor,
        cashMinor = cashMinor ?: other.cashMinor,
        otherMinor = otherMinor ?: other.otherMinor,
        discountMinor = discountMinor ?: other.discountMinor,
    )
}

/** The shop, the place and the moment printed on a receipt. Every field is null when not found. [timeMinuteOfDay] is 0..1439. */
data class ReceiptStoreInfo(
    val name: String? = null,
    val address: String? = null,
    val postcode: String? = null,
    val town: String? = null,
    val date: LocalDate? = null,
    val timeMinuteOfDay: Int? = null,
) {
    val isBlank: Boolean get() = name == null && address == null && postcode == null && town == null && date == null && timeMinuteOfDay == null

    fun filledFrom(other: ReceiptStoreInfo?): ReceiptStoreInfo = if (other == null) this else ReceiptStoreInfo(
        name = name ?: other.name,
        address = address ?: other.address,
        postcode = postcode ?: other.postcode,
        town = town ?: other.town,
        date = date ?: other.date,
        timeMinuteOfDay = timeMinuteOfDay ?: other.timeMinuteOfDay,
    )
}

/**
 * Reads the payment lines and the shop block of a receipt text, without AI. It exists so that a receipt paid with a
 * lunch card plus a bank card can be matched to the bank movement (which only holds the card part), see the receipt
 * linking. Keywords are compared on text without accents or case, with punctuation as spaces, so OCR variants such as
 * "C.B.", "TITRE-RESTAURANT" or "ESPECES" are the same. Pure JVM. Typical French layout (Intermarche, Carrefour, Lidl).
 */
object ReceiptPaymentParser {
    private enum class Kind { CARD, VOUCHER, CASH, OTHER, DISCOUNT }

    private val voucher = listOf(
        "titre restaurant", "titres restaurant", "ticket restaurant", "tickets restaurant", "titre resto", "ticket resto", "cheque dejeuner",
        "carte dejeuner", "carte restaurant", "up dejeuner", "swile", "edenred", "pluxee", "sodexo", "bimpli", "apetiz", "tr",
    )
    private val other = listOf("bon d achat", "cagnotte", "avantage carte", "avoir", "bon de reduction", "carte cadeau")
    private val cash = listOf("especes", "espece")
    private val card = listOf(
        "carte bancaire", "paiement cb", "cb emv", "cb", "c b", "contactless", "sans contact", "visa", "mastercard", "cb sans contact",
    )
    private val discount = listOf("total remises", "remise totale", "vous avez economise", "total economies", "remises immediates", "remises", "remise")

    /** A line with one of these shows no payment: change, what is eligible for vouchers, a loyalty statement. */
    private val notPayment = listOf(
        "rendu", "rendre", "eligible", "montant du", "total ttc", "net a payer", "reste", "solde", "cumule", "total avantages",
        "mes avantages", "avantages promotionnels", "points", "tva",
    )

    private val timeRegex = Regex("(?<![\\d:])([01]?\\d|2[0-3])\\s?[:hH]\\s?([0-5]\\d)(?![\\d])")
    private val postcodeLine = Regex("(?<!\\d)(\\d{5})(?!\\d)\\s+([\\p{L}][\\p{L}' \\-]*)")
    private val streetWords = Regex("(?<![a-z])(rue|avenue|av|bd|boulevard|chemin|route|place|allee|impasse|zone|za|zac|quai|cours|lieu dit|rn|rd|centre commercial|cc)(?![a-z])")

    private fun key(text: String): String =
        ExpenseTextParser.normalize(text).replace(Regex("[-_.'’:*/]+"), " ").replace(Regex("\\s+"), " ").trim()

    private fun String.hasWord(word: String) = Regex("(?<![a-z0-9])${Regex.escape(word)}(?![a-z0-9])").containsMatchIn(this)

    private fun kindOf(line: String): Kind? {
        if (notPayment.any { line.contains(it) }) return null
        return when {
            discount.any { line.hasWord(it) } -> Kind.DISCOUNT
            voucher.any { line.hasWord(it) } -> Kind.VOUCHER
            other.any { line.hasWord(it) } -> Kind.OTHER
            cash.any { line.hasWord(it) } -> Kind.CASH
            card.any { line.hasWord(it) } -> Kind.CARD
            else -> null
        }
    }

    /**
     * The payments of the receipt [text]. [totalMinor] is the amount paid as the total parser found it. Null when no payment
     * line and no discount was found. An amount of zero ("ESPECES 0,00") is not a payment.
     */
    fun payments(text: String, digits: Int, totalMinor: Long?): ReceiptPayments? {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val keys = lines.map(::key)
        val found = mutableMapOf<Kind, MutableList<Long>>()
        // The discount keywords are tried from the most to the least specific, the last matching line of the first keyword that has an amount wins.
        for (i in lines.indices) {
            val kind = kindOf(keys[i]) ?: continue
            val amount = amountOnOrAfter(lines, keys, i, digits) ?: continue
            found.getOrPut(kind) { mutableListOf() }.add(amount)
        }
        fun sum(kind: Kind): Long? {
            val all = found[kind] ?: return null
            if (kind == Kind.DISCOUNT) return specificDiscount(lines, keys, digits)
            val total = all.sum()
            // The same payment is often printed twice (EMV block and recap): when the sum is more than the receipt, count each amount once.
            val value = if (totalMinor != null && total > totalMinor) all.distinct().sum() else total
            return value.takeIf { it > 0 }
        }
        val result = ReceiptPayments(
            totalMinor = totalMinor,
            cardMinor = sum(Kind.CARD),
            voucherMinor = sum(Kind.VOUCHER),
            cashMinor = sum(Kind.CASH),
            otherMinor = sum(Kind.OTHER),
            discountMinor = sum(Kind.DISCOUNT)?.takeIf { it > 0 },
        )
        return result.takeUnless { it.isBlank }
    }

    private fun specificDiscount(lines: List<String>, keys: List<String>, digits: Int): Long? {
        for (word in discount) {
            for (i in keys.indices.reversed()) {
                if (!keys[i].hasWord(word) || notPayment.any { keys[i].contains(it) }) continue
                amountOnOrAfter(lines, keys, i, digits)?.takeIf { it > 0 }?.let { return it }
            }
        }
        return null
    }

    /** The last amount of line [i], else the first of the next line when that line is not a labelled line itself. */
    private fun amountOnOrAfter(lines: List<String>, keys: List<String>, i: Int, digits: Int): Long? {
        ReceiptTextParser.amountsOf(lines[i], digits).lastOrNull()?.let { return it }
        val next = lines.getOrNull(i + 1) ?: return null
        if (kindOf(keys[i + 1]) != null) return null
        return ReceiptTextParser.amountsOf(next, digits).firstOrNull()
    }

    /**
     * The shop block of [text]: postcode and town of the first top line that has them, the address line above it, the
     * time of day, and the [name] and [date] the caller already read (the total parser's merchant and date).
     */
    fun store(text: String, name: String?, date: LocalDate?): ReceiptStoreInfo? {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        var postcode: String? = null
        var town: String? = null
        var address: String? = null
        for ((i, line) in lines.take(TOP_LINES).withIndex()) {
            val m = postcodeLine.find(line) ?: continue
            val candidate = townOf(m.groupValues[2]) ?: continue
            postcode = m.groupValues[1]
            town = candidate
            val before = line.substring(0, m.range.first).trim(' ', ',', '-')
            val previous = lines.getOrNull(i - 1)
            address = when {
                before.length >= 4 && before.any(Char::isDigit) -> before
                previous != null && key(previous).let { k -> streetWords.containsMatchIn(k) || previous.firstOrNull()?.isDigit() == true } -> previous
                else -> null
            }?.let(::tidy)
            break
        }
        val time = lines.firstNotNullOfOrNull { l -> timeRegex.find(l)?.let { it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt() } }
        val info = ReceiptStoreInfo(name, address, postcode, town, date, time)
        return info.takeUnless { it.isBlank }
    }

    private const val TOP_LINES = 12

    /** The town words of the text after a postcode: letters up to the first word with a digit (a phone number). */
    private fun townOf(text: String): String? {
        val words = text.trim().split(Regex("\\s+")).takeWhile { w -> w.none(Char::isDigit) }
        val town = words.joinToString(" ").trim(' ', '-', ',')
        if (town.count(Char::isLetter) < 2) return null
        return tidy(town)
    }

    /** SHOUTING text becomes "Saint-Medard-en-Jalles"; mixed case is left as printed. */
    private fun tidy(text: String): String {
        val s = text.replace(Regex("\\s+"), " ").trim()
        if (s.any { it.isLowerCase() }) return s
        return s.lowercase().split(' ').joinToString(" ") { w -> w.split('-').joinToString("-") { p -> p.replaceFirstChar { it.uppercase() } } }
    }
}
