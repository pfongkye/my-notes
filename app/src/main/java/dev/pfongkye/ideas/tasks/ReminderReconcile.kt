package dev.pfongkye.ideas.tasks

import android.content.Intent
import kotlinx.coroutines.CancellationException

/**
 * Plans every reminder again, at app start and when the clock or time zone changes. A failure is reported to [onError]
 * (the exception class name) and never thrown, so a bad row cannot crash the process.
 */
suspend fun ReminderScheduler.reconcileSafely(onError: (String) -> Unit = {}) {
    try {
        reconcileAll()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onError(e.javaClass.simpleName)
    }
}

/** The broadcasts after which the 09:00 of a date-only task, and every delay, must be computed again. */
fun isClockChange(action: String?): Boolean =
    action == Intent.ACTION_TIMEZONE_CHANGED || action == Intent.ACTION_TIME_CHANGED
