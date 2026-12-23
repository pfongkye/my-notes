package dev.pfongkye.ideas.embedding

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.pfongkye.ideas.IdeasApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

object EmbeddingKeys {
    const val DONE = "done"
    const val TOTAL = "total"
    const val ERROR = "error"
}

/** What the screens will show about the background embedding. */
sealed interface EmbeddingProgress {
    data object Idle : EmbeddingProgress

    data object Waiting : EmbeddingProgress

    data class Running(val done: Int, val total: Int) : EmbeddingProgress
}

/**
 * Starts, pauses and cancels the one embedding job, and reports its progress. One unique work, so a backfill and the
 * run after an edit are never two jobs. Constraints: battery not low and storage not low always (a backfill of a big
 * library takes minutes of CPU on the device or many requests to a provider), a network only when the step is set to a
 * provider. The memory limit for an on-device model is checked when the job runs (see [EmbeddingJob]).
 */
class EmbeddingScheduler(context: Context) {
    private val appContext = context.applicationContext
    private val work get() = WorkManager.getInstance(appContext)

    /**
     * Makes sure a run is queued. Work that is waiting is replaced (its constraints may be stale after the mode
     * changed); work that is running is kept, as it checks again for cards changed meanwhile before it ends.
     */
    suspend fun enqueue(needsNetwork: Boolean) {
        val waiting = withContext(Dispatchers.IO) {
            work.getWorkInfosForUniqueWork(UNIQUE_NAME).get().any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED }
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (needsNetwork) NetworkType.CONNECTED else NetworkType.NOT_REQUIRED)
            .setRequiresBatteryNotLow(true)
            .setRequiresStorageNotLow(true)
            .build()
        val request = OneTimeWorkRequestBuilder<EmbeddingWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
            .addTag(TAG)
            .build()
        work.enqueueUniqueWork(UNIQUE_NAME, if (waiting) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, request)
    }

    /** Stops the run. The vectors made so far stay. The start check or the next edit queues a run again. */
    suspend fun cancel() {
        withContext(Dispatchers.IO) { work.cancelUniqueWork(UNIQUE_NAME).result.get() }
    }

    fun progress(): Flow<EmbeddingProgress> = work.getWorkInfosForUniqueWorkFlow(UNIQUE_NAME).map { infos ->
        val info = infos.firstOrNull { !it.state.isFinished } ?: return@map EmbeddingProgress.Idle
        if (info.state == WorkInfo.State.RUNNING) {
            EmbeddingProgress.Running(info.progress.getInt(EmbeddingKeys.DONE, 0), info.progress.getInt(EmbeddingKeys.TOTAL, 0))
        } else {
            EmbeddingProgress.Waiting
        }
    }

    companion object {
        const val UNIQUE_NAME = "embed-library"
        const val TAG = "embedding"
        private const val BACKOFF_SECONDS = 30L
    }
}

class EmbeddingWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as IdeasApp).container
        try {
            val result = container.embeddingJob.execute(runAttemptCount) { done, total ->
                setProgress(workDataOf(EmbeddingKeys.DONE to done, EmbeddingKeys.TOTAL to total))
            }
            return when (result) {
                is JobResult.Retry -> Result.retry()
                is JobResult.Failed -> Result.failure(Data.Builder().putString(EmbeddingKeys.ERROR, result.reason).build())
                is JobResult.Done, JobResult.Paused, is JobResult.NotReady -> Result.success()
            }
        } finally {
            // The embedding model is large. Free it when the run ends, also when it was cancelled.
            withContext(NonCancellable) { container.releaseEmbeddingModel() }
        }
    }
}
