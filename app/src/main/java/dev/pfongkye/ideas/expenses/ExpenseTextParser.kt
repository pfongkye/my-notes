package dev.pfongkye.ideas.expenses

import java.time.DayOfWeek
import java.time.LocalDate

/** What was understood from a typed or spoken line. A null field means the parser was not sure, so the UI asks. */
data class ExpenseDraft(
    /** Total paid in minor units. */
    val amountMinor: Long? = null,
    val title: String? = null,
    val quantity: Int? = null,
    /** Key of a default category found from keywords, for example "Food". Set only when no category list was given. */
    val categoryKey: String? = null,
    /** Category id of an item bought before with the same name, or of the active category the words point to. */
    val categoryId: Long? = null,
    val date: LocalDate? = null,
    /** How a receipt was paid (card, vouchers, cash, discounts). Set by the receipt parsers only. */
    val payments: ReceiptPayments? = null,
    /** The shop block of a receipt (name, address, postcode, town, date, time). Set by the receipt parsers only. */
    val store: ReceiptStoreInfo? = null,
)

/** An item bought before, as the parser needs it. */
data class HistoryItem(val name: String, val categoryId: Long?)

/**
 * Turns free text in English or French into an [ExpenseDraft]: "coffee 1.50", "12,40 lunch at Lidl",
 * "3 x bread 1.20 each", "yesterday taxi 18", "hier pain 1,10". No AI and no network. Pure JVM.
 */
object ExpenseTextParser {
    private val number = "\\d+(?:[.,]\\d+)?"
    private val amountRegex = Regex("(?<![\\p{L}\\d])([€$£])?\\s?($number)\\s?(€|\\$|£|eur(?:os?)?\\b|usd\\b|gbp\\b)?", RegexOption.IGNORE_CASE)
    private val quantityRegex = Regex("(?<![\\p{L}\\d.,])(\\d{1,3})\\s?[x×]\\s+|\\s[x×]\\s?(\\d{1,3})(?![\\p{L}\\d.,])", RegexOption.IGNORE_CASE)
    private val eachRegex = Regex("\\b(each|per piece|per item|a piece|chacun|chacune|pièce|piece|l'unité|l’unité|unité|la pièce|/u)\\b", RegexOption.IGNORE_CASE)
    private val edgeWords = setOf("at", "for", "of", "on", "the", "a", "an", "chez", "à", "a", "de", "du", "des", "pour", "le", "la", "les", "un", "une", "au", "aux", "d'", "-")

    private val relativeDays = listOf(
        Regex("\\b(day before yesterday|avant-hier|avant hier)\\b", RegexOption.IGNORE_CASE) to -2L,
        Regex("\\b(yesterday|hier)\\b", RegexOption.IGNORE_CASE) to -1L,
        Regex("\\b(today|aujourd'hui|aujourd’hui|ce jour)\\b", RegexOption.IGNORE_CASE) to 0L,
    )
    private val weekdays: Map<String, DayOfWeek> = mapOf(
        "monday" to DayOfWeek.MONDAY, "tuesday" to DayOfWeek.TUESDAY, "wednesday" to DayOfWeek.WEDNESDAY,
        "thursday" to DayOfWeek.THURSDAY, "friday" to DayOfWeek.FRIDAY, "saturday" to DayOfWeek.SATURDAY,
        "sunday" to DayOfWeek.SUNDAY, "lundi" to DayOfWeek.MONDAY, "mardi" to DayOfWeek.TUESDAY,
        "mercredi" to DayOfWeek.WEDNESDAY, "jeudi" to DayOfWeek.THURSDAY, "vendredi" to DayOfWeek.FRIDAY,
        "samedi" to DayOfWeek.SATURDAY, "dimanche" to DayOfWeek.SUNDAY,
    )
    private val weekdayRegex = Regex("\\b(${weekdays.keys.joinToString("|")})\\b", RegexOption.IGNORE_CASE)

    /** Lower case without accents, for comparing names. Also the key of an item bought before. */
    fun normalize(text: String): String =
        java.text.Normalizer.normalize(text.lowercase().trim(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("\\s+"), " ")

    fun parse(text: String, today: LocalDate, history: List<HistoryItem> = emptyList(), digits: Int = 2, categories: List<ParserCategory>? = null): ExpenseDraft {
        var rest = text.trim()
        if (rest.isEmpty()) return ExpenseDraft()

        // Date words.
        var date: LocalDate? = null
        for ((regex, offset) in relativeDays) {
            val m = regex.find(rest) ?: continue
            date = today.plusDays(offset)
            rest = rest.removeRange(m.range)
            break
        }
        if (date == null) {
            weekdayRegex.find(rest)?.let { m ->
                val target = weekdays.getValue(m.value.lowercase())
                val back = (today.dayOfWeek.value - target.value + 7) % 7
                date = today.minusDays(back.toLong())
                rest = rest.removeRange(m.range)
            }
        }

        // Quantity: "3 x bread" or "bread x3".
        var quantity: Int? = null
        quantityRegex.find(rest)?.let { m ->
            quantity = (m.groupValues[1].ifEmpty { m.groupValues[2] }).toIntOrNull()?.takeIf { it > 0 }
            if (quantity != null) rest = rest.replaceRange(m.range, " ")
        }

        // Unit price marker.
        val each = eachRegex.find(rest)
        if (each != null) rest = rest.removeRange(each.range)

        // Amount: with a currency sign first, then one with decimals, otherwise the last number.
        val candidates = amountRegex.findAll(rest).toList()
        val chosen = candidates.firstOrNull { it.groupValues[1].isNotEmpty() || it.groupValues[3].isNotEmpty() }
            ?: candidates.firstOrNull { it.groupValues[2].contains('.') || it.groupValues[2].contains(',') }
            ?: candidates.lastOrNull()
        var amount: Long? = null
        if (chosen != null) {
            amount = Money.parse(chosen.groupValues[2], digits)
            rest = rest.removeRange(chosen.range)
        }
        if (amount != null && each != null && quantity != null) amount *= quantity!!

        val title = cleanTitle(rest)
        val key = title?.let { normalize(it) }
        val fromHistory = key?.let { k -> history.firstOrNull { normalize(it.name) == k } ?: history.firstOrNull { normalize(it.name).let { n -> n.isNotEmpty() && (k.contains(n) || n.contains(k)) } } }
        val words = Regex("[\\p{L}'’-]+").findAll(text.lowercase()).map { it.value }.toList()
        // With a category list, the user's labels win, then the keywords of the default categories still active.
        val matched = categories?.let { CategoryMatcher.byLabel(text, it) ?: CategoryMatcher.byKeyword(words, it) }
        val categoryKey = if (categories == null) words.firstNotNullOfOrNull { ExpenseCategories.keyFor(it) } else null

        return ExpenseDraft(
            amountMinor = amount,
            title = title,
            quantity = quantity,
            categoryKey = categoryKey,
            categoryId = fromHistory?.categoryId ?: matched?.id,
            date = date,
        )
    }

    private fun cleanTitle(raw: String): String? {
        val words = raw.replace(Regex("[€$£]"), " ").split(Regex("\\s+")).filter { it.isNotBlank() }.toMutableList()
        while (words.isNotEmpty() && words.first().lowercase() in edgeWords) words.removeAt(0)
        while (words.isNotEmpty() && words.last().lowercase() in edgeWords) words.removeAt(words.lastIndex)
        val title = words.joinToString(" ").trim(' ', ',', ';', ':', '-')
        return title.takeIf { it.isNotEmpty() }?.replaceFirstChar { it.uppercase() }
    }
}
