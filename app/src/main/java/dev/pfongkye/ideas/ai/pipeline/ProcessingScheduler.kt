package dev.pfongkye.ideas.ai.pipeline

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.ai.AiConfig
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.data.MediaKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** What the capture side needs from processing, so it does not depend on WorkManager. */
interface ProcessingQueue {
    suspend fun enqueue(captureId: String)

    /**
     * Queues the capture again with the constraints of the current settings, unless it is running now.
     * Used after a settings change, which can make an already queued job's constraints stale.
     */
    suspend fun refresh(captureId: String) = enqueue(captureId)

    /** Runs a FAILED capture again from the step that failed. */
    suspend fun retry(captureId: String)

    /** Cancels the running or waiting job of the capture. The worker releases the on-device model as it ends. */
    suspend fun stop(captureId: String)
}

/** Which constraints a processing job gets, as pure functions of the settings and the media of the capture. */
object ProcessingConstraints {
    /**
     * The AI steps a capture with these media needs. Structuring always runs. Shared text needs nothing else.
     * With no media known, every step is assumed so the answer is the cautious one.
     */
    fun requiredCapabilities(kinds: Collection<MediaKind>): Set<Capability> {
        if (kinds.isEmpty()) return Capability.entries.toSet()
        return buildSet {
            add(Capability.STRUCTURING)
            if (MediaKind.AUDIO in kinds) add(Capability.SPEECH_TO_TEXT)
            if (kinds.any { it == MediaKind.IMAGE || it == MediaKind.PDF }) add(Capability.IMAGE_READING)
        }
    }

    /**
     * The network is needed unless every step the capture needs runs on the device: speech and structuring for
     * a voice note, image reading and structuring for images and PDFs, all three for a mix.
     */
    fun requiresNetwork(config: AiConfig, kinds: Collection<MediaKind>): Boolean =
        requiredCapabilities(kinds).any { config.mode(it) != ProcessingMode.ON_DEVICE }

    /** On-device steps are long and heavy, so the job runs as expedited work with a foreground notification. */
    fun runsOnDevice(config: AiConfig, kinds: Collection<MediaKind>): Boolean =
        requiredCapabilities(kinds).any { config.mode(it) == ProcessingMode.ON_DEVICE }
}

/** [mediaKinds] returns the kinds of media of a capture. It runs off the main thread. */
class ProcessingScheduler(
    context: Context,
    private val config: AiConfig,
    private val mediaKinds: suspend (captureId: String) -> List<MediaKind>,
) : ProcessingQueue {
    private val appContext = context.applicationContext

    override suspend fun enqueue(captureId: String) = schedule(captureId, ExistingWorkPolicy.KEEP)

    override suspend fun retry(captureId: String) = schedule(captureId, ExistingWorkPolicy.REPLACE)

    override suspend fun stop(captureId: String) {
        withContext(Dispatchers.IO) { WorkManager.getInstance(appContext).cancelUniqueWork(workName(captureId)).result.get() }
    }

    /** Replaces work that is waiting (its constraints may be stale) and leaves running work alone. */
    override suspend fun refresh(captureId: String) {
        val waiting = withContext(Dispatchers.IO) {
            WorkManager.getInstance(appContext).getWorkInfosForUniqueWork(workName(captureId)).get()
                .any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED }
        }
        schedule(captureId, if (waiting) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP)
    }

    private suspend fun schedule(captureId: String, policy: ExistingWorkPolicy) {
        val kinds = withContext(Dispatchers.IO) { mediaKinds(captureId) }
        val network = if (ProcessingConstraints.requiresNetwork(config, kinds)) NetworkType.CONNECTED else NetworkType.NOT_REQUIRED
        val builder = OneTimeWorkRequestBuilder<ProcessingWorker>()
            .setInputData(workDataOf(ProcessingWorker.KEY_CAPTURE_ID to captureId))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
            .addTag(ProcessingWorker.TAG)
        if (ProcessingConstraints.runsOnDevice(config, kinds)) builder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        val request = builder.build()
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
        val kinds = container.captures.listMedia(captureId).map { it.kind }
        if (ProcessingConstraints.runsOnDevice(container.settings, kinds)) {
            try {
                setForeground(foregroundInfo())
            } catch (e: Exception) {
                // Android can refuse a foreground start from the background. The job still runs as normal work.
                Log.w(TAG, "Could not start the foreground notification for on-device processing", e)
            }
        }
        try {
            val outcome = container.pipeline.run(captureId, isLastAttempt = runAttemptCount + 1 >= MAX_ATTEMPTS)
            return when (outcome) {
                is PipelineOutcome.Retry -> Result.retry()
                PipelineOutcome.Done, PipelineOutcome.Waiting, is PipelineOutcome.Failed -> Result.success()
            }
        } finally {
            // The model holds several GB. Keep it only while another capture is still being processed.
            // NonCancellable: on a cancelled worker the suspending check would throw before the release.
            withContext(NonCancellable) {
                if (!otherProcessingRuns()) container.onDeviceRuntime.release()
            }
        }
    }

    private suspend fun otherProcessingRuns(): Boolean = withContext(Dispatchers.IO) {
        WorkManager.getInstance(applicationContext).getWorkInfosByTag(TAG).get()
            .any { it.state == WorkInfo.State.RUNNING && it.id != id }
    }

    /** Also used by WorkManager to start expedited work on Android 11 and older. */
    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo()

    private fun foregroundInfo(): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, applicationContext.getString(R.string.models_channel_name), NotificationManager.IMPORTANCE_LOW),
        )
        val notification = Notification.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(applicationContext.getString(R.string.processing_on_device_notification))
            .setProgress(0, 0, true)
            .setOngoing(true)
            .build()
        return ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    }

    companion object {
        const val TAG = "processing"
        private const val CHANNEL_ID = "on_device_processing"
        private const val NOTIFICATION_ID = 4400
        const val KEY_CAPTURE_ID = "capture_id"
        const val MAX_ATTEMPTS = 5
    }
}
