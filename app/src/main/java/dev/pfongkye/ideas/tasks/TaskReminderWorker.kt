package dev.pfongkye.ideas.tasks

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.data.CardDao
import dev.pfongkye.ideas.data.CardStatus

/**
 * Fires the reminder of one task. It reads the task and its card again, because the work may have been queued before
 * the task was completed, deleted or moved to another date, or the card archived: such stale work does nothing.
 */
class TaskReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val taskId = inputData.getString(KEY_TASK_ID) ?: return Result.failure()
        val dueAt = inputData.getLong(KEY_DUE_AT, -1L)
        remind(daoProvider(applicationContext), TaskNotifier(applicationContext), taskId, dueAt)
        // A denied notification permission is not an error to retry: the reminder is simply not shown.
        return Result.success()
    }

    companion object {
        const val KEY_TASK_ID = "taskId"
        const val KEY_DUE_AT = "dueAt"

        /** Where the worker finds the database. Replaced by tests. */
        var daoProvider: (Context) -> CardDao = { (it as IdeasApp).container.cardDao }

        /** Posts the notification if the task is still valid. Returns whether one was posted. */
        suspend fun remind(dao: CardDao, notifier: TaskNotifier, taskId: String, dueAt: Long): Boolean {
            val task = dao.getTask(taskId) ?: return false
            if (task.done || task.dueAt == null || task.dueAt != dueAt) return false
            val card = dao.getCard(task.cardId) ?: return false
            if (card.status != CardStatus.KEPT) return false
            return notifier.notify(task.id, card.id, task.text, card.title, task.dueAt, task.dueHasTime)
        }
    }
}
