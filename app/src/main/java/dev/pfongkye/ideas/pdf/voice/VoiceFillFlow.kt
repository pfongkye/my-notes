package dev.pfongkye.ideas.pdf.voice

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.FormFiller
import dev.pfongkye.ideas.ai.FormFillWire
import dev.pfongkye.ideas.ai.FormFillingReadiness
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.RawFill
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** What the user must settle before voice filling can start. Nothing was sent for any of these. */
sealed interface FillPrompt {
    /** No model installed and nothing chosen: install one or choose a cloud provider. */
    data object NeedsChoice : FillPrompt

    /** On-device was chosen and no model is installed. */
    data object ModelMissing : FillPrompt

    /** The step is set to the cloud and "Privacy: on-device only" is on. */
    data object PrivacyBlocked : FillPrompt

    data class MissingKey(val provider: Provider) : FillPrompt
}

/** Why the form has no field to fill by speaking. The user is offered Dicter in both cases. */
enum class DictationOnlyReason {
    /** No fields and no text: a scan. */
    SCANNED,

    /** Text, but nothing that looks like a field. */
    NO_FIELDS,
}

/** Why a run ended without a result. The UI maps each one to a message in the language of the app. */
enum class FillFailure {
    CLOUD_BLOCKED,
    MISSING_KEY,
    MODEL_MISSING,
    PROVIDER,
    DEVICE_BUSY,
    TOO_LONG,
    UNREADABLE,
    NOTHING_TO_FILL,
    READ_FAILED,
    APPLY_FAILED,
    FAILED,
}

sealed interface VoiceFillState {
    data object Idle : VoiceFillState

    /** A prerequisite is missing: the sheet explains and offers to install or choose. */
    data class Choose(val prompt: FillPrompt) : VoiceFillState

    /** First cloud run: the user must accept that the text of what is said and the field labels go to [provider]. */
    data class Disclosure(val provider: Provider) : VoiceFillState

    /** Reading the form for what can be filled. */
    data object Preparing : VoiceFillState

    data class DictationOnly(val reason: DictationOnlyReason) : VoiceFillState

    /** The recording sheet is open for statement number `statements.size + 1`. The runner's own state tells recording, transcribing or failed. */
    data class Listening(val statements: List<String>) : VoiceFillState

    /** One or more statements are in. The user adds another one or starts filling. */
    data class Heard(val statements: List<String>) : VoiceFillState

    /** Model calls: [done] of [total] chunks of fields. */
    data class Filling(val done: Int, val total: Int) : VoiceFillState

    data class Review(val review: ReviewState) : VoiceFillState

    data object Applying : VoiceFillState

    data class Done(val report: ApplyReport) : VoiceFillState

    /** [retry] is true when the statements and the fields are still held, so the same request can be made again. */
    data class Failed(val failure: FillFailure, val retry: Boolean) : VoiceFillState
}

/** Remembers that the user saw the first-run notice for sending text to a cloud provider. */
interface DisclosureStore {
    fun seen(provider: Provider): Boolean
    fun markSeen(provider: Provider)
}

/**
 * The flow of "Remplir en parlant". It holds no Android class, so the JVM tests run all of it with fakes.
 *
 * Privacy: audio is handled by [dictation] (temporary file, deleted when the transcription ends or is cancelled).
 * The statements and the proposed values live in this object only and are dropped by [cancel], by a finished
 * review and by [dismiss]. They are never written anywhere and never logged. Only the transcript and the field labels
 * go to [filler], which is the registry's step: it refuses a cloud call when "Privacy: on-device only" is on or no key is set.
 * A first cloud run waits for the notice to be accepted ([acceptDisclosure]) before anything is sent, even the form is not read before.
 *
 * Cancel is honoured at every step: the model call is cancelled with its coroutine, the recording is stopped and its audio deleted.
 */
class VoiceFillFlow(
    private val scope: CoroutineScope,
    private val dictation: DictationRunner,
    private val readiness: () -> FormFillingReadiness,
    private val disclosure: DisclosureStore,
    private val extract: suspend () -> ExtractionResult,
    private val filler: () -> FormFiller,
    private val apply: suspend (accepted: List<ReviewItem>, targets: List<FillTarget>) -> ApplyReport,
    private val language: () -> String?,
) {
    private val _state = MutableStateFlow<VoiceFillState>(VoiceFillState.Idle)
    val state: StateFlow<VoiceFillState> = _state

    /** What the runner is doing, for the recording sheet. */
    val dictationState get() = dictation.state

    private var statements: List<String> = emptyList()
    private var targets: List<FillTarget> = emptyList()
    private var job: Job? = null

    init {
        scope.launch {
            dictation.state.collect { s ->
                val current = _state.value
                if (s is DictationState.Done && current is VoiceFillState.Listening) {
                    statements = current.statements + s.text
                    dictation.reset()
                    _state.value = VoiceFillState.Heard(statements)
                }
            }
        }
    }

    val isOpen: Boolean get() = _state.value != VoiceFillState.Idle

    /** The menu entry was chosen. Checks what is needed, then reads the form. Does nothing while a run is open. */
    fun begin() {
        if (isOpen) return
        when (val ready = readiness()) {
            FormFillingReadiness.ReadyOnDevice -> prepare()
            is FormFillingReadiness.ReadyCloud ->
                if (disclosure.seen(ready.provider)) prepare() else _state.value = VoiceFillState.Disclosure(ready.provider)
            FormFillingReadiness.NeedsChoice -> _state.value = VoiceFillState.Choose(FillPrompt.NeedsChoice)
            FormFillingReadiness.ModelMissing -> _state.value = VoiceFillState.Choose(FillPrompt.ModelMissing)
            FormFillingReadiness.PrivacyBlocked -> _state.value = VoiceFillState.Choose(FillPrompt.PrivacyBlocked)
            is FormFillingReadiness.MissingKey -> _state.value = VoiceFillState.Choose(FillPrompt.MissingKey(ready.provider))
        }
    }

    fun acceptDisclosure() {
        val shown = _state.value as? VoiceFillState.Disclosure ?: return
        disclosure.markSeen(shown.provider)
        prepare()
    }

    private fun prepare() {
        _state.value = VoiceFillState.Preparing
        job = scope.launch {
            try {
                when (val found = extract()) {
                    ExtractionResult.NoTextLayer -> _state.value = VoiceFillState.DictationOnly(DictationOnlyReason.SCANNED)
                    ExtractionResult.NoTargets -> _state.value = VoiceFillState.DictationOnly(DictationOnlyReason.NO_FIELDS)
                    is ExtractionResult.Found -> {
                        targets = found.targets
                        statements = emptyList()
                        openRecording()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = VoiceFillState.Failed(FillFailure.READ_FAILED, retry = false)
            }
        }
    }

    private fun openRecording() {
        dictation.reset()
        _state.value = VoiceFillState.Listening(statements)
    }

    /** Starts recording the statement (the screen asked for the microphone permission before). */
    fun startRecording() {
        if (_state.value is VoiceFillState.Listening) dictation.start()
    }

    fun stopRecording() = dictation.stop()

    /** The recording sheet was closed. A recording or transcription in progress is cancelled and its audio deleted. */
    fun cancelRecording() {
        val current = _state.value as? VoiceFillState.Listening ?: return
        dictation.cancel()
        _state.value = if (current.statements.isEmpty()) endRun() else VoiceFillState.Heard(current.statements)
    }

    /** Another statement, from the list of statements or after a failure that keeps them. */
    fun addStatement() {
        val current = _state.value
        if (current !is VoiceFillState.Heard && !(current is VoiceFillState.Failed && current.retry)) return
        openRecording()
    }

    /** Sends the statements and the field labels to the step and checks what comes back. */
    fun fill() {
        val ready = _state.value
        if (ready !is VoiceFillState.Heard && !(ready is VoiceFillState.Failed && ready.retry)) return
        val transcript = statements.joinToString("\n")
        val chunks = chunksOf(targets)
        _state.value = VoiceFillState.Filling(0, chunks.size)
        job = scope.launch {
            try {
                val step = filler()
                val raw = mutableListOf<RawFill>()
                chunks.forEachIndexed { i, chunk ->
                    raw += step.fill(transcript, chunk, language())
                    _state.value = VoiceFillState.Filling(i + 1, chunks.size)
                }
                val result = FillValidator.validate(transcript, targets, raw, language())
                _state.value = if (result.fills.isEmpty()) {
                    VoiceFillState.Failed(FillFailure.NOTHING_TO_FILL, retry = true)
                } else {
                    VoiceFillState.Review(ReviewState.of(result.fills))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AiException) {
                val failure = failureOf(e)
                _state.value = VoiceFillState.Failed(failure, retry = failure in RETRYABLE)
            } catch (e: Exception) {
                _state.value = VoiceFillState.Failed(FillFailure.FAILED, retry = true)
            }
        }
    }

    fun review(action: ReviewAction) {
        val current = _state.value as? VoiceFillState.Review ?: return
        _state.value = VoiceFillState.Review(current.review.reduce(action))
    }

    /** Applies the accepted values. The statements are dropped as soon as the review is applied. */
    fun applyReview() {
        val current = _state.value as? VoiceFillState.Review ?: return
        val accepted = current.review.accepted
        if (accepted.isEmpty()) return
        val all = targets
        _state.value = VoiceFillState.Applying
        statements = emptyList()
        job = scope.launch {
            try {
                _state.value = VoiceFillState.Done(apply(accepted, all))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = VoiceFillState.Failed(FillFailure.APPLY_FAILED, retry = false)
            } finally {
                targets = emptyList()
            }
        }
    }

    /** Stops whatever runs (recording, transcription, model call), deletes the temporary audio and forgets everything. */
    fun cancel() {
        job?.cancel()
        job = null
        dictation.cancel()
        _state.value = endRun()
    }

    /** The result or the message was read. */
    fun dismiss() = cancel()

    private fun endRun(): VoiceFillState {
        statements = emptyList()
        targets = emptyList()
        return VoiceFillState.Idle
    }

    private fun chunksOf(all: List<FillTarget>): List<List<FillTarget>> =
        all.groupBy { it.page }.toSortedMap().values.flatMap { it.chunked(FormFillWire.MAX_TARGETS_PER_CALL) }

    companion object {
        /** Failures where asking again can work: the others need a change in Settings first. */
        private val RETRYABLE = setOf(FillFailure.PROVIDER, FillFailure.DEVICE_BUSY, FillFailure.UNREADABLE, FillFailure.FAILED)

        fun failureOf(e: AiException): FillFailure = when (e) {
            is AiException.CloudBlocked -> FillFailure.CLOUD_BLOCKED
            is AiException.MissingApiKey -> FillFailure.MISSING_KEY
            is AiException.ModelNotInstalled -> FillFailure.MODEL_MISSING
            is AiException.Network, is AiException.Http -> FillFailure.PROVIDER
            is AiException.OnDeviceBusy, is AiException.OnDeviceLowMemory -> FillFailure.DEVICE_BUSY
            is AiException.OnDeviceInputTooLong -> FillFailure.TOO_LONG
            is AiException.InvalidOutput -> FillFailure.UNREADABLE
            else -> FillFailure.FAILED
        }
    }
}
