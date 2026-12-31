package dev.pfongkye.ideas.expenses

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.R
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.Locale

/**
 * Reads one pending receipt outside the screen, so leaving the app does not stop it. The reader is the one of the
 * providers settings ([dev.pfongkye.ideas.AppContainer.imageReader]), so a cloud reader is used only when the user chose
 * it for this step. The result is stored in the pending row and announced by a notification.
 */
class ReceiptAnalysisWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val expenseId = inputData.getLong(KEY_EXPENSE_ID, 0L)
        if (expenseId != 0L) return rereadExpense(expenseId)
        val id = inputData.getString(KEY_ID) ?: return Result.failure()
        val container = (applicationContext as IdeasApp).container
        val repository = container.expenses
        val notifier = ExpenseNotifier(applicationContext)
        val runner = ReceiptAnalysisRunner(
            repository = repository,
            analyser = ReceiptAnalyser(reader = container::imageReader, language = { container.settings.speechLanguageTag }, lineExtractor = container::receiptLineExtractor, tempDir = applicationContext.cacheDir, knownProducts = container.expenses::knownProducts),
            onDone = { done ->
                val d = done.draft
                val summary = listOfNotNull(d?.title, d?.amountMinor?.let { Money.format(it, repository.currency(), Locale.getDefault()) })
                    .joinToString(": ").ifEmpty { null }
                notifier.notifyReceiptReady(done.id, summary)
            },
            onFailed = { failed ->
                notifier.notifyReceiptFailed(failed.id, applicationContext.getString(receiptProblemText(failed.problem ?: ReceiptProblem.OTHER)))
            },
        )
        showForeground()
        return try {
            if (runner.run(id) == ReceiptAnalysisRunner.Result.DONE) container.receiptLinks.refresh()
            Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Stopped by the system or cancelled: the row stays RUNNING and is queued again at the next start.
            throw e
        } catch (e: Exception) {
            repository.markFailed(id, ReceiptProblem.OTHER)?.let {
                notifier.notifyReceiptFailed(id, applicationContext.getString(receiptProblemText(ReceiptProblem.OTHER)))
            }
            Result.success()
        }
    }

    /** Reads the receipt of a saved expense again and replaces its products, see [ExpenseRereadRunner]. */
    private suspend fun rereadExpense(expenseId: Long): Result {
        val container = (applicationContext as IdeasApp).container
        val runner = ExpenseRereadRunner(
            repository = container.expenses,
            analyser = ReceiptAnalyser(reader = container::imageReader, language = { container.settings.speechLanguageTag }, lineExtractor = container::receiptLineExtractor, tempDir = applicationContext.cacheDir, knownProducts = container.expenses::knownProducts),
        )
        showForeground()
        val notifier = ExpenseNotifier(applicationContext)
        return try {
            when (runner.run(expenseId)) {
                ExpenseRereadRunner.Result.REPLACED -> notifier.notifyRereadDone(expenseId, applicationContext.getString(R.string.expense_reread_done))
                ExpenseRereadRunner.Result.UNCHANGED -> notifier.notifyRereadDone(expenseId, applicationContext.getString(R.string.expense_reread_nothing))
                ExpenseRereadRunner.Result.FAILED -> notifier.notifyRereadDone(expenseId, applicationContext.getString(R.string.expense_reread_failed))
                ExpenseRereadRunner.Result.SKIPPED -> Unit
            }
            Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            notifier.notifyRereadDone(expenseId, applicationContext.getString(R.string.expense_reread_failed))
            Result.success()
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo()

    private suspend fun showForeground() {
        try {
            setForeground(foregroundInfo())
        } catch (_: Exception) {
            // Android can refuse a foreground start from the background (ForegroundServiceStartNotAllowedException).
            // The reading then runs as normal background work.
        }
    }

    private fun foregroundInfo(): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(FOREGROUND_CHANNEL_ID, applicationContext.getString(R.string.expense_receipt_running_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val notification = Notification.Builder(applicationContext, FOREGROUND_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tab_expenses)
            .setContentTitle(applicationContext.getString(R.string.expense_receipt_running_notification))
            .setProgress(0, 0, true)
            .setOngoing(true)
            .build()
        return ForegroundInfo(// Another id than the ready notification, which must survive the end of this service.
        ExpenseNotifier.receiptNotificationId(inputData.getString(KEY_ID) ?: "expense-${inputData.getLong(KEY_EXPENSE_ID, 0L)}") xor 0x20000000, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    companion object {
        const val KEY_ID = "pending_id"
        const val KEY_EXPENSE_ID = "expense_id"
        private const val FOREGROUND_CHANNEL_ID = "expense_receipt_running"

        fun receiptProblemText(problem: ReceiptProblem): Int = when (problem) {
            ReceiptProblem.NO_KEY -> R.string.expense_receipt_no_key
            ReceiptProblem.BLOCKED -> R.string.expense_receipt_blocked
            ReceiptProblem.NO_MODEL -> R.string.expense_receipt_no_model
            ReceiptProblem.NETWORK -> R.string.expense_receipt_network
            ReceiptProblem.TOO_LARGE -> R.string.expense_receipt_too_large
            ReceiptProblem.UNSUPPORTED -> R.string.expense_receipt_unsupported
            ReceiptProblem.PASSWORD -> R.string.expense_receipt_password
            ReceiptProblem.DAMAGED -> R.string.expense_receipt_damaged
            ReceiptProblem.NO_TEXT -> R.string.expense_receipt_no_text
            ReceiptProblem.ENCODING -> R.string.expense_receipt_encoding
            ReceiptProblem.OTHER -> R.string.expense_receipt_unreadable
        }
    }
}

/** Queues, cancels and retries the background reading of pending receipts. One unique work per pending id. */
class ReceiptAnalysisScheduler(context: Context, private val repository: ExpenseRepository) {
    private val appContext = context.applicationContext

    /** Queues the reading. KEEP: a reading that is already queued or running is left alone. */
    fun enqueue(pendingId: String) {
        val request = OneTimeWorkRequestBuilder<ReceiptAnalysisWorker>()
            .setInputData(workDataOf(ReceiptAnalysisWorker.KEY_ID to pendingId))
            // Runs at once when the quota allows it, otherwise as normal work. Never fails because of the quota.
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .addTag(TAG)
            .build()
        WorkManager.getInstance(appContext).enqueueUniqueWork(workName(pendingId), ExistingWorkPolicy.KEEP, request)
    }

    /**
     * Queues a new reading of the receipt of the saved expense [expenseId]. One reading at a time per expense: a second
     * request while one is queued or running is ignored. Survives leaving the app and the screen going off.
     */
    fun enqueueReread(expenseId: Long) {
        val request = OneTimeWorkRequestBuilder<ReceiptAnalysisWorker>()
            .setInputData(workDataOf(ReceiptAnalysisWorker.KEY_EXPENSE_ID to expenseId))
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .addTag(TAG)
            .build()
        WorkManager.getInstance(appContext).enqueueUniqueWork(rereadName(expenseId), ExistingWorkPolicy.KEEP, request)
    }

    /** Whether a reading of the expense is queued or running. */
    fun rereading(expenseId: Long): kotlinx.coroutines.flow.Flow<Boolean> =
        WorkManager.getInstance(appContext).getWorkInfosForUniqueWorkFlow(rereadName(expenseId))
            .map { infos -> infos.any { !it.state.isFinished } }
            .distinctUntilChanged()

    fun cancel(pendingId: String) {
        WorkManager.getInstance(appContext).cancelUniqueWork(workName(pendingId))
    }

    /** Reads a failed draft again: back to RUNNING, then queued. REPLACE-free: a finished unique work no longer blocks KEEP. */
    suspend fun retry(pendingId: String) {
        if (repository.markRunning(pendingId)) enqueue(pendingId)
    }

    /**
     * At app start (also after a restore): queues again every draft left RUNNING. A reading that is still queued is
     * kept as it is. A draft whose file is gone is marked failed.
     */
    suspend fun resumeRunning() {
        for (id in repository.runningPendingIds()) {
            val pending = repository.pending(id) ?: continue
            if (repository.receipts?.file(pending.receiptPath) == null) repository.markFailed(id, ReceiptProblem.OTHER) else enqueue(id)
        }
    }

    companion object {
        const val TAG = "receipt-analysis"

        fun workName(pendingId: String) = "receipt-analysis-$pendingId"

        fun rereadName(expenseId: Long) = "receipt-reread-$expenseId"
    }
}
