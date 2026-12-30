package dev.pfongkye.ideas.expenses.bank

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.expenses.ExpenseNotifier
import java.util.concurrent.TimeUnit

/**
 * The periodic bank sync. It only fetches movements into the drafts list and tells the user; confirming is theirs.
 * A failure that may pass (network, server error) is retried by WorkManager a few times, any other one waits for the
 * next period, so a wrong key does not hammer the bank.
 */
class BankSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = when (runnerProvider(applicationContext).run()) {
        is BankRunOutcome.Retry -> if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.success()
        else -> Result.success()
    }

    companion object {
        const val WORK_NAME = "bank-sync"
        private const val MAX_ATTEMPTS = 3

        /** Where the worker finds what it needs. Replaced by tests. */
        var runnerProvider: (Context) -> BankSyncRunner = { context ->
            val container = (context.applicationContext as IdeasApp).container
            val notifier = ExpenseNotifier(context.applicationContext)
            container.bankSyncRunner(
                object : BankSyncNotifier {
                    override fun newDrafts(count: Int) = notifier.notifyBankDrafts(count)

                    override fun reconnect() = notifier.notifyBankReconnect()
                },
            )
        }
    }
}

/** Starts and stops the periodic work. Behind an interface so the controller is tested without WorkManager. */
interface BankSyncSchedule {
    fun schedule(perDay: Int)

    fun cancel()
}

/**
 * One unique periodic work. UPDATE replaces the interval when the user changes the frequency without restarting the
 * running period. It needs a network, not charging or idle: a bank sync is a few kilobytes.
 */
class WorkManagerBankSyncSchedule(context: Context) : BankSyncSchedule {
    private val manager = WorkManager.getInstance(context.applicationContext)

    override fun schedule(perDay: Int) {
        val request = PeriodicWorkRequestBuilder<BankSyncWorker>(BankSyncPolicy.intervalHours(perDay), TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        manager.enqueueUniquePeriodicWork(BankSyncWorker.WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    override fun cancel() {
        manager.cancelUniqueWork(BankSyncWorker.WORK_NAME)
    }
}
