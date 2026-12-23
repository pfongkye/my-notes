package dev.pfongkye.ideas.pdf.voice

import dev.pfongkye.ideas.profile.ProfileFormat
import java.text.Normalizer
import java.time.LocalDate

/**
 * Whether a saved value and a spoken one are the same value, so that they are not a conflict. Case, accents, spacing and
 * punctuation are ignored, and so are the formats the app applies: `03/05/2016`, `2016-05-03` and `3 mai 2016` are one date,
 * `06 12 34 56 78`, `06.12.34.56.78` and `+33 6 12 34 56 78` are one phone number.
 */
object ValueMatch {
    fun same(a: String, b: String): Boolean {
        val x = a.trim()
        val y = b.trim()
        if (x.isEmpty() || y.isEmpty()) return x == y
        val dx = date(x)
        val dy = date(y)
        if (dx != null && dy != null) return dx == dy
        val px = phone(x)
        val py = phone(y)
        if (px != null && py != null) return px == py
        return text(x) == text(y)
    }

    private fun text(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase().replace(Regex("[\\s.'’\\-]"), "")

    private val months = listOf(
        listOf("janvier", "january"), listOf("fevrier", "february"), listOf("mars", "march"), listOf("avril", "april"),
        listOf("mai", "may"), listOf("juin", "june"), listOf("juillet", "july"), listOf("aout", "august"),
        listOf("septembre", "september"), listOf("octobre", "october"), listOf("novembre", "november"), listOf("decembre", "december"),
    )

    private fun date(s: String): LocalDate? {
        ProfileFormat.parseDate(s)?.let { return it }
        val m = Regex("""^(\d{1,2})(?:er|st|nd|rd|th)?\s+([\p{L}]+)\s+(\d{4})$""").matchEntire(text2(s)) ?: return null
        val month = months.indexOfFirst { m.groupValues[2] in it } + 1
        if (month == 0) return null
        return try {
            LocalDate.of(m.groupValues[3].toInt(), month, m.groupValues[1].toInt())
        } catch (_: java.time.DateTimeException) {
            null
        }
    }

    private fun text2(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase().replace(Regex("\\s+"), " ").trim()

    /** The digits of a phone number written with spaces, dots, dashes or brackets, with `+33` and `0033` read as `0`. Null for anything else. */
    private fun phone(s: String): String? {
        if (!Regex("""^[+\d][\d\s.\-()]*$""").matches(s)) return null
        val d = ProfileFormat.phoneDigits(s)
        if (d.count { it.isDigit() } < 8) return null
        return when {
            d.startsWith("+33") -> "0" + d.substring(3)
            d.startsWith("0033") -> "0" + d.substring(4)
            else -> d
        }
    }
}
