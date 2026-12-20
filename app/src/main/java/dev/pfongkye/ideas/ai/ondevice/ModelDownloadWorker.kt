package dev.pfongkye.ideas.ai.ondevice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Progress and failure keys shared by the worker and the screen. */
object ModelDownloadKeys {
    const val MODEL_ID = "model_id"
    const val BYTES = "bytes"
    const val TOTAL = "total"
    const val ERROR = "error"
    const val ERROR_SPACE = "space"
    const val ERROR_AUTH = "auth"
    const val ERROR_CORRUPT = "corrupt"
    const val ERROR_HTTP = "http"
    const val ERROR_NETWORK = "network"
    const val ERROR_STORAGE = "storage"
    const val ERROR_UNVERIFIED = "unverified"
}

/** Starts, cancels and observes downloads. One unique work per model id, so a model downloads once. */
class ModelDownloadScheduler(context: Context, private val prefs: ModelPrefs) {
    private val appContext = context.applicationContext

    fun start(modelId: String) {
        val network = if (prefs.allowMobileData) NetworkType.CONNECTED else NetworkType.UNMETERED
        val request = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .setInputData(workDataOf(ModelDownloadKeys.MODEL_ID to modelId))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
            .addTag(TAG)
            .build()
        // REPLACE: a new start (for example after changing the mobile data setting) picks up the .part file.
        WorkManager.getInstance(appContext).enqueueUniqueWork(workName(modelId), ExistingWorkPolicy.REPLACE, request)
    }

    fun cancel(modelId: String) {
        WorkManager.getInstance(appContext).cancelUniqueWork(workName(modelId))
    }

    fun status(modelId: String): Flow<DownloadStatus> =
        WorkManager.getInstance(appContext).getWorkInfosForUniqueWorkFlow(workName(modelId)).map { infos ->
            infos.lastOrNull()?.toStatus() ?: DownloadStatus.Idle
        }

    private fun WorkInfo.toStatus(): DownloadStatus = when (state) {
        WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> DownloadStatus.Waiting
        WorkInfo.State.RUNNING -> DownloadStatus.Running(
            progress.getLong(ModelDownloadKeys.BYTES, 0L),
            progress.getLong(ModelDownloadKeys.TOTAL, -1L),
        )
        WorkInfo.State.FAILED -> DownloadStatus.Failed(outputData.getString(ModelDownloadKeys.ERROR))
        WorkInfo.State.SUCCEEDED, WorkInfo.State.CANCELLED -> DownloadStatus.Idle
    }

    companion object {
        const val TAG = "model-download"

        fun workName(modelId: String) = "model-download-$modelId"
    }
}

sealed interface DownloadStatus {
    data object Idle : DownloadStatus

    /** Queued, usually waiting for Wi-Fi. */
    data object Waiting : DownloadStatus

    data class Running(val bytes: Long, val total: Long) : DownloadStatus

    data class Failed(val error: String?) : DownloadStatus
}

/** What happens once a download has finished and the file is verified. */
object ModelDownloadCompletion {
    /**
     * Queues the captures that waited for a model again, by the same path the app uses at start
     * (`CaptureRepository.enqueuePending`). A failure here must not turn a good download into a failed one.
     * Returns true when the model is installed and the re-queue ran without error.
     */
    suspend fun onFinished(model: CatalogueModel, store: ModelStore, requeue: suspend () -> Unit): Boolean {
        if (!store.isInstalled(model)) return false
        return try {
            requeue()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }
}

class ModelDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val modelId = inputData.getString(ModelDownloadKeys.MODEL_ID) ?: return Result.failure()
        val container = (applicationContext as IdeasApp).container
        val model = container.modelCatalogue.find(modelId) ?: return Result.failure()
        showForeground(model.displayName)
        var lastReport = 0L
        return try {
            container.modelDownloader.download(model) { bytes, total ->
                val now = System.currentTimeMillis()
                if (now - lastReport >= PROGRESS_INTERVAL_MS) {
                    lastReport = now
                    setProgressAsync(workDataOf(ModelDownloadKeys.BYTES to bytes, ModelDownloadKeys.TOTAL to total))
                }
            }
            ModelDownloadCompletion.onFinished(model, container.modelStore) { container.captures.enqueuePending() }
            Result.success()
        } catch (e: ModelDownloadException.Network) {
            if (runAttemptCount + 1 >= MAX_ATTEMPTS) failure(ModelDownloadKeys.ERROR_NETWORK) else Result.retry()
        } catch (e: ModelDownloadException.InsufficientSpace) {
            failure(ModelDownloadKeys.ERROR_SPACE)
        } catch (e: ModelDownloadException.AuthRequired) {
            failure(ModelDownloadKeys.ERROR_AUTH)
        } catch (e: ModelDownloadException.ChecksumMismatch) {
            failure(ModelDownloadKeys.ERROR_CORRUPT)
        } catch (e: ModelDownloadException.Http) {
            failure(ModelDownloadKeys.ERROR_HTTP)
        } catch (e: ModelDownloadException.Storage) {
            failure(ModelDownloadKeys.ERROR_STORAGE)
        } catch (e: ModelDownloadException.Unverifiable) {
            failure(ModelDownloadKeys.ERROR_UNVERIFIED)
        }
    }

    private fun failure(error: String): Result = Result.failure(Data.Builder().putString(ModelDownloadKeys.ERROR, error).build())

    private suspend fun showForeground(name: String) {
        try {
            setForeground(foregroundInfo(name))
        } catch (_: Exception) {
            // Android can refuse a foreground start from the background. The download still runs as normal work.
        }
    }

    /** The notification is indeterminate: exact progress is on the models screen. */
    private fun foregroundInfo(name: String): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, applicationContext.getString(R.string.models_channel_name), NotificationManager.IMPORTANCE_LOW),
        )
        val notification = Notification.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(applicationContext.getString(R.string.models_download_notification, name))
            .setProgress(0, 0, true)
            .setOngoing(true)
            .build()
        return ForegroundInfo(NOTIFICATION_ID + id.hashCode().and(0xFF), notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    private companion object {
        const val CHANNEL_ID = "model_downloads"
        const val NOTIFICATION_ID = 4200
        const val MAX_ATTEMPTS = 5
        const val PROGRESS_INTERVAL_MS = 500L
    }
}
