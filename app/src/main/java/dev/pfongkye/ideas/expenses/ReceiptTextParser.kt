package dev.pfongkye.ideas.expenses

import java.time.LocalDate
import java.time.Month

/**
 * Reads the text of a receipt (what an image reader returned) into an [ExpenseDraft]: the total, the merchant as the
 * title, the date and a category guessed from the words. English and French. No AI and no network. Pure JVM.
 * A field is null when the text does not give it with enough certainty, so the sheet leaves it to the user.
 */
object ReceiptTextParser {
    /** Total keywords from the most to the least specific, compared on text without accents and in lower case. */
    private val totalKeywords = listOf(
        "net a payer", "montant du", "total ttc", "total a payer", "montant a payer", "montant total", "total amount", "amount due",
        "grand total", "balance due", "total due", "a payer", "total", "montant", "ttc", "cb emv", "carte bancaire",
    )

    /** A line with one of these is not the total, even when it says "total". */
    private val notTotal = listOf(
        "sous-total", "sous total", "subtotal", "sub total", "tva", "vat", "tax", "hors taxe", "total ht", "ht ", "rendu", "change",
        "especes", "cash", "points", "remise", "discount", "economie", "saving", "articles", "items", "nombre",
        "solde", "avantage", "eligible", "a rendre", "fidelite", "loyalty",
    )

    private val skipForTitle = listOf(
        "ticket", "facture", "recu", "receipt", "invoice", "merci", "thank", "bienvenue", "welcome", "caisse", "tel", "siret", "siren",
        "www", "http", "@", "tva", "vat", "date", "heure", "carte", "client",
    )

    private val months: Map<String, Month> = buildMap {
        val names = listOf(
            listOf("january", "janvier", "jan"), listOf("february", "fevrier", "feb", "fev"), listOf("march", "mars", "mar"),
            listOf("april", "avril", "apr", "avr"), listOf("may", "mai"), listOf("june", "juin", "jun"),
            listOf("july", "juillet", "jul", "juil"), listOf("august", "aout", "aug"), listOf("september", "septembre", "sep", "sept"),
            listOf("october", "octobre", "oct"), listOf("november", "novembre", "nov"), listOf("december", "decembre", "dec"),
        )
        names.forEachIndexed { i, list -> list.forEach { put(it, Month.of(i + 1)) } }
    }

    private val numericDate = Regex("(?<!\\d)(\\d{1,2})[/.\\-](\\d{1,2})[/.\\-](\\d{4}|\\d{2})(?!\\d)")
    private val isoDate = Regex("(?<!\\d)(\\d{4})-(\\d{2})-(\\d{2})(?!\\d)")
    private val wordDate = Regex("(?<!\\d)(\\d{1,2})(?:er)?\\s+([\\p{L}]{3,10})\\.?,?\\s+(\\d{4})(?!\\d)")
    private val wordDateUs = Regex("([\\p{L}]{3,10})\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?,?\\s+(\\d{4})(?!\\d)")

    fun parse(text: String, today: LocalDate, history: List<HistoryItem> = emptyList(), digits: Int = 2, categories: List<ParserCategory>? = null): ExpenseDraft {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return ExpenseDraft()
        val title = merchant(lines)
        val key = title?.let { ExpenseTextParser.normalize(it) }
        val fromHistory = key?.let { k -> history.firstOrNull { ExpenseTextParser.normalize(it.name) == k } }
        val matched = categories?.let { category(title, text, it) }
        val amount = total(lines, digits)
        val date = date(text, today)
        return ExpenseDraft(
            amountMinor = amount,
            title = title,
            categoryKey = if (categories == null) category(title, text) else null,
            categoryId = fromHistory?.categoryId ?: matched?.id,
            date = date,
            payments = ReceiptPaymentParser.payments(text, digits, amount),
            store = ReceiptPaymentParser.store(text, title, date),
        )
    }

    // Amounts ------------------------------------------------------------------------------------------------------

    private fun amountRegex(digits: Int) =
        if (digits == 0) Regex("(?<![\\d.,])\\d{1,3}(?:[ .,\\u00a0\\u202f]\\d{3})+(?![\\d])|(?<![\\d.,])\\d+(?![\\d.,])")
        else Regex("(?<![\\d.,])\\d{1,3}(?:[ .,\\u00a0\\u202f]\\d{3})*[.,]\\d{1,$digits}(?!\\d|[.,]\\d)|(?<![\\d.,])\\d+[.,]\\d{1,$digits}(?!\\d|[.,]\\d)")

    internal fun amountsOf(line: String, digits: Int): List<Long> =
        amountRegex(digits).findAll(line).mapNotNull { m ->
            val raw = m.value.replace(Regex("[ \\u00a0\\u202f]"), "")
            if (digits == 0) raw.filter(Char::isDigit).toLongOrNull() else Money.parse(raw, digits)
        }.filter { it > 0 }.toList()

    private fun total(lines: List<String>, digits: Int): Long? {
        val normalized = lines.map { ExpenseTextParser.normalize(it) }
        for (keyword in totalKeywords) {
            // The last matching line wins: a receipt ends with its total.
            for (i in normalized.indices.reversed()) {
                val line = normalized[i]
                if (!line.containsWord(keyword) || notTotal.any { line.contains(it) && !keyword.contains(it.trim()) }) continue
                val here = amountsOf(lines[i], digits)
                if (here.isNotEmpty()) return here.last()
                // Some receipts print the amount on the line under the word.
                val next = lines.getOrNull(i + 1)?.let { amountsOf(it, digits) }.orEmpty()
                if (next.isNotEmpty() && normalized[i + 1].let { n -> notTotal.none { n.contains(it) } }) return next.first()
            }
        }
        // No keyword: the largest amount that is not a tax, change or subtotal line.
        return normalized.indices
            .filter { i -> notTotal.none { normalized[i].contains(it) } }
            .flatMap { amountsOf(lines[it], digits) }
            .maxOrNull()
    }

    private fun String.containsWord(word: String): Boolean = Regex("(?<![a-z])${Regex.escape(word)}(?![a-z])").containsMatchIn(this)

    // Date ---------------------------------------------------------------------------------------------------------

    private fun date(text: String, today: LocalDate): LocalDate? {
        val plain = ExpenseTextParser.normalize(text)
        val found = mutableListOf<LocalDate>()
        isoDate.findAll(plain).forEach { m -> safeDate(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())?.let(found::add) }
        numericDate.findAll(plain).forEach { m ->
            val a = m.groupValues[1].toInt()
            val b = m.groupValues[2].toInt()
            var year = m.groupValues[3].toInt()
            if (m.groupValues[3].length == 2) year += 2000
            // Day first, as on French receipts. Month first only when the day-first reading is impossible.
            (safeDate(year, b, a) ?: safeDate(year, a, b))?.let(found::add)
        }
        wordDate.findAll(plain).forEach { m ->
            months[m.groupValues[2]]?.let { month -> safeDate(m.groupValues[3].toInt(), month.value, m.groupValues[1].toInt())?.let(found::add) }
        }
        wordDateUs.findAll(plain).forEach { m ->
            months[m.groupValues[1]]?.let { month -> safeDate(m.groupValues[3].toInt(), month.value, m.groupValues[2].toInt())?.let(found::add) }
        }
        // A receipt is not from the future (one day of margin for time zones), nor from long ago.
        return found.firstOrNull { !it.isAfter(today.plusDays(1)) && it.isAfter(today.minusYears(5)) }
    }

    private fun safeDate(year: Int, month: Int, day: Int): LocalDate? = runCatching { LocalDate.of(year, month, day) }.getOrNull()

    // Merchant and category ------------------------------------------------------------------------------------------

    /** The first of the top lines that looks like a name: letters, not a keyword line, not an address or a phone number. */
    private fun merchant(lines: List<String>): String? {
        val candidate = lines.take(6).firstOrNull { line ->
            val n = ExpenseTextParser.normalize(line)
            val letters = line.count(Char::isLetter)
            letters >= 3 && letters >= line.length / 2 && skipForTitle.none { Regex("(?<![a-z])${Regex.escape(it)}").containsMatchIn(n) } &&
                !n.matches(Regex("^\\d+\\s.*(rue|avenue|av|bd|boulevard|street|st|road|place)\\b.*")) &&
                totalKeywords.none { n.containsWord(it) }
        } ?: return null
        var name = candidate.replace(Regex("[*#_=~|]+"), " ").replace(Regex("\\s+"), " ").trim(' ', '-', ',', '.')
        if (name.length > 40) name = name.take(40).trimEnd()
        // SHOUTING names become "Lidl" or "Cafe Du Port".
        if (name.any(Char::isLetter) && name == name.uppercase()) name = name.lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
        return name.takeIf { it.isNotEmpty() }
    }

    /** The category of the merchant name first, then the one that the most words of the receipt point to. */
    private fun category(title: String?, text: String): String? {
        fun wordsOf(s: String) = Regex("[\\p{L}'’-]+").findAll(s.lowercase()).map { it.value }.toList()
        title?.let { t -> wordsOf(t).firstNotNullOfOrNull { ExpenseCategories.keyFor(it) } }?.let { return it }
        return wordsOf(text).mapNotNull { ExpenseCategories.keyFor(it) }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
    }

    /** Same as above for the active categories: the label the user typed, then the default keywords still active. */
    private fun category(title: String?, text: String, categories: List<ParserCategory>): ParserCategory? {
        fun wordsOf(s: String) = Regex("[\\p{L}'’-]+").findAll(s.lowercase()).map { it.value }.toList()
        title?.let { t -> CategoryMatcher.byLabel(t, categories) ?: CategoryMatcher.byKeyword(wordsOf(t), categories) }?.let { return it }
        return CategoryMatcher.byLabel(text, categories) ?: CategoryMatcher.mostFrequentKeyword(wordsOf(text), categories)
    }
}
