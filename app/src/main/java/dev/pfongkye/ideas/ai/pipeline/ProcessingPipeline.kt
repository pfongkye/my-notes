package dev.pfongkye.ideas.ai.pipeline

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.CaptureContent
import dev.pfongkye.ideas.ai.IdeaDraft
import dev.pfongkye.ideas.ai.ImageContent
import dev.pfongkye.ideas.ai.ProviderRegistry
import dev.pfongkye.ideas.ai.Transcript
import dev.pfongkye.ideas.data.CaptureStatus
import dev.pfongkye.ideas.data.CardKind
import dev.pfongkye.ideas.data.ExtractionKind
import dev.pfongkye.ideas.data.MediaKind
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException

/** A media file of a capture, with the MIME type implied by its stored file name. */
data class StoredMedia(val id: String, val kind: MediaKind, val file: File, val mimeType: String)

/** What the pipeline needs to know about the capture itself: the kind the user asked for and when it was made (epoch ms). */
data class CaptureMeta(val kind: CardKind = CardKind.IDEA, val createdAt: Long = System.currentTimeMillis())

/** A text extraction saved by an earlier run. [mediaId] is null for extractions not tied to a file. */
data class StoredExtraction(val mediaId: String?, val kind: ExtractionKind, val text: String, val language: String?)

/** Everything the pipeline reads and writes. Implemented over Room in the app and faked in tests. */
interface PipelineStore {
    /** The media files of the capture, oldest first. Empty when the capture is unknown. */
    suspend fun media(captureId: String): List<StoredMedia>

    suspend fun extractions(captureId: String): List<StoredExtraction>

    suspend fun saveTranscript(captureId: String, mediaId: String, transcript: Transcript, language: String?)

    /**
     * Saves what was read from one image or PDF: an OCR extraction, plus a DIAGRAM extraction when
     * [content] has Mermaid. The OCR row is written last, so it marks the step as done.
     */
    suspend fun saveImageContent(captureId: String, mediaId: String, content: ImageContent, language: String?)

    suspend fun hasCard(captureId: String): Boolean

    /** The requested kind and creation time of the capture. Defaults to an idea made now. */
    suspend fun captureMeta(captureId: String): CaptureMeta = CaptureMeta()

    /** Returns false when the capture already has a card. Must never overwrite one. */
    suspend fun createCard(captureId: String, draft: IdeaDraft): Boolean

    /**
     * Applies a new draft to the existing card of the capture, leaving every field the user edited
     * as it is. Returns false when the capture has no card.
     */
    suspend fun refreshCard(captureId: String, draft: IdeaDraft): Boolean

    suspend fun setStatus(captureId: String, status: CaptureStatus, error: String?)
}

sealed interface PipelineOutcome {
    data object Done : PipelineOutcome

    /** A temporary failure: run again later. The capture is left PROCESSING. */
    data class Retry(val error: String) : PipelineOutcome

    data class Failed(val error: String) : PipelineOutcome

    /**
     * A step needs the cloud and the settings forbid it (privacy switch or a step set to the device).
     * The capture goes back to QUEUED with what is already saved, and runs again when the settings change.
     */
    data object Waiting : PipelineOutcome
}

/**
 * Turns a capture into a card: transcribe the recording, read each image or PDF, then structure.
 * Shared text skips reading. Each step saves its
 * output before the next one starts, and a step whose output exists is skipped, so a failed run
 * resumes where it stopped. The audio file is only ever read.
 */
class ProcessingPipeline(
    private val store: PipelineStore,
    private val providers: ProviderRegistry,
    private val speechLanguageTag: () -> String?,
    private val progress: ProcessingProgress = ProcessingProgress(),
    /** The zone dates are read in. Only used for TODO and NOTE captures. */
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    /** True when the step runs on the phone. Only labels the progress shown to the user. */
    private val runsOnDevice: (Capability) -> Boolean = { false },
) {
    private fun where(capability: Capability) = if (runsOnDevice(capability)) Where.DEVICE else Where.CLOUD

    /**
     * Runs the steps for [captureId]. [isLastAttempt] turns a retryable failure into a final one.
     */
    suspend fun run(captureId: String, isLastAttempt: Boolean = false): PipelineOutcome {
        store.setStatus(captureId, CaptureStatus.PROCESSING, null)
        val reporter = ProgressReporter(captureId, progress)
        return try {
            withContext(reporter) { process(captureId) }
            // A stop that arrived while the last step ran must not be followed by DONE.
            currentCoroutineContext().ensureActive()
            store.setStatus(captureId, CaptureStatus.DONE, null)
            PipelineOutcome.Done
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A stopped run can fail with a plain exception while it unwinds from native code. It must not
            // write FAILED or QUEUED over the status of a retry, nor ask for another attempt.
            currentCoroutineContext().ensureActive()
            handleError(captureId, e, isLastAttempt)
        } finally {
            // Done, failed, waiting, retrying or stopped: the step text is only for a job that is running.
            // Only this run's own entry: after Stop and Retry the new run may already have written its step.
            progress.clear(captureId, reporter.run)
        }
    }

    private suspend fun handleError(captureId: String, e: Exception, isLastAttempt: Boolean): PipelineOutcome = when (e) {
        is AiException.CloudBlocked -> {
            store.setStatus(captureId, CaptureStatus.QUEUED, null)
            PipelineOutcome.Waiting
        }
        is AiException.ModelNotInstalled -> {
            // A missing on-device model waits like a blocked cloud step: the capture stays queued until the model is installed.
            store.setStatus(captureId, CaptureStatus.QUEUED, null)
            PipelineOutcome.Waiting
        }
        else -> handle(captureId, e as? AiException ?: AiException.Unexpected(e), isLastAttempt)
    }

    private suspend fun handle(captureId: String, e: AiException, isLastAttempt: Boolean): PipelineOutcome {
        val message = e.toStoredError()
        return if (e.retryable && !isLastAttempt) {
            PipelineOutcome.Retry(message)
        } else {
            store.setStatus(captureId, CaptureStatus.FAILED, message)
            PipelineOutcome.Failed(message)
        }
    }

    private suspend fun process(captureId: String) {
        val hasCard = store.hasCard(captureId)
        val media = store.media(captureId)
        val saved = store.extractions(captureId)
        // A capture with a card is processed again only when an image lost its reading, which is
        // what editing a drawing does. Then the card is refreshed instead of created.
        if (hasCard && media.none { it.needsReading(saved) }) return
        val lang = speechLanguageTag()
        if (media.isEmpty() || media.any { !it.file.exists() }) {
            throw if (media.any { it.kind == MediaKind.AUDIO } || media.isEmpty()) AiException.MissingAudio() else AiException.MissingMedia()
        }
        val hasVisual = media.any { it.kind == MediaKind.IMAGE || it.kind == MediaKind.PDF || it.kind == MediaKind.TEXT }

        var transcript = ""
        media.firstOrNull { it.kind == MediaKind.AUDIO }?.let { audio ->
            transcript = saved.firstOrNull { it.kind == ExtractionKind.TRANSCRIPT }?.text
                ?: transcribe(captureId, audio, lang, hasVisual)
        }

        val documents = mutableListOf<String>()
        val diagrams = mutableListOf<String>()
        for (item in media) {
            when (item.kind) {
                MediaKind.TEXT -> item.file.readText().trim().takeIf { it.isNotEmpty() }?.let { documents += it }
                MediaKind.IMAGE, MediaKind.PDF -> {
                    val done = saved.firstOrNull { it.kind == ExtractionKind.OCR && it.mediaId == item.id }
                    if (done != null) {
                        done.text.takeIf { it.isNotBlank() }?.let { documents += it }
                        saved.firstOrNull { it.kind == ExtractionKind.DIAGRAM && it.mediaId == item.id }
                            ?.text?.takeIf { it.isNotBlank() }?.let { diagrams += it }
                    } else {
                        val content = readImage(item, lang)
                        store.saveImageContent(captureId, item.id, content, lang)
                        content.text.takeIf { it.isNotBlank() }?.let { documents += it }
                        content.mermaid?.let { diagrams += it }
                    }
                }
                MediaKind.AUDIO -> Unit
            }
        }
        if (transcript.isBlank() && documents.isEmpty() && diagrams.isEmpty()) throw AiException.EmptyContent()
        // A refresh of an existing card never reads tasks, so it keeps the idea prompt.
        val meta = if (hasCard) CaptureMeta(CardKind.IDEA) else store.captureMeta(captureId)
        val draft = structure(CaptureContent(transcript, lang, documents, diagrams, meta.kind, meta.createdAt, zone().id))
        if (hasCard) store.refreshCard(captureId, draft) else store.createCard(captureId, draft)
    }

    private fun StoredMedia.needsReading(saved: List<StoredExtraction>): Boolean =
        (kind == MediaKind.IMAGE || kind == MediaKind.PDF) &&
            saved.none { it.kind == ExtractionKind.OCR && it.mediaId == id }

    private suspend fun transcribe(captureId: String, audio: StoredMedia, lang: String?, hasOtherContent: Boolean): String {
        reportProgress(ProgressStep.Transcribing(), where(Capability.SPEECH_TO_TEXT))
        val transcript = providers.speechToText().transcribe(audio.file, lang)
        if (transcript.text.length < MIN_TRANSCRIPT_CHARS) {
            // A silent recording next to images is fine. A voice-only capture has nothing to work with.
            if (!hasOtherContent) throw AiException.EmptyTranscript()
            // Saved empty so a retry does not pay for transcription again.
            store.saveTranscript(captureId, audio.id, transcript, lang)
            return ""
        }
        store.saveTranscript(captureId, audio.id, transcript, lang)
        return transcript.text
    }

    /** Invalid model output is retried once, like structuring. */
    private suspend fun readImage(item: StoredMedia, lang: String?): ImageContent {
        val reader = providers.imageReader()
        reportProgress(ProgressStep.ReadingPage(), where(Capability.IMAGE_READING))
        return try {
            reader.read(item.file, item.mimeType, lang)
        } catch (e: AiException.InvalidOutput) {
            reader.read(item.file, item.mimeType, lang)
        }
    }

    /** Invalid model output is retried once, with a different request for on-device models, then the capture fails (docs/design.md). */
    private suspend fun structure(content: CaptureContent): IdeaDraft {
        val structurer = providers.structurer()
        reportProgress(ProgressStep.CreatingCard, where(Capability.STRUCTURING))
        val draft = try {
            structurer.structure(content)
        } catch (e: AiException.InvalidOutput) {
            structurer.structureRetry(content)
        }
        var body = draft.bodyMd
        if (draft.condensed) body = body.trimEnd() + "\n\n" + CondensedNote.forLanguage(content.languageHint)
        if (draft.truncated) body = body.trimEnd() + "\n\n" + TruncationNote.forLanguage(content.languageHint)
        return if (body == draft.bodyMd) draft else draft.copy(bodyMd = body)
    }

    private companion object {
        const val MIN_TRANSCRIPT_CHARS = 3
    }
}

/** Added to the body of a card whose structuring was cut short. Like the skipped-pages note, it is text in the card, in the capture language. Card bodies are plain text, so the notes carry no Markdown emphasis. */
object TruncationNote {
    fun forLanguage(lang: String?): String =
        if (lang?.lowercase()?.startsWith("fr") == true) "Note : la fiche peut être incomplète, le modèle a été interrompu ou le texte raccourci."
        else "Note: this card may be incomplete, the model was cut off or the text was shortened."
}

/** Added to the body of a card made from notes of a long document. The raw view keeps the full text. */
object CondensedNote {
    fun forLanguage(lang: String?): String =
        if (lang?.lowercase()?.startsWith("fr") == true) "Note : un long document a été résumé. Le texte complet est dans la vue Brute."
        else "Note: a long document was condensed. The full text is in the Raw view."
}
