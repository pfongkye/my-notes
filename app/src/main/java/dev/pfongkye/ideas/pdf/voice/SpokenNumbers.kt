package dev.pfongkye.ideas.pdf.voice

import java.text.Normalizer
import java.time.LocalDate
import java.util.Locale

/**
 * Turns spoken numbers, dates and phone numbers of a transcript into digits, in French and English.
 * Pure text in, text out, so it is tested with plain examples (see DictationCleanerTest).
 *
 * What it does, and what it leaves alone on purpose:
 * - A date needs a day, a month name and a year: "trois mars deux mille quinze" becomes 03/03/2015. The output is
 *   always day/month/year, also for English input ("March third twenty fifteen"), so a date is never read the other
 *   way round. A day and a month without a year stay as spoken.
 * - A run of number words becomes digits ("vingt-deux" gives 22). A lone word below ten stays a word inside a
 *   sentence ("j'ai trois enfants") and becomes a digit only when it is the whole text.
 * - A run that starts with "zéro" and has at least six digits is a phone number: "zéro six douze trente-quatre
 *   cinquante-six soixante-dix-huit" gives 06 12 34 56 78 (pairs for French, plain digits for English).
 */
internal object SpokenNumbers {
    private enum class Lang { FR, EN }

    private class Tok(val start: Int, val end: Int)

    /** One word of the text. [gap] is what lies between this word and the one before it. */
    private class Word(val key: String, val gap: String, val tok: Int, val lastOfToken: Boolean) {
        /** True when this word continues the number before it: only spaces or a hyphen between them. */
        val joins: Boolean get() = gap.all { it.isWhitespace() || it == '-' }

        /** Like [joins], and a comma is accepted too, as in "March 3rd, 2015". */
        val joinsLoose: Boolean get() = gap.all { it.isWhitespace() || it == '-' || it == ',' }
    }

    private class Parsed(val value: Long, val used: Int, val lang: Lang)

    private class Replacement(val start: Int, val end: Int, val text: String)

    private val TOKEN = Regex("""[\p{L}\p{N}]+(?:-[\p{L}\p{N}]+)*""")
    private val WHOLE_DATE_PREFIX = Regex("""^(?:le|the|on)\s+(\d{2}/\d{2}/\d{4})(\.?)$""", RegexOption.IGNORE_CASE)
    private val DAY_DIGITS = Regex("""^(\d{1,2})(st|nd|rd|th|er|ere|e|eme|re|ᵉʳ|ᵉ)?$""")
    private val YEAR_DIGITS = Regex("""^\d{4}$""")

    private val FR_SMALL = mapOf(
        "zero" to 0, "un" to 1, "une" to 1, "deux" to 2, "trois" to 3, "quatre" to 4, "cinq" to 5, "six" to 6, "sept" to 7,
        "huit" to 8, "neuf" to 9, "dix" to 10, "onze" to 11, "douze" to 12, "treize" to 13, "quatorze" to 14, "quinze" to 15,
        "seize" to 16, "vingt" to 20, "vingts" to 20, "trente" to 30, "quarante" to 40, "cinquante" to 50, "soixante" to 60,
        "septante" to 70, "huitante" to 80, "octante" to 80, "nonante" to 90,
    )
    private val EN_SMALL = mapOf(
        "zero" to 0, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "eight" to 8,
        "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12, "thirteen" to 13, "fourteen" to 14, "fifteen" to 15,
        "sixteen" to 16, "seventeen" to 17, "eighteen" to 18, "nineteen" to 19, "twenty" to 20, "thirty" to 30,
        "forty" to 40, "fifty" to 50, "sixty" to 60, "seventy" to 70, "eighty" to 80, "ninety" to 90,
    )
    private val FR_HUNDRED = setOf("cent", "cents")
    private val FR_THOUSAND = setOf("mille")
    private val FR_MILLION = setOf("million", "millions")
    private val EN_HUNDRED = setOf("hundred")
    private val EN_THOUSAND = setOf("thousand")
    private val EN_MILLION = setOf("million")

    private val MONTHS = mapOf(
        "janvier" to 1, "fevrier" to 2, "mars" to 3, "avril" to 4, "mai" to 5, "juin" to 6, "juillet" to 7, "aout" to 8,
        "septembre" to 9, "octobre" to 10, "novembre" to 11, "decembre" to 12,
        "january" to 1, "february" to 2, "march" to 3, "april" to 4, "may" to 5, "june" to 6, "july" to 7, "august" to 8,
        "september" to 9, "october" to 10, "november" to 11, "december" to 12,
    )
    private val ORDINALS = mapOf(
        "premier" to 1, "first" to 1, "second" to 2, "third" to 3, "fourth" to 4, "fifth" to 5, "sixth" to 6,
        "seventh" to 7, "eighth" to 8, "ninth" to 9, "tenth" to 10, "eleventh" to 11, "twelfth" to 12, "thirteenth" to 13,
        "fourteenth" to 14, "fifteenth" to 15, "sixteenth" to 16, "seventeenth" to 17, "eighteenth" to 18,
        "nineteenth" to 19, "twentieth" to 20, "thirtieth" to 30,
    )

    fun normalise(text: String, languageHint: String?): String {
        val tokens = mutableListOf<Tok>()
        val words = mutableListOf<Word>()
        var previousEnd = 0
        for (m in TOKEN.findAll(text)) {
            val tok = tokens.size
            tokens += Tok(m.range.first, m.range.last + 1)
            val parts = m.value.split('-')
            parts.forEachIndexed { index, part ->
                val gap = if (index == 0) text.substring(previousEnd, m.range.first) else "-"
                words += Word(key(part), gap, tok, index == parts.lastIndex)
            }
            previousEnd = m.range.last + 1
        }
        if (words.isEmpty()) return text
        val order = if (languageHint?.lowercase(Locale.ROOT)?.startsWith("en") == true) listOf(Lang.EN, Lang.FR) else listOf(Lang.FR, Lang.EN)
        val wholeTextIsOneToken = tokens.size == 1 && text.substring(0, tokens[0].start).isBlank() &&
            text.substring(tokens[0].end).trim('.', ' ', '!', '?', '\n').isEmpty()

        val replacements = mutableListOf<Replacement>()
        var i = 0
        while (i < words.size) {
            val date = dateAt(words, i, order)
            if (date != null) {
                replacements += Replacement(tokens[words[i].tok].start, tokens[words[date.second - 1].tok].end, date.first)
                i = date.second
                continue
            }
            val phone = phoneAt(words, i, order)
            if (phone != null) {
                replacements += Replacement(tokens[words[i].tok].start, tokens[words[phone.second - 1].tok].end, phone.first)
                i = phone.second
                continue
            }
            val number = cardinal(words, i, order)
            if (number != null && (number.used > 1 || number.value >= 10 || wholeTextIsOneToken)) {
                val end = i + number.used
                replacements += Replacement(tokens[words[i].tok].start, tokens[words[end - 1].tok].end, number.value.toString())
                i = end
                continue
            }
            i++
        }
        if (replacements.isEmpty()) return text
        val out = StringBuilder()
        var at = 0
        for (r in replacements) {
            out.append(text, at, r.start).append(r.text)
            at = r.end
        }
        out.append(text, at, text.length)
        return out.toString()
    }

    /** A date alone in the text loses its article: "le 03/03/2015" is just "03/03/2015" in a form field. */
    fun dropLeadingArticle(text: String): String = WHOLE_DATE_PREFIX.matchEntire(text)?.let { it.groupValues[1] + it.groupValues[2] } ?: text

    private fun key(word: String): String {
        val lower = Normalizer.normalize(word.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        return lower.filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
    }

    // Cardinal numbers

    private fun cardinal(words: List<Word>, from: Int, order: List<Lang>, phone: Boolean = false): Parsed? {
        var best: Parsed? = null
        for (lang in order) {
            val parsed = cardinal(words, from, lang, phone) ?: continue
            if (best == null || parsed.used > best.used) best = parsed
        }
        return best
    }

    /**
     * Reads a number from [from] in one language: the longest run of words that makes one valid number.
     * Words that cannot continue the number end it ("deux trois" is two numbers, "vingt trois" is 23).
     */
    private fun cardinal(words: List<Word>, from: Int, lang: Lang, phone: Boolean): Parsed? {
        val fr = lang == Lang.FR
        val small = if (fr) FR_SMALL else EN_SMALL
        val hundred = if (fr) FR_HUNDRED else EN_HUNDRED
        val thousand = if (fr) FR_THOUSAND else EN_THOUSAND
        val million = if (fr) FR_MILLION else EN_MILLION
        var total = 0L
        var current = 0L
        var seenThousand = false
        var seenMillion = false
        var afterScale = false
        var best: Parsed? = null
        var previous: String? = null
        var i = from
        while (i < words.size) {
            val w = words[i]
            if (i > from && !w.joins) break
            val k = w.key
            val low = current % 100
            val value = small[k]
            if (value != null) {
                if (value == 0) {
                    if (i != from) break
                } else if (fr && k.startsWith("vingt") && previous == "quatre" && low == 4L) {
                    current += 76
                } else if (!fits(low, value, fr)) {
                    break
                } else {
                    current += value
                }
                afterScale = false
            } else if (k in hundred) {
                if (phone || current >= 100 || (current == 0L && !fr)) break
                current = if (current == 0L) 100 else current * 100
                afterScale = true
            } else if (k in thousand) {
                if (phone || seenThousand || (current == 0L && !fr)) break
                total += if (current == 0L) 1000 else current * 1000
                current = 0
                seenThousand = true
                afterScale = true
            } else if (k in million) {
                if (phone || seenThousand || seenMillion || current == 0L) break
                total += current * 1_000_000
                current = 0
                seenMillion = true
                afterScale = true
            } else if (connectorAllowed(words, i, from, fr, low, afterScale)) {
                previous = k
                i++
                continue
            } else {
                break
            }
            previous = k
            i++
            val result = total + current
            if (phone && result > 99) break
            if (w.lastOfToken) best = Parsed(result, i - from, lang)
            if (value == 0) break
        }
        return best
    }

    /** Whether a word worth [value] can follow a number whose last two digits are [low]. */
    private fun fits(low: Long, value: Int, fr: Boolean): Boolean = when (value) {
        in 1..9 -> low == 0L || (low in 20..90 && low % 10 == 0L) || (fr && low == 10L && value >= 7)
        in 10..19 -> low == 0L || (fr && value <= 16 && (low == 60L || low == 80L))
        else -> low == 0L
    }

    /** "vingt et un", "soixante et onze" in French and "one hundred and five" in English. */
    private fun connectorAllowed(words: List<Word>, at: Int, from: Int, fr: Boolean, low: Long, afterScale: Boolean): Boolean {
        if (at == from) return false
        val next = words.getOrNull(at + 1) ?: return false
        if (!next.joins) return false
        return if (fr) {
            words[at].key == "et" && low in setOf(20L, 30L, 40L, 50L, 60L) && next.key in setOf("un", "une", "onze")
        } else {
            words[at].key == "and" && afterScale && (EN_SMALL[next.key] ?: return false) > 0
        }
    }

    // Dates

    /** A date starting at word [i]: its text and the index after its last word. */
    private fun dateAt(words: List<Word>, i: Int, order: List<Lang>): Pair<String, Int>? {
        val first = words[i]
        val month = MONTHS[first.key]
        if (month != null) {
            // Month first: "March third twenty fifteen", "March 3rd, 2015".
            val dayIndex = i + 1
            if (dayIndex >= words.size || !words[dayIndex].joinsLoose) return null
            val (day, afterDay) = dayAt(words, dayIndex, order) ?: return null
            return finishDate(words, afterDay, day, month, order)
        }
        // Day first: "trois mars deux mille quinze", "the third of March 2015", "3 mars 2015".
        val (day, afterDay) = dayAt(words, i, order) ?: return null
        var monthAt = afterDay
        if (words.getOrNull(monthAt)?.key == "of" && words[monthAt].joinsLoose) monthAt++
        val w = words.getOrNull(monthAt) ?: return null
        if (!w.joinsLoose) return null
        val m = MONTHS[w.key] ?: return null
        return finishDate(words, monthAt + 1, day, m, order)
    }

    private fun finishDate(words: List<Word>, yearIndex: Int, day: Int, month: Int, order: List<Lang>): Pair<String, Int>? {
        if (yearIndex >= words.size || !words[yearIndex].joinsLoose) return null
        val (year, end) = yearAt(words, yearIndex, order) ?: return null
        val date = try {
            LocalDate.of(year, month, day)
        } catch (e: java.time.DateTimeException) {
            return null
        }
        val text = "%02d/%02d/%04d".format(Locale.ROOT, date.dayOfMonth, date.monthValue, date.year)
        return text to end
    }

    /** A day of the month 1..31 at [at], as a digit, an ordinal ("premier", "third", "3rd") or a cardinal word. */
    private fun dayAt(words: List<Word>, at: Int, order: List<Lang>): Pair<Int, Int>? {
        val k = words[at].key
        DAY_DIGITS.matchEntire(k)?.let { m ->
            val v = m.groupValues[1].toInt()
            return if (v in 1..31 && words[at].lastOfToken) v to at + 1 else null
        }
        ORDINALS[k]?.let { v -> return if (v in 1..31) v to at + 1 else null }
        // "twenty-third": the tens word and the ordinal share one token, so the cardinal reader never ends on the tens word.
        val tens = EN_SMALL[k]
        val tail = words.getOrNull(at + 1)
        val unit = tail?.let { ORDINALS[it.key] }
        if (tens != null && (tens == 20 || tens == 30) && tail != null && unit != null && unit in 1..9 && tail.joins) {
            return if (tens + unit in 1..31) (tens + unit) to at + 2 else null
        }
        val number = cardinal(words, at, order) ?: return null
        if (number.value !in 1..31) return null
        val value = number.value.toInt()
        val end = at + number.used
        return value to end
    }

    /** A four digit year at [at], spoken as "two thousand fifteen", "twenty fifteen", "nineteen oh five" or in digits. */
    private fun yearAt(words: List<Word>, at: Int, order: List<Lang>): Pair<Int, Int>? {
        val first = words[at]
        if (YEAR_DIGITS.matches(first.key)) return first.key.toInt().takeIf { it in YEAR_RANGE }?.let { it to at + 1 }
        val number = cardinal(words, at, order)
        if (number != null && number.value in 1000L..2999L) {
            return number.value.toInt() to at + number.used
        }
        // English pairs: "twenty fifteen", "nineteen ninety nine".
        val head = cardinal(words, at, Lang.EN, phone = false) ?: return null
        if (head.value !in 10..29) return null
        val tailAt = at + head.used
        val tail = words.getOrNull(tailAt) ?: return null
        if (!tail.joins) return null
        if (tail.key == "oh" || tail.key == "zero") {
            val digit = words.getOrNull(tailAt + 1)?.takeIf { it.joins }?.let { EN_SMALL[it.key] } ?: return null
            if (digit !in 1..9) return null
            return (head.value.toInt() * 100 + digit) to tailAt + 2
        }
        val b = cardinal(words, tailAt, Lang.EN, phone = false) ?: return null
        if (b.value !in 10..99) return null
        val year = head.value.toInt() * 100 + b.value.toInt()
        return if (year in YEAR_RANGE) year to tailAt + b.used else null
    }

    private val YEAR_RANGE = 1000..2999

    // Phone numbers

    private fun phoneAt(words: List<Word>, i: Int, order: List<Lang>): Pair<String, Int>? {
        if (words[i].key != "zero") return null
        val digits = StringBuilder("0")
        var at = i + 1
        var groups = 1
        var lang: Lang? = null
        while (at < words.size && words[at].joins) {
            val group = cardinal(words, at, order, phone = true) ?: break
            val v = group.value
            if (v < 10 && group.used == 1 || v == 0L) digits.append(v) else digits.append("%02d".format(Locale.ROOT, v))
            if (lang == null) lang = group.lang
            at += group.used
            groups++
        }
        if (groups < 2 || digits.length < 6) return null
        val text = digits.toString()
        val formatted = if (lang != Lang.EN && text.length % 2 == 0) text.chunked(2).joinToString(" ") else text
        return formatted to at
    }
}
