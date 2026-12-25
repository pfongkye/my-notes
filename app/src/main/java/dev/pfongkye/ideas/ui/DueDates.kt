package dev.pfongkye.ideas.ui

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * Pure helpers for the due date of a task. A due date is epoch ms UTC. A date without a time is stored as
 * [DEFAULT_REMINDER_TIME] on that day in the local zone, which is also when its reminder fires, so a day-only task
 * is "overdue" only once its day has passed.
 */
object DueDates {
    val DEFAULT_REMINDER_TIME: LocalTime = LocalTime.of(9, 0)

    /** The stored value for a day with no time. DST safe: the zone rules pick the instant. */
    fun dateOnly(date: LocalDate, zone: ZoneId): Long = date.atTime(DEFAULT_REMINDER_TIME).atZone(zone).toInstant().toEpochMilli()

    fun withTime(date: LocalDate, time: LocalTime, zone: ZoneId): Long = date.atTime(time).atZone(zone).toInstant().toEpochMilli()

    fun dateOf(millis: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

    fun timeOf(millis: Long, zone: ZoneId): LocalTime = Instant.ofEpochMilli(millis).atZone(zone).toLocalTime()

    /** True when the task should show as late: its time passed, or for a day-only date, its day passed. */
    fun isOverdue(dueAt: Long, hasTime: Boolean, now: Long, zone: ZoneId): Boolean =
        if (hasTime) dueAt < now else dateOf(dueAt, zone).isBefore(dateOf(now, zone))

    /** "Jun 3, 2026" or "Jun 3, 2026, 3:30 PM", in the locale of the phone. */
    fun format(dueAt: Long, hasTime: Boolean, zone: ZoneId, locale: Locale = Locale.getDefault()): String {
        val day = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(dateOf(dueAt, zone))
        if (!hasTime) return day
        return day + ", " + DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(timeOf(dueAt, zone))
    }

    /** "2/5" for the checklist progress. */
    fun progress(done: Int, total: Int) = "$done/$total"
}
