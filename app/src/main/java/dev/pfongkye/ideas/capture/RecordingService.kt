package dev.pfongkye.ideas.capture

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.IBinder
import android.os.SystemClock
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.MainActivity
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.data.CaptureRepository
import dev.pfongkye.ideas.data.NewVoiceCapture
import dev.pfongkye.ideas.data.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Foreground service that owns the microphone.
 *
 * It stays alive while a recording runs, or while the headset trigger is enabled
 * ("armed"). The service has to be started while the app is visible: Android only
 * lets a service that began in the foreground keep using the microphone later.
 */
class RecordingService : Service() {

    private class ActiveRecording(
        val capture: NewVoiceCapture,
        val startedAtElapsedMs: Long,
        val registerJob: Job,
    )

    // Not cancelled in onDestroy: the last database write must finish after the service stops.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var repository: CaptureRepository
    private lateinit var settings: Settings
    private lateinit var recorder: VoiceRecorder
    private lateinit var cues: Cues

    private var session: MediaSession? = null
    private var current: ActiveRecording? = null
    private var segmentTimer: Job? = null
    private var lastTriggerAt = 0L

    override fun onCreate() {
        super.onCreate()
        val container = (application as IdeasApp).container
        repository = container.captures
        settings = container.settings
        recorder = VoiceRecorder(this)
        cues = Cues(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!enterForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_ARM -> settings.headsetTriggerEnabled = true
            ACTION_DISARM -> settings.headsetTriggerEnabled = false
            ACTION_TOGGLE -> if (current != null) stopRecording() else startRecording()
            ACTION_START -> startRecording()
            ACTION_STOP -> stopRecording()
        }
        if (settings.headsetTriggerEnabled) ensureSession() else releaseSession()
        if (!stopIfIdle()) publish()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopRecording()
        segmentTimer?.cancel()
        releaseSession()
        cues.release()
        RecorderState.update { copy(armed = false, recording = false) }
        CaptureTileService.requestRefresh(this)
        CaptureWidgetProvider.refresh(this)
        super.onDestroy()
    }

    // region Foreground and lifetime

    private fun enterForeground(): Boolean = try {
        startForeground(
            NOTIFICATION_ID,
            buildNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
        )
        true
    } catch (e: SecurityException) {
        RecorderState.update { copy(error = "Android refused to start the microphone service") }
        false
    } catch (e: IllegalStateException) {
        // ForegroundServiceStartNotAllowedException: the app was not visible when it started.
        RecorderState.update { copy(error = "Open the app once, then try again") }
        false
    }

    /** Stops the service when nothing needs it. Returns true if it did. */
    private fun stopIfIdle(): Boolean {
        if (current != null || settings.headsetTriggerEnabled) return false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        return true
    }

    // endregion

    // region Recording

    private fun startRecording() {
        if (current != null) return
        if (!hasMicPermission()) {
            RecorderState.update { copy(error = "Microphone permission is missing") }
            return
        }
        val capture = repository.prepareVoiceCapture()
        try {
            recorder.start(capture.file)
        } catch (e: Exception) {
            capture.file.parentFile?.deleteRecursively()
            RecorderState.update { copy(error = "Could not start recording: ${e.message}") }
            return
        }
        val startedAt = SystemClock.elapsedRealtime()
        val registerJob = scope.launch {
            try {
                repository.registerVoiceCapture(capture)
            } catch (e: Exception) {
                RecorderState.update { copy(error = "Could not save the capture: ${e.message}") }
            }
        }
        current = ActiveRecording(capture, startedAt, registerJob)
        RecorderState.update { copy(recording = true, startedAtElapsedMs = startedAt, error = null) }
        cues.started()
        scheduleSegmentLimit()
    }

    private fun stopRecording() {
        val active = current ?: return
        current = null
        segmentTimer?.cancel()
        val durationMs = recorder.stop()
        cues.stopped()
        RecorderState.update { copy(recording = false) }
        scope.launch {
            try {
                active.registerJob.join()
                if (durationMs != null) {
                    repository.finishVoiceCapture(active.capture, durationMs)
                } else {
                    // Nothing usable was recorded, for example a start followed by an instant stop.
                    repository.delete(active.capture.captureId)
                }
            } catch (e: Exception) {
                RecorderState.update { copy(error = "Could not save the capture: ${e.message}") }
            }
        }
    }

    /** Splits very long recordings so a single file never grows beyond [MAX_SEGMENT_MS]. */
    private fun scheduleSegmentLimit() {
        segmentTimer?.cancel()
        segmentTimer = scope.launch {
            delay(MAX_SEGMENT_MS)
            stopRecording()
            startRecording()
            publish()
        }
    }

    private fun hasMicPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    // endregion

    // region Headset button

    private fun ensureSession() {
        if (session != null) return
        session = MediaSession(this, "IdeasHeadsetTrigger").apply {
            setCallback(
                object : MediaSession.Callback() {
                    override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean =
                        handleMediaButton(mediaButtonIntent)
                },
            )
            setPlaybackState(playbackState())
            isActive = true
        }
    }

    private fun releaseSession() {
        session?.run {
            isActive = false
            release()
        }
        session = null
    }

    private fun handleMediaButton(intent: Intent): Boolean {
        val event = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java) ?: return false
        val phase = if (event.action == KeyEvent.ACTION_DOWN) "down" else "up"
        RecorderState.update {
            copy(lastMediaKey = "${KeyEvent.keyCodeToString(event.keyCode)} $phase")
        }
        if (event.keyCode !in TRIGGER_KEYS) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastTriggerAt >= TRIGGER_DEBOUNCE_MS) {
                lastTriggerAt = now
                if (current != null) stopRecording() else startRecording()
                publish()
            }
        }
        return true
    }

    private fun playbackState(): PlaybackState = PlaybackState.Builder()
        .setActions(
            PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP,
        )
        .setState(
            if (current != null) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
            PlaybackState.PLAYBACK_POSITION_UNKNOWN,
            1f,
        )
        .build()

    // endregion

    // region Notification and shared state

    private fun publish() {
        RecorderState.update { copy(armed = session != null) }
        session?.setPlaybackState(playbackState())
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())
        CaptureTileService.requestRefresh(this)
        CaptureWidgetProvider.refresh(this)
    }

    private fun buildNotification(): Notification {
        val active = current
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val toggle = PendingIntent.getService(
            this,
            1,
            Intent(this, RecordingService::class.java).setAction(ACTION_TOGGLE),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val actionLabel = getString(
            if (active != null) R.string.notif_action_stop else R.string.notif_action_record,
        )
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentIntent(openApp)
            .setOngoing(true)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_mic),
                    actionLabel,
                    toggle,
                ).build(),
            )
        if (active != null) {
            val elapsed = SystemClock.elapsedRealtime() - active.startedAtElapsedMs
            builder.setContentTitle(getString(R.string.notif_title_recording))
                .setUsesChronometer(true)
                .setWhen(System.currentTimeMillis() - elapsed)
        } else {
            builder.setContentTitle(getString(R.string.notif_title_ready))
                .setContentText(getString(R.string.notif_text_ready))
        }
        return builder.build()
    }

    // endregion

    companion object {
        const val ACTION_ARM = "dev.pfongkye.ideas.action.ARM"
        const val ACTION_DISARM = "dev.pfongkye.ideas.action.DISARM"
        const val ACTION_TOGGLE = "dev.pfongkye.ideas.action.TOGGLE"
        const val ACTION_START = "dev.pfongkye.ideas.action.START"
        const val ACTION_STOP = "dev.pfongkye.ideas.action.STOP"

        private const val CHANNEL_ID = "recording"
        private const val NOTIFICATION_ID = 1
        private const val MAX_SEGMENT_MS = 30L * 60 * 1000
        private const val TRIGGER_DEBOUNCE_MS = 600L

        private val TRIGGER_KEYS = setOf(
            KeyEvent.KEYCODE_HEADSETHOOK,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE,
        )

        fun send(context: Context, action: String) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, RecordingService::class.java).setAction(action),
            )
        }
    }
}
