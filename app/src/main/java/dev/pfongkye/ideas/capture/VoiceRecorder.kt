package dev.pfongkye.ideas.capture

import android.content.Context
import android.media.MediaRecorder
import android.os.SystemClock
import java.io.File

/**
 * Records mono speech from the phone microphone as AAC in an M4A file.
 * 16 kHz is enough for speech and matches what speech models expect.
 */
class VoiceRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var startedAt = 0L

    val isRecording: Boolean get() = recorder != null

    fun start(file: File) {
        check(recorder == null) { "Already recording" }
        val r = MediaRecorder(context)
        try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(SAMPLE_RATE_HZ)
            r.setAudioEncodingBitRate(BIT_RATE)
            r.setOutputFile(file.absolutePath)
            r.prepare()
            r.start()
        } catch (e: Exception) {
            r.release()
            throw e
        }
        recorder = r
        startedAt = SystemClock.elapsedRealtime()
    }

    /** The loudest sample since the last call, 0 to 32767, or 0 when not recording. For a level meter. */
    fun maxAmplitude(): Int = try {
        recorder?.maxAmplitude ?: 0
    } catch (e: RuntimeException) {
        0
    }

    /**
     * Stops recording and returns the duration in milliseconds,
     * or null if the recorder produced no valid audio.
     */
    fun stop(): Long? {
        val r = recorder ?: return null
        recorder = null
        val duration = SystemClock.elapsedRealtime() - startedAt
        return try {
            r.stop()
            duration
        } catch (e: RuntimeException) {
            // MediaRecorder throws when stopped before any audio was captured.
            null
        } finally {
            r.release()
        }
    }

    private companion object {
        const val SAMPLE_RATE_HZ = 16_000
        const val BIT_RATE = 48_000
    }
}
