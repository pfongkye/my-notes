package dev.pfongkye.ideas.pdf.voice

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.SpeechToText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** What the runner needs from a microphone recorder. The real one wraps `VoiceRecorder`; tests use a fake. */
interface DictationRecorder {
    /** Starts recording to [file]. Throws when the microphone cannot start. */
    fun start(file: File)

    /** Stops and returns the duration in milliseconds, or null when no valid audio was captured. */
    fun stop(): Long?

    /** The current input level, 0 to 1. */
    fun level(): Float
}

/** Why a dictation produced no text. The UI maps each one to a message in the user's language. */
enum class DictationFailure {
    /** The microphone could not start (another app holds it). */
    MIC_UNAVAILABLE,

    /** The recording was shorter than [DictationRunner.MIN_RECORDING_MS]. */
    TOO_SHORT,

    /** The transcript was empty or only fillers. */
    NOTHING_HEARD,

    /** On-device speech is selected and no speech model is installed. */
    MODEL_MISSING,

    /** "Privacy: on-device only" is on and the speech step is set to a cloud provider. Nothing was sent. */
    CLOUD_BLOCKED,

    /** The speech step uses a cloud provider and no API key is set. Nothing was sent. */
    MISSING_KEY,

    /** The provider could not be reached or answered with an error. */
    PROVIDER,

    /** The on-device model is busy or the phone is low on memory. */
    DEVICE_BUSY,

    FAILED,
}

sealed interface DictationState {
    data object Idle : DictationState

    /** [elapsedMs] and [level] (0 to 1) update about ten times a second. */
    data class Recording(val elapsedMs: Long, val level: Float, val limitMs: Long) : DictationState

    data object Transcribing : DictationState

    /** [text] is the cleaned transcript. Call [DictationRunner.reset] once it is used. */
    data class Done(val text: String) : DictationState

    data class Failed(val reason: DictationFailure) : DictationState
}

/**
 * Records one statement, transcribes it with the speech step as configured in Settings, and cleans the text.
 *
 * It is made to be reused: the form filling by voice records one statement or several, one after the other, with the
 * same recorder, state and sheet. After [DictationState.Done] or [DictationState.Failed], call [reset] or [start] again.
 *
 * Privacy: [speech] is the registry's `speechToText()`, called when the recording stops, so the settings of that
 * moment apply. The on-device implementation makes no request. The cloud ones go through CloudGateway, which refuses
 * the request before any network I/O when "Privacy: on-device only" is on or no key is set (N4). The runner never
 * sends anything itself and never logs the transcript or the audio path.
 *
 * The temporary audio file lives in [tempDir] (a cache folder, outside the backup allow-list) and is deleted when the
 * transcription ends, whether it succeeded, failed or was cancelled, and when a recording is cancelled.
 */
class DictationRunner(
    private val recorder: DictationRecorder,
    private val speech: () -> SpeechToText,
    private val tempDir: File,
    private val language: () -> String?,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val limitMs: Long = MAX_RECORDING_MS,
    private val tickMs: Long = TICK_MS,
    /** Whether a number or date said aloud becomes digits. */
    private val normalise: () -> Boolean = { true },
) {
    private val _state = MutableStateFlow<DictationState>(DictationState.Idle)
    val state: StateFlow<DictationState> = _state

    private var file: File? = null
    private var ticker: Job? = null
    private var worker: Job? = null

    val isBusy: Boolean get() = _state.value is DictationState.Recording || _state.value == DictationState.Transcribing

    /** Starts recording. Ignored while a recording or a transcription is running. */
    fun start() {
        if (isBusy) return
        sweep()
        val target = File(tempDir, "$PREFIX${UUID.randomUUID()}$SUFFIX")
        try {
            tempDir.mkdirs()
            recorder.start(target)
        } catch (e: Exception) {
            target.delete()
            _state.value = DictationState.Failed(DictationFailure.MIC_UNAVAILABLE)
            return
        }
        file = target
        _state.value = DictationState.Recording(0, 0f, limitMs)
        ticker = scope.launch {
            var elapsed = 0L
            while (isActive) {
                delay(tickMs)
                elapsed += tickMs
                if (elapsed >= limitMs) {
                    stop()
                    return@launch
                }
                _state.value = DictationState.Recording(elapsed, recorder.level().coerceIn(0f, 1f), limitMs)
            }
        }
    }

    /** Stops recording and starts the transcription. Ignored when not recording. */
    fun stop() {
        if (_state.value !is DictationState.Recording) return
        ticker?.cancel()
        val audio = file
        val duration = recorder.stop()
        if (audio == null || duration == null || duration < MIN_RECORDING_MS) {
            discard()
            _state.value = DictationState.Failed(DictationFailure.TOO_SHORT)
            return
        }
        _state.value = DictationState.Transcribing
        worker = scope.launch {
            try {
                val transcript = withContext(io) { speech().transcribe(audio, language()) }
                val text = DictationCleaner.clean(transcript.text, language(), normalise())
                _state.value = if (text.isBlank()) DictationState.Failed(DictationFailure.NOTHING_HEARD) else DictationState.Done(text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: AiException) {
                _state.value = DictationState.Failed(failureOf(e))
            } catch (e: Exception) {
                _state.value = DictationState.Failed(DictationFailure.FAILED)
            } finally {
                withContext(NonCancellable) { audio.delete() }
                if (file == audio) file = null
            }
        }
    }

    /** Cancels a recording or a transcription. The audio is deleted and the state goes back to idle. */
    fun cancel() {
        ticker?.cancel()
        worker?.cancel()
        if (_state.value is DictationState.Recording) recorder.stop()
        // Deleted here as well as in the worker's finally: a job cancelled before it started never runs its finally.
        discard()
        _state.value = DictationState.Idle
    }

    /** Back to idle after the result or the failure was taken. Does nothing while busy. */
    fun reset() {
        if (!isBusy) _state.value = DictationState.Idle
    }

    private fun discard() {
        file?.delete()
        file = null
    }

    /** Deletes leftovers of a run that was killed before it could clean up. */
    private fun sweep() {
        tempDir.listFiles { f -> f.name.startsWith(PREFIX) && f.name.endsWith(SUFFIX) }?.forEach { it.delete() }
    }

    companion object {
        const val MAX_RECORDING_MS = 30_000L
        const val MIN_RECORDING_MS = 400L
        const val TICK_MS = 100L
        const val PREFIX = "dictation-"
        const val SUFFIX = ".m4a"

        fun failureOf(e: AiException): DictationFailure = when (e) {
            is AiException.CloudBlocked -> DictationFailure.CLOUD_BLOCKED
            is AiException.MissingApiKey -> DictationFailure.MISSING_KEY
            is AiException.ModelNotInstalled -> DictationFailure.MODEL_MISSING
            is AiException.EmptyTranscript -> DictationFailure.NOTHING_HEARD
            is AiException.Network, is AiException.Http -> DictationFailure.PROVIDER
            is AiException.OnDeviceBusy, is AiException.OnDeviceLowMemory -> DictationFailure.DEVICE_BUSY
            else -> DictationFailure.FAILED
        }
    }
}
