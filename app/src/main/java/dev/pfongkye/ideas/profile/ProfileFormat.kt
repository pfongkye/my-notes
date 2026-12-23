package dev.pfongkye.ideas.profile

import java.time.LocalDate
import java.time.DateTimeException

/** A formatted value plus an optional warning (never blocks saving). */
data class Checked(val value: String, val valid: Boolean, val warning: Boolean = false)

/** Pure formatters and validators for the typed fields. Input is what the user typed, output is what forms expect. */
object ProfileFormat {
    /** Parses `JJ/MM/AAAA`, `J/M/AAAA`, `JJ-MM-AAAA`, `JJ.MM.AAAA` or ISO `AAAA-MM-JJ`. Null when it is not a real date. */
    fun parseDate(text: String): LocalDate? {
        val t = text.trim()
        return try {
            Regex("""^(\d{4})-(\d{1,2})-(\d{1,2})$""").matchEntire(t)?.let {
                return LocalDate.of(it.groupValues[1].toInt(), it.groupValues[2].toInt(), it.groupValues[3].toInt())
            }
            Regex("""^(\d{1,2})[/\-.](\d{1,2})[/\-.](\d{4})$""").matchEntire(t)?.let {
                return LocalDate.of(it.groupValues[3].toInt(), it.groupValues[2].toInt(), it.groupValues[1].toInt())
            }
            null
        } catch (_: DateTimeException) {
            null
        }
    }

    fun toIso(date: LocalDate): String = date.toString()

    /** Default French rendering `JJ/MM/AAAA`. */
    fun formatDate(iso: String, pattern: String = "dd/MM/yyyy"): String =
        parseDate(iso)?.format(java.time.format.DateTimeFormatter.ofPattern(pattern)) ?: iso

    /** Digits and a leading `+`, nothing else. */
    fun phoneDigits(text: String): String {
        val plus = text.trim().startsWith("+")
        return (if (plus) "+" else "") + text.filter { it.isDigit() }
    }

    /** French numbers in groups of two (`06 12 34 56 78`). `+33 6 12...` is shown `+33 6 12 34 56 78`. Others are returned as typed digits. */
    fun formatPhone(text: String): String {
        val d = phoneDigits(text)
        return when {
            d.startsWith("+33") && d.length == 12 -> "+33 ${d[3]} ${d.substring(4).chunked(2).joinToString(" ")}"
            d.startsWith("0033") && d.length == 13 -> formatPhone("+33" + d.substring(4))
            d.startsWith("0") && d.length == 10 -> d.chunked(2).joinToString(" ")
            else -> d
        }
    }

    fun isValidPhone(text: String): Boolean {
        val d = phoneDigits(text)
        return (d.startsWith("0") && d.length == 10) || (d.startsWith("+33") && d.length == 12) || (d.startsWith("0033") && d.length == 13)
    }

    fun isValidPostalCode(text: String): Boolean = Regex("""^\d{5}$""").matches(text.trim())

    fun isValidEmail(text: String): Boolean =
        Regex("""^[A-Za-z0-9._%+\-]+@[A-Za-z0-9\-]+(\.[A-Za-z0-9\-]+)*\.[A-Za-z]{2,}$""").matches(text.trim())

    /** 15 digits (spaces allowed). Only a warning when it does not match: some people have special numbers. */
    fun socialSecurityDigits(text: String): String = text.filter { it.isDigit() }

    fun isPlausibleSocialSecurity(text: String): Boolean = socialSecurityDigits(text).length == 15

    /** `1 85 05 78 006 084 36`: sex, year, month, department, commune, order, key. Only grouped when 15 digits. */
    fun formatSocialSecurity(text: String): String {
        val d = socialSecurityDigits(text)
        if (d.length != 15) return text.trim()
        return listOf(d.substring(0, 1), d.substring(1, 3), d.substring(3, 5), d.substring(5, 7), d.substring(7, 10), d.substring(10, 13), d.substring(13))
            .joinToString(" ")
    }

    /** Letters (accents included), spaces, hyphens, apostrophes and dots. */
    fun isValidName(text: String): Boolean {
        val t = text.trim()
        return t.isNotEmpty() && Regex("""^\p{L}[\p{L}\p{M}' .\-]*$""").matches(t)
    }

    /** Capitalises each part around spaces and hyphens: `jean-pierre de la tour` becomes `Jean-Pierre De La Tour`. */
    fun formatName(text: String): String =
        text.trim().replace(Regex("\\s+"), " ").split(' ').joinToString(" ") { word ->
            word.split('-').joinToString("-") { part -> part.lowercase().replaceFirstChar { it.titlecase() } }
        }

    /** Validates and formats [value] for a [kind]. Social security never makes [Checked.valid] false, only [Checked.warning]. */
    fun check(kind: FieldKind, value: String): Checked = when (kind) {
        FieldKind.DATE -> parseDate(value)?.let { Checked(toIso(it), true) } ?: Checked(value.trim(), false)
        FieldKind.PHONE -> Checked(formatPhone(value), isValidPhone(value))
        FieldKind.EMAIL -> Checked(value.trim(), isValidEmail(value))
        FieldKind.POSTAL_CODE -> Checked(value.trim(), isValidPostalCode(value))
        FieldKind.SOCIAL_SECURITY -> Checked(formatSocialSecurity(value), true, warning = !isPlausibleSocialSecurity(value))
        FieldKind.NAME -> Checked(value.trim(), isValidName(value))
        FieldKind.TEXT -> Checked(value.trim(), true)
    }
}
