package dev.pfongkye.ideas.ai.pipeline

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.pfongkye.ideas.IdeasApp
import java.util.concurrent.TimeUnit

/** What the capture side needs from processing, so it does not depend on WorkManager. */
interface ProcessingQueue {
    fun enqueue(captureId: String)

    /** Runs a FAILED capture again from the step that failed. */
    fun retry(captureId: String)
}

class ProcessingScheduler(context: Context) : ProcessingQueue {
    private val appContext = context.applicationContext

    override fun enqueue(captureId: String) = schedule(captureId, ExistingWorkPolicy.KEEP)

    override fun retry(captureId: String) = schedule(captureId, ExistingWorkPolicy.REPLACE)

    private fun schedule(captureId: String, policy: ExistingWorkPolicy) {
        val request = OneTimeWorkRequestBuilder<ProcessingWorker>()
            .setInputData(workDataOf(ProcessingWorker.KEY_CAPTURE_ID to captureId))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(appContext).enqueueUniqueWork(workName(captureId), policy, request)
    }

    private companion object {
        const val BACKOFF_SECONDS = 30L

        fun workName(captureId: String) = "process-$captureId"
    }
}

class ProcessingWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val captureId = inputData.getString(KEY_CAPTURE_ID) ?: return Result.success()
        val container = (applicationContext as IdeasApp).container
        val outcome = container.pipeline.run(captureId, isLastAttempt = runAttemptCount + 1 >= MAX_ATTEMPTS)
        return when (outcome) {
            is PipelineOutcome.Retry -> Result.retry()
            PipelineOutcome.Done, is PipelineOutcome.Failed -> Result.success()
        }
    }

    companion object {
        const val KEY_CAPTURE_ID = "capture_id"
        const val MAX_ATTEMPTS = 5
    }
}
