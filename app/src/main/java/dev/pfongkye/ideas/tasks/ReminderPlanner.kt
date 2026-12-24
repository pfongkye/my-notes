package dev.pfongkye.ideas.tasks

import dev.pfongkye.ideas.data.CardStatus
import dev.pfongkye.ideas.data.CardTaskEntity
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** What to do with the reminder of one task. */
sealed interface ReminderPlan {
    /** Fire at [atMs] (epoch ms UTC). */
    data class Schedule(val atMs: Long) : ReminderPlan

    data object Cancel : ReminderPlan
}

/**
 * Decides when a task is reminded, with no Android type. A reminder exists only for an open task with a due date in the
 * future, on a card whose status is Kept: a card still in the inbox has not been confirmed by the user and an archived
 * card is out of the way. A task already overdue gets no notification.
 */
object ReminderPlanner {
    /** A due date without a time is reminded at this hour, local time. */
    const val DEFAULT_REMINDER_HOUR = 9

    /** [status] is null when the card does not exist. */
    fun plan(task: CardTaskEntity, status: CardStatus?, now: Long, zone: ZoneId): ReminderPlan {
        val dueAt = task.dueAt ?: return ReminderPlan.Cancel
        if (task.done || status != CardStatus.KEPT) return ReminderPlan.Cancel
        val at = if (task.dueHasTime) {
            dueAt
        } else {
            Instant.ofEpochMilli(dueAt).atZone(zone).toLocalDate()
                .atTime(LocalTime.of(DEFAULT_REMINDER_HOUR, 0)).atZone(zone).toInstant().toEpochMilli()
        }
        return if (at > now) ReminderPlan.Schedule(at) else ReminderPlan.Cancel
    }
}

/** Sets and removes the reminders of tasks. */
interface ReminderScheduler {
    /** Replaces any reminder of [task] with one at [atMs]. */
    fun schedule(task: CardTaskEntity, atMs: Long)

    /** Removes the reminder. With [dismissNotification] a notification already shown for the task goes too. */
    fun cancel(taskId: String, dismissNotification: Boolean = false)

    /** Plans again the reminder of every open dated task of a Kept card. Run at app start. */
    suspend fun reconcileAll()
}

/** For code that does not remind (tests, previews). */
object NoReminderScheduler : ReminderScheduler {
    override fun schedule(task: CardTaskEntity, atMs: Long) = Unit

    override fun cancel(taskId: String, dismissNotification: Boolean) = Unit

    override suspend fun reconcileAll() = Unit
}

/** Applies the plan of [task] to this scheduler. */
fun ReminderScheduler.sync(task: CardTaskEntity, status: CardStatus?, now: Long, zone: ZoneId) {
    when (val plan = ReminderPlanner.plan(task, status, now, zone)) {
        is ReminderPlan.Schedule -> schedule(task, plan.atMs)
        // A reminder already shown stays when the task is merely overdue now, and goes when it was completed or dropped.
        ReminderPlan.Cancel -> cancel(task.id, dismissNotification = task.done || task.dueAt == null || status != CardStatus.KEPT)
    }
}
