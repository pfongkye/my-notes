package dev.pfongkye.ideas.tasks

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import dev.pfongkye.ideas.data.CardDao
import dev.pfongkye.ideas.data.CardStatus
import dev.pfongkye.ideas.data.CardTaskEntity
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * Reminders as unique WorkManager work named `task-reminder-<taskId>`. Delivery is inexact (WorkManager runs the work
 * some time after the delay, later in Doze or battery saver) but needs no exact-alarm permission, and WorkManager
 * restores its persisted work after a reboot without a boot receiver.
 */
class WorkManagerReminderScheduler(
    private val context: Context,
    private val dao: CardDao,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    private val now: () -> Long = { System.currentTimeMillis() },
) : ReminderScheduler {
    private val manager: WorkManager get() = WorkManager.getInstance(context)

    override fun schedule(task: CardTaskEntity, atMs: Long) {
        val dueAt = task.dueAt ?: return
        val request = OneTimeWorkRequestBuilder<TaskReminderWorker>()
            .setInitialDelay((atMs - now()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
            .setInputData(workDataOf(TaskReminderWorker.KEY_TASK_ID to task.id, TaskReminderWorker.KEY_DUE_AT to dueAt))
            .build()
        manager.enqueueUniqueWork(workName(task.id), ExistingWorkPolicy.REPLACE, request)
    }

    override fun cancel(taskId: String, dismissNotification: Boolean) {
        manager.cancelUniqueWork(workName(taskId))
        if (dismissNotification) TaskNotifier(context).cancel(taskId)
    }

    override suspend fun reconcileAll() {
        val at = now()
        for (task in dao.remindableTasks()) {
            // remindableTasks() already limits to Kept cards, so the status is passed as such.
            sync(task, CardStatus.KEPT, at, zone())
        }
    }

    companion object {
        fun workName(taskId: String) = "task-reminder-$taskId"
    }
}
