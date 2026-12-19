package dev.pfongkye.ideas.ai.ondevice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.content.ContextCompat
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** A benchmark in progress. [stage] is the backend or prompt language being measured. */
data class RunningBenchmark(val modelId: String, val stage: String)

/** Runs one benchmark at a time, stores its result in Settings and publishes progress. */
class ModelBenchmarkRunner(
    private val catalogue: ModelCatalogue,
    private val store: ModelStore,
    private val prefs: ModelPrefs,
    private val benchmark: ModelBenchmark,
    private val speech: OnDeviceSpeechRuntime,
) {
    private val _running = MutableStateFlow<RunningBenchmark?>(null)
    val running: StateFlow<RunningBenchmark?> = _running.asStateFlow()

    fun lastResult(modelId: String): BenchmarkResult? = BenchmarkResult.fromJson(prefs.lastBenchmarkJson(modelId))

    /** Returns null when the model is unknown, not installed, not benchmarkable, or a benchmark or transcription runs. */
    suspend fun run(modelId: String): BenchmarkResult? {
        val model = catalogue.find(modelId)?.takeIf { it.benchmarkSupported } ?: return null
        if (!store.isInstalled(model)) return null
        if (!_running.compareAndSet(null, RunningBenchmark(modelId, ""))) return null
        // A transcription holds the speech lock. Two copies of a model would not fit in memory, so wait for a later try.
        if (!speech.tryLockForBenchmark()) {
            _running.value = null
            return null
        }
        try {
            val result = benchmark.run(model, store.installedFile(model)) { stage -> _running.value = RunningBenchmark(modelId, stage) }
            // The model may have been deleted while the benchmark ran: do not bring its result back.
            if (store.isInstalled(model)) prefs.setLastBenchmarkJson(modelId, result.toJson())
            return result
        } finally {
            speech.unlockForBenchmark()
            _running.value = null
        }
    }
}

/**
 * Keeps the process alive while a benchmark runs. A benchmark loads a model of several GB and runs for
 * a minute or more, and Android would stop a plain background coroutine. It is a foreground service of
 * type specialUse (there is no better type for on-device computation), started from the visible models
 * screen like [dev.pfongkye.ideas.capture.RecordingService], and it stops itself when the benchmark ends.
 */
class ModelBenchmarkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            job?.cancel()
            if (job == null) stopSelf()
            return START_NOT_STICKY
        }
        // Always enter the foreground first: the start came from startForegroundService.
        startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        val modelId = intent?.getStringExtra(EXTRA_MODEL_ID)
        if (modelId == null || job?.isActive == true) {
            if (job?.isActive != true) stopSelf()
            return START_NOT_STICKY
        }
        val runner = (application as IdeasApp).container.modelBenchmarkRunner
        job = scope.launch {
            try {
                runner.run(modelId)
            } finally {
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        job?.cancel()
        super.onDestroy()
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.models_channel_name), NotificationManager.IMPORTANCE_LOW),
        )
        val cancel = PendingIntent.getService(
            this,
            0,
            Intent(this, ModelBenchmarkService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.models_benchmark_notification))
            .setProgress(0, 0, true)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.models_benchmark_cancel), cancel).build())
            .build()
    }

    companion object {
        private const val ACTION_CANCEL = "dev.pfongkye.ideas.action.CANCEL_BENCHMARK"
        private const val EXTRA_MODEL_ID = "model_id"
        private const val CHANNEL_ID = "model_benchmark"
        private const val NOTIFICATION_ID = 4300

        fun start(context: Context, modelId: String) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, ModelBenchmarkService::class.java).putExtra(EXTRA_MODEL_ID, modelId),
            )
        }

        fun cancel(context: Context) {
            context.startService(Intent(context, ModelBenchmarkService::class.java).setAction(ACTION_CANCEL))
        }
    }
}
