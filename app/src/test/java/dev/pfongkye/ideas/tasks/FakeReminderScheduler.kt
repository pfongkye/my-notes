package dev.pfongkye.ideas.tasks

import dev.pfongkye.ideas.data.CardTaskEntity

/** Records what the repository asks of the scheduler. */
class FakeReminderScheduler : ReminderScheduler {
    /** The reminder each task has now: task id to the time it fires. */
    val scheduled = linkedMapOf<String, Long>()
    val cancelled = mutableListOf<String>()
    val dismissed = mutableListOf<String>()
    var reconciled = 0

    override fun schedule(task: CardTaskEntity, atMs: Long) {
        scheduled[task.id] = atMs
    }

    override fun cancel(taskId: String, dismissNotification: Boolean) {
        scheduled.remove(taskId)
        cancelled += taskId
        if (dismissNotification) dismissed += taskId
    }

    override suspend fun reconcileAll() {
        reconciled++
    }
}
