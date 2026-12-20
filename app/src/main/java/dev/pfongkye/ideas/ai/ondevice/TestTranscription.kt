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
import dev.pfongkye.ideas.ai.AiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/** A voice capture offered for a test transcription. */
data class TestCapture(val captureId: String, val createdAt: Long, val durationMs: Long?)

/** The recording to transcribe, and the cloud transcript of the same capture when there is one. */
class TestAudio(val file: File, val cloudTranscript: String?)

enum class TestFailure { BUSY, LOW_MEMORY, NO_MODEL, AUDIO, OTHER }

/**
 * What a test transcription measured. [realTimeFactor] is processing time divided by audio duration, so
 * below 1 means faster than real time. Processing time includes decoding and loading the model.
 * [wer] compares with the cloud transcript, which is not ground truth.
 */
data class TestTranscriptionResult(
    val captureId: String,
    val text: String,
    val elapsedSeconds: Double,
    val audioSeconds: Double,
    val cloudText: String?,
    val wer: Double?,
    /** The model that transcribed. */
    val modelId: String? = null,
    /** One entry per clip sent to the model, with its time range and join position. */
    val chunks: List<ChunkTranscript> = emptyList(),
) {
    val realTimeFactor: Double? get() = if (audioSeconds > 0) elapsedSeconds / audioSeconds else null
}

sealed interface TestTranscriptionState {
    data object Idle : TestTranscriptionState

    /** [total] is 0 while the recording is decoded and the model loads. */
    data class Running(val captureId: String, val done: Int, val total: Int) : TestTranscriptionState

    data class Done(val result: TestTranscriptionResult) : TestTranscriptionState

    data class Failed(val captureId: String, val reason: TestFailure) : TestTranscriptionState
}

/**
 * Runs one on-device transcription for the models screen and publishes progress and result. It only
 * reads the capture: the stored transcript is never written. Refuses to start while a benchmark runs
 * and, through the runtime lock, while another transcription holds the model.
 */
class TestTranscriptionRunner(
    private val loadAudio: suspend (captureId: String) -> TestAudio?,
    private val transcribe: suspend (File, String?, String?, (Int, Int) -> Unit) -> MeasuredTranscript,
    private val benchmarkRunning: () -> Boolean,
    private val languageTag: () -> String?,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private val _state = MutableStateFlow<TestTranscriptionState>(TestTranscriptionState.Idle)
    val state: StateFlow<TestTranscriptionState> = _state.asStateFlow()

    fun clear() {
        if (_state.value !is TestTranscriptionState.Running) _state.value = TestTranscriptionState.Idle
    }

    /** [modelId] picks the model to test, or null for the first installed one. */
    suspend fun run(captureId: String, modelId: String? = null) {
        val previous = _state.value
        if (previous is TestTranscriptionState.Running) return
        if (!_state.compareAndSet(previous, TestTranscriptionState.Running(captureId, 0, 0))) return
        if (benchmarkRunning()) {
            _state.value = TestTranscriptionState.Failed(captureId, TestFailure.BUSY)
            return
        }
        try {
            val audio = loadAudio(captureId)
            if (audio == null || !audio.file.exists()) {
                _state.value = TestTranscriptionState.Failed(captureId, TestFailure.AUDIO)
                return
            }
            val start = nanoTime()
            val measured = transcribe(audio.file, languageTag(), modelId) { done, total ->
                _state.value = TestTranscriptionState.Running(captureId, done, total)
            }
            val elapsed = (nanoTime() - start) / 1e9
            val text = measured.transcript.text
            _state.value = TestTranscriptionState.Done(
                TestTranscriptionResult(
                    captureId = captureId,
                    text = text,
                    elapsedSeconds = elapsed,
                    audioSeconds = measured.audioSeconds,
                    cloudText = audio.cloudTranscript,
                    wer = audio.cloudTranscript?.let { WordErrorRate.compute(it, text) },
                    modelId = measured.transcript.model,
                    chunks = measured.chunks,
                ),
            )
        } catch (e: CancellationException) {
            _state.value = TestTranscriptionState.Idle
            throw e
        } catch (e: AiException) {
            _state.value = TestTranscriptionState.Failed(captureId, failureOf(e))
        } catch (e: Exception) {
            _state.value = TestTranscriptionState.Failed(captureId, TestFailure.OTHER)
        }
    }

    private fun failureOf(e: AiException) = when (e) {
        is AiException.OnDeviceBusy -> TestFailure.BUSY
        is AiException.OnDeviceLowMemory -> TestFailure.LOW_MEMORY
        is AiException.ModelNotInstalled -> TestFailure.NO_MODEL
        is AiException.AudioDecode, is AiException.MissingAudio -> TestFailure.AUDIO
        else -> TestFailure.OTHER
    }
}

/**
 * Keeps the process alive while a test transcription runs, like [ModelBenchmarkService] and with the same
 * foreground service type, because loading the model and transcribing a long recording takes minutes.
 * Started from the visible models screen, cancellable from the notification, stops itself when done.
 */
class TestTranscriptionService : Service() {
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
        val captureId = intent?.getStringExtra(EXTRA_CAPTURE_ID)
        val modelId = intent?.getStringExtra(EXTRA_MODEL_ID)
        if (captureId == null || job?.isActive == true) {
            if (job?.isActive != true) stopSelf()
            return START_NOT_STICKY
        }
        val container = (application as IdeasApp).container
        job = scope.launch {
            try {
                container.testTranscription.run(captureId, modelId)
            } finally {
                // Free the model's memory unless the processing queue or a benchmark is using it.
                container.onDeviceRuntime.release()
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
            Intent(this, TestTranscriptionService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.models_test_notification))
            .setProgress(0, 0, true)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.models_benchmark_cancel), cancel).build())
            .build()
    }

    companion object {
        private const val ACTION_CANCEL = "dev.pfongkye.ideas.action.CANCEL_TEST_TRANSCRIPTION"
        private const val EXTRA_CAPTURE_ID = "capture_id"
        private const val EXTRA_MODEL_ID = "model_id"
        private const val CHANNEL_ID = "test_transcription"
        private const val NOTIFICATION_ID = 4301

        fun start(context: Context, captureId: String, modelId: String?) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, TestTranscriptionService::class.java)
                    .putExtra(EXTRA_CAPTURE_ID, captureId)
                    .putExtra(EXTRA_MODEL_ID, modelId),
            )
        }

        fun cancel(context: Context) {
            context.startService(Intent(context, TestTranscriptionService::class.java).setAction(ACTION_CANCEL))
        }
    }
}
