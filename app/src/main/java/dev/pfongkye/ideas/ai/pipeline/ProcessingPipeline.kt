package dev.pfongkye.ideas.ai.pipeline

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.CaptureContent
import dev.pfongkye.ideas.ai.IdeaDraft
import dev.pfongkye.ideas.ai.ProviderRegistry
import dev.pfongkye.ideas.ai.Transcript
import dev.pfongkye.ideas.data.CaptureStatus
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/** A transcript that was saved by an earlier run. */
data class StoredTranscript(val text: String, val language: String?)

/** Everything the pipeline reads and writes. Implemented over Room in the app and faked in tests. */
interface PipelineStore {
    /** The recording of the capture, or null when the capture or its audio is unknown. */
    suspend fun audioFile(captureId: String): File?

    suspend fun transcript(captureId: String): StoredTranscript?

    suspend fun saveTranscript(captureId: String, transcript: Transcript, language: String?)

    suspend fun hasCard(captureId: String): Boolean

    /** Returns false when the capture already has a card. Must never overwrite one. */
    suspend fun createCard(captureId: String, draft: IdeaDraft): Boolean

    suspend fun setStatus(captureId: String, status: CaptureStatus, error: String?)
}

sealed interface PipelineOutcome {
    data object Done : PipelineOutcome

    /** A temporary failure: run again later. The capture is left PROCESSING. */
    data class Retry(val error: String) : PipelineOutcome

    data class Failed(val error: String) : PipelineOutcome
}

/**
 * Turns a recording into a card in two steps, transcribe then structure. Each step saves its
 * output before the next one starts, and a step whose output exists is skipped, so a failed run
 * resumes where it stopped. The audio file is only ever read.
 */
class ProcessingPipeline(
    private val store: PipelineStore,
    private val providers: ProviderRegistry,
    private val speechLanguageTag: () -> String?,
) {
    /**
     * Runs the steps for [captureId]. [isLastAttempt] turns a retryable failure into a final one.
     */
    suspend fun run(captureId: String, isLastAttempt: Boolean = false): PipelineOutcome {
        store.setStatus(captureId, CaptureStatus.PROCESSING, null)
        return try {
            process(captureId)
            store.setStatus(captureId, CaptureStatus.DONE, null)
            PipelineOutcome.Done
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val ai = e as? AiException ?: AiException.Unexpected(e)
            handle(captureId, ai, isLastAttempt)
        }
    }

    private suspend fun handle(captureId: String, e: AiException, isLastAttempt: Boolean): PipelineOutcome {
        val message = e.message ?: "Processing failed"
        return if (e.retryable && !isLastAttempt) {
            PipelineOutcome.Retry(message)
        } else {
            store.setStatus(captureId, CaptureStatus.FAILED, message)
            PipelineOutcome.Failed(message)
        }
    }

    private suspend fun process(captureId: String) {
        val lang = speechLanguageTag()
        val transcript = store.transcript(captureId)?.text ?: transcribe(captureId, lang)
        if (store.hasCard(captureId)) return
        val draft = structure(CaptureContent(transcript, lang))
        store.createCard(captureId, draft)
    }

    private suspend fun transcribe(captureId: String, lang: String?): String {
        val audio = store.audioFile(captureId)?.takeIf { it.exists() } ?: throw AiException.MissingAudio()
        val transcript = providers.speechToText().transcribe(audio, lang)
        if (transcript.text.length < MIN_TRANSCRIPT_CHARS) throw AiException.EmptyTranscript()
        store.saveTranscript(captureId, transcript, lang)
        return transcript.text
    }

    /** Invalid model output is retried once, then the capture fails (docs/design.md). */
    private suspend fun structure(content: CaptureContent): IdeaDraft {
        val structurer = providers.structurer()
        return try {
            structurer.structure(content)
        } catch (e: AiException.InvalidOutput) {
            structurer.structure(content)
        }
    }

    private companion object {
        const val MIN_TRANSCRIPT_CHARS = 3
    }
}
