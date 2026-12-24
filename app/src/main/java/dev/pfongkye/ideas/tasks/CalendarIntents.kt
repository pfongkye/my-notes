package dev.pfongkye.ideas.tasks

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import dev.pfongkye.ideas.data.CardEntity
import dev.pfongkye.ideas.data.CardTaskEntity
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * What to prefill in the calendar app. Times are epoch ms UTC. For an all-day event [beginMs] and [endMs] are midnight
 * UTC, which is what the Calendar Provider expects for all-day events.
 */
data class CalendarEventSpec(
    val title: String,
    val description: String,
    val beginMs: Long,
    val endMs: Long,
    val allDay: Boolean,
)

/**
 * Hands an event to the calendar app with `Intent.ACTION_INSERT`. The user saves it there, so the app needs no
 * calendar permission and never reads or writes the Calendar Provider, and it cannot know whether the event was saved.
 */
object CalendarIntents {
    const val DESCRIPTION_MAX = 500
    private const val HOUR_MS = 60L * 60 * 1000
    private const val DAY_MS = 24L * HOUR_MS

    /** The task as an event, or null when it has no due date. A day-only task is an all-day event, else one hour from [CardTaskEntity.dueAt]. */
    fun forTask(card: CardEntity, task: CardTaskEntity, zone: ZoneId): CalendarEventSpec? {
        val dueAt = task.dueAt ?: return null
        val title = task.text.ifBlank { card.title }
        val description = description(card)
        if (!task.dueHasTime) {
            val begin = utcMidnightOfLocalDay(dueAt, zone)
            return CalendarEventSpec(title, description, begin, begin + DAY_MS, allDay = true)
        }
        return CalendarEventSpec(title, description, dueAt, dueAt + HOUR_MS, allDay = false)
    }

    /** The event dates of the card, or null when it has none. A missing or earlier end becomes one hour (or one day) after the start. */
    fun forCard(card: CardEntity, zone: ZoneId = ZoneId.systemDefault()): CalendarEventSpec? {
        val start = card.eventStartAt ?: return null
        val end = card.eventEndAt
        val title = card.title
        val description = description(card, includeTitle = false)
        if (card.eventAllDay) {
            val begin = utcMidnightOfLocalDay(start, zone)
            val last = end?.let { utcMidnightOfLocalDay(it, zone) }?.takeIf { it >= begin } ?: begin
            return CalendarEventSpec(title, description, begin, last + DAY_MS, allDay = true)
        }
        val finish = end?.takeIf { it > start } ?: (start + HOUR_MS)
        return CalendarEventSpec(title, description, start, finish, allDay = false)
    }

    fun toIntent(spec: CalendarEventSpec): Intent =
        Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, spec.beginMs)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, spec.endMs)
            .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, spec.allDay)
            .putExtra(CalendarContract.Events.TITLE, spec.title)
            .putExtra(CalendarContract.Events.DESCRIPTION, spec.description)

    /** Opens the calendar app. Returns false when no app handles the intent. */
    fun start(context: Context, spec: CalendarEventSpec): Boolean {
        val intent = toIntent(spec)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    private fun description(card: CardEntity, includeTitle: Boolean = true): String {
        val excerpt = card.summary.ifBlank { card.bodyMd }.trim()
        val text = listOf(if (includeTitle) card.title.trim() else "", excerpt).filter { it.isNotEmpty() }.joinToString("\n\n")
        return if (text.length <= DESCRIPTION_MAX) text else text.take(DESCRIPTION_MAX - 1).trimEnd() + "\u2026"
    }

    private fun utcMidnightOfLocalDay(millis: Long, zone: ZoneId): Long =
        Instant.ofEpochMilli(millis).atZone(zone).toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
}
