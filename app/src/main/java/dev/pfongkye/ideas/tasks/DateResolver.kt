package dev.pfongkye.ideas.tasks

import dev.pfongkye.ideas.ui.DueDates
import java.text.Normalizer
import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** A date found by [DateResolver]. [epochMs] is UTC. A date with no time is stored at 09:00 local and has [hasTime] false. */
data class ResolvedDate(val epochMs: Long, val hasTime: Boolean)

/**
 * Turns what a model wrote about a date into an instant. The model is asked for ISO-8601 text and for the phrase it
 * heard ("next Tuesday at 3pm"), and the arithmetic happens here, against the capture time and the device zone, because a
 * small model is poor at it.
 *
 * Order: 1) the ISO text, when it parses and is not more than a day before the capture; 2) the phrase, read with
 * fixed English and French rules; 3) null. All calendar work goes through [ZonedDateTime], so a change of offset
 * (summer time) never shifts a wall-clock time.
 */
object DateResolver {
    fun resolve(due: String?, dueText: String?, captureAt: Instant, zone: ZoneId): ResolvedDate? {
        val iso = due?.trim().orEmpty()
        if (iso.isNotEmpty()) {
            parseIso(iso, zone)?.takeIf { isFresh(it, captureAt, zone) }?.let { return it }
        }
        // The phrase is the better source when the ISO text is absent or wrong. The ISO field may itself hold a phrase.
        for (phrase in listOf(dueText, due)) {
            val text = phrase?.trim().orEmpty()
            if (text.isEmpty()) continue
            val found = try {
                parsePhrase(text, captureAt, zone)
            } catch (_: DateTimeException) {
                null
            }
            if (found != null && isFresh(found, captureAt, zone)) return found
        }
        return null
    }

    /** A model that guessed the year writes last year. A date more than a day before the capture is not trusted. */
    private fun isFresh(date: ResolvedDate, captureAt: Instant, zone: ZoneId): Boolean =
        if (date.hasTime) {
            date.epochMs >= captureAt.toEpochMilli() - DAY_MS
        } else {
            DueDates.dateOf(date.epochMs, zone) >= DueDates.dateOf(captureAt.toEpochMilli(), zone).minusDays(1)
        }

    private const val DAY_MS = 24L * 60 * 60 * 1000

    private fun parseIso(text: String, zone: ZoneId): ResolvedDate? {
        try {
            val day = LocalDate.parse(text, DateTimeFormatter.ISO_LOCAL_DATE)
            return ResolvedDate(DueDates.dateOnly(day, zone), false)
        } catch (_: DateTimeException) {
        }
        try {
            val at = ZonedDateTime.parse(text, DateTimeFormatter.ISO_ZONED_DATE_TIME)
            return ResolvedDate(at.toInstant().toEpochMilli(), true)
        } catch (_: DateTimeException) {
        }
        try {
            val at = OffsetDateTime.parse(text, DateTimeFormatter.ISO_OFFSET_DATE_TIME)
            return ResolvedDate(at.toInstant().toEpochMilli(), true)
        } catch (_: DateTimeException) {
        }
        try {
            val local = LocalDateTime.parse(text.replace(' ', 'T'), DateTimeFormatter.ISO_LOCAL_DATE_TIME)
            // Models write T00:00 for "that day". A reminder at midnight is never meant, so it is a day-only date.
            if (local.toLocalTime() == LocalTime.MIDNIGHT) return ResolvedDate(DueDates.dateOnly(local.toLocalDate(), zone), false)
            return ResolvedDate(DueDates.withTime(local.toLocalDate(), local.toLocalTime(), zone), true)
        } catch (_: DateTimeException) {
        }
        return null
    }

    // ---- phrases ----

    private val numberWords = mapOf(
        "a" to 1, "an" to 1, "one" to 1, "un" to 1, "une" to 1, "two" to 2, "deux" to 2, "three" to 3, "trois" to 3,
        "four" to 4, "quatre" to 4, "five" to 5, "cinq" to 5, "six" to 6, "seven" to 7, "sept" to 7, "eight" to 8,
        "huit" to 8, "nine" to 9, "neuf" to 9, "ten" to 10, "dix" to 10,
    )

    private val weekdays = mapOf(
        "monday" to DayOfWeek.MONDAY, "lundi" to DayOfWeek.MONDAY,
        "tuesday" to DayOfWeek.TUESDAY, "mardi" to DayOfWeek.TUESDAY,
        "wednesday" to DayOfWeek.WEDNESDAY, "mercredi" to DayOfWeek.WEDNESDAY,
        "thursday" to DayOfWeek.THURSDAY, "jeudi" to DayOfWeek.THURSDAY,
        "friday" to DayOfWeek.FRIDAY, "vendredi" to DayOfWeek.FRIDAY,
        "saturday" to DayOfWeek.SATURDAY, "samedi" to DayOfWeek.SATURDAY,
        "sunday" to DayOfWeek.SUNDAY, "dimanche" to DayOfWeek.SUNDAY,
    )

    private val months = mapOf(
        "january" to 1, "janvier" to 1, "february" to 2, "fevrier" to 2, "march" to 3, "mars" to 3, "april" to 4,
        "avril" to 4, "may" to 5, "mai" to 5, "june" to 6, "juin" to 6, "july" to 7, "juillet" to 7, "august" to 8,
        "aout" to 8, "september" to 9, "septembre" to 9, "october" to 10, "octobre" to 10, "november" to 11,
        "novembre" to 11, "december" to 12, "decembre" to 12,
    )

    private val monthPattern = months.keys.joinToString("|")
    private val weekdayPattern = weekdays.keys.joinToString("|")

    private val ampm = Regex("""\b(\d{1,2})(?::(\d{2}))?\s*(am|pm)\b""")
    private val colon = Regex("""\b([01]?\d|2[0-3]):([0-5]\d)\b""")
    private val frenchHour = Regex("""\b([01]?\d|2[0-3])\s*h\s*([0-5]\d)?\b""")
    private val noon = Regex("""\b(noon|midi)\b""")
    private val slashDate = Regex("""\b(\d{1,2})/(\d{1,2})(?:/(\d{2,4}))?\b""")
    private val dayMonth = Regex("""\b(\d{1,2})(?:st|nd|rd|th|er)?\s+(?:of\s+|de\s+)?($monthPattern)\b(?:\s+(\d{4}))?""")
    private val monthDay = Regex("""\b($monthPattern)\s+(\d{1,2})(?:st|nd|rd|th)?\b(?:,?\s+(\d{4}))?""")
    private val afterTomorrow = Regex("""\b(day after tomorrow|after tomorrow|apres[- ]demain)\b""")
    private val tomorrow = Regex("""\b(tomorrow|demain)\b""")
    private val todayWord = Regex("""\b(today|tonight|aujourd'?hui|ce soir)\b""")
    private val relative = Regex("""\b(?:in|dans)\s+(\d+|[a-z]+)\s+(minutes?|mins?|hours?|heures?|days?|jours?|weeks?|semaines?|months?|mois)\b""")
    private val nextWeek = Regex("""\b(next week|la semaine prochaine|semaine prochaine)\b""")
    private val weekday = Regex("""\b($weekdayPattern)\b""")

    private class Time(val time: LocalTime, val start: Int, val end: Int)

    private fun normalize(text: String): String =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace('\u2019', '\'')

    private fun findTime(text: String): Time? {
        ampm.find(text)?.let { m ->
            val hour = m.groupValues[1].toInt()
            val minute = m.groupValues[2].ifEmpty { "0" }.toInt()
            if (hour in 1..12 && minute < 60) {
                val h = (hour % 12) + if (m.groupValues[3] == "pm") 12 else 0
                return Time(LocalTime.of(h, minute), m.range.first, m.range.last + 1)
            }
        }
        colon.find(text)?.let { m -> return Time(LocalTime.of(m.groupValues[1].toInt(), m.groupValues[2].toInt()), m.range.first, m.range.last + 1) }
        frenchHour.find(text)?.let { m ->
            return Time(LocalTime.of(m.groupValues[1].toInt(), m.groupValues[2].ifEmpty { "0" }.toInt()), m.range.first, m.range.last + 1)
        }
        noon.find(text)?.let { m -> return Time(LocalTime.NOON, m.range.first, m.range.last + 1) }
        return null
    }

    private fun parsePhrase(raw: String, captureAt: Instant, zone: ZoneId): ResolvedDate? {
        val now = captureAt.atZone(zone)
        val today = now.toLocalDate()
        var text = normalize(raw)
        val timeMatch = findTime(text)
        val time = timeMatch?.time
        if (timeMatch != null) text = text.removeRange(timeMatch.start, timeMatch.end)

        fun on(date: LocalDate): ResolvedDate =
            if (time == null) ResolvedDate(DueDates.dateOnly(date, zone), false) else ResolvedDate(DueDates.withTime(date, time, zone), true)

        // A date with no year is the next one that is not in the past.
        fun yearless(month: Int, day: Int, year: Int?): LocalDate {
            if (year != null) return LocalDate.of(year, month, day)
            val thisYear = LocalDate.of(today.year, month, day)
            return if (thisYear.isBefore(today)) thisYear.plusYears(1) else thisYear
        }

        relative.find(text)?.let { m ->
            val n = m.groupValues[1].toIntOrNull() ?: numberWords[m.groupValues[1]] ?: return@let
            val unit = m.groupValues[2]
            when {
                unit.startsWith("min") -> return ResolvedDate(now.plusMinutes(n.toLong()).toInstant().toEpochMilli(), true)
                unit.startsWith("hour") || unit.startsWith("heure") ->
                    return ResolvedDate(captureAt.plusSeconds(n * 3600L).toEpochMilli(), true)
                unit.startsWith("day") || unit.startsWith("jour") -> return on(today.plusDays(n.toLong()))
                unit.startsWith("week") || unit.startsWith("semaine") -> return on(today.plusWeeks(n.toLong()))
                else -> return on(today.plusMonths(n.toLong()))
            }
        }
        slashDate.find(text)?.let { m ->
            val day = m.groupValues[1].toInt()
            val month = m.groupValues[2].toInt()
            if (month !in 1..12 || day !in 1..31) return null
            val year = m.groupValues[3].takeIf { it.isNotEmpty() }?.toInt()?.let { if (it < 100) 2000 + it else it }
            return on(yearless(month, day, year))
        }
        dayMonth.find(text)?.let { m ->
            return on(yearless(months.getValue(m.groupValues[2]), m.groupValues[1].toInt(), m.groupValues[3].toIntOrNull()))
        }
        monthDay.find(text)?.let { m ->
            return on(yearless(months.getValue(m.groupValues[1]), m.groupValues[2].toInt(), m.groupValues[3].toIntOrNull()))
        }
        if (afterTomorrow.containsMatchIn(text)) return on(today.plusDays(2))
        if (tomorrow.containsMatchIn(text)) return on(today.plusDays(1))
        weekday.find(text)?.let { m ->
            // Always a later day than the capture day: "Tuesday" said on a Tuesday means the next one.
            val target = weekdays.getValue(m.groupValues[1])
            var ahead = (target.value - today.dayOfWeek.value + 7) % 7
            if (ahead == 0) ahead = 7
            return on(today.plusDays(ahead.toLong()))
        }
        if (nextWeek.containsMatchIn(text)) return on(today.plusWeeks(1))
        if (todayWord.containsMatchIn(text)) return on(today)
        if (time != null) {
            // A time alone is the next time the clock shows it.
            val first = on(today)
            return if (first.epochMs < captureAt.toEpochMilli()) on(today.plusDays(1)) else first
        }
        return null
    }
}
