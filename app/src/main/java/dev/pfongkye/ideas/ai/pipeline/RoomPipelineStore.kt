package dev.pfongkye.ideas.ai.pipeline

import dev.pfongkye.ideas.ai.IdeaDraft
import dev.pfongkye.ideas.ai.ImageContent
import dev.pfongkye.ideas.ai.Transcript
import dev.pfongkye.ideas.data.CaptureDao
import dev.pfongkye.ideas.data.CaptureStatus
import dev.pfongkye.ideas.data.CardDao
import dev.pfongkye.ideas.data.CardEntity
import dev.pfongkye.ideas.data.CardKind
import dev.pfongkye.ideas.data.CardStatus
import dev.pfongkye.ideas.data.CardTaskEntity
import dev.pfongkye.ideas.data.ExtractionEntity
import dev.pfongkye.ideas.data.ExtractionKind
import dev.pfongkye.ideas.data.MediaFiles
import java.io.File
import java.util.UUID

class RoomPipelineStore(
    private val filesDir: File,
    private val captureDao: CaptureDao,
    private val cardDao: CardDao,
) : PipelineStore {
    override suspend fun media(captureId: String): List<StoredMedia> =
        captureDao.listMedia(captureId).map {
            val file = File(filesDir, it.relativePath)
            StoredMedia(it.id, it.kind, file, MediaFiles.mimeOfFileName(file.name))
        }

    override suspend fun extractions(captureId: String): List<StoredExtraction> =
        cardDao.getExtractions(captureId).map { StoredExtraction(it.mediaId, it.kind, it.text, it.language) }

    override suspend fun saveTranscript(captureId: String, mediaId: String, transcript: Transcript, language: String?) {
        save(captureId, mediaId, ExtractionKind.TRANSCRIPT, transcript.text, transcript.provider, transcript.model, language)
    }

    override suspend fun saveImageContent(captureId: String, mediaId: String, content: ImageContent, language: String?) {
        // A blank DIAGRAM extraction records that a diagram was attempted and none could be built.
        val diagram = (content.mermaid ?: "".takeIf { content.diagramFailed })?.let {
            extraction(captureId, mediaId, ExtractionKind.DIAGRAM, it, content.provider, content.model, language)
        }
        val ocr = extraction(captureId, mediaId, ExtractionKind.OCR, content.text, content.provider, content.model, language)
        // The reading that "Relire" set aside is replaced now that the new one is saved.
        cardDao.replaceImageReading(
            mediaId,
            listOfNotNull(diagram, ocr),
            listOf(ExtractionKind.OCR_PREVIOUS, ExtractionKind.DIAGRAM_PREVIOUS),
        )
    }

    private fun extraction(
        captureId: String,
        mediaId: String,
        kind: ExtractionKind,
        text: String,
        provider: String,
        model: String,
        language: String?,
    ) = ExtractionEntity(
        id = UUID.randomUUID().toString(),
        captureId = captureId,
        mediaId = mediaId,
        kind = kind,
        text = text,
        provider = provider,
        model = model,
        language = language,
        createdAt = System.currentTimeMillis(),
    )

    private suspend fun save(
        captureId: String,
        mediaId: String,
        kind: ExtractionKind,
        text: String,
        provider: String,
        model: String,
        language: String?,
    ) {
        cardDao.upsertExtraction(extraction(captureId, mediaId, kind, text, provider, model, language))
    }

    override suspend fun hasCard(captureId: String): Boolean = cardDao.cardCountForCapture(captureId) > 0

    override suspend fun captureMeta(captureId: String): CaptureMeta {
        val capture = captureDao.getCapture(captureId) ?: return CaptureMeta()
        return CaptureMeta(capture.requestedKind, capture.createdAt)
    }

    override suspend fun createCard(captureId: String, draft: IdeaDraft): Boolean {
        val now = System.currentTimeMillis()
        val kind = cardDao.requestedKind(captureId) ?: CardKind.IDEA
        // An idea never gets tasks or an event, whatever the draft says.
        val d = if (kind == CardKind.IDEA) draft.copy(tasks = emptyList(), event = null) else draft
        val cardId = UUID.randomUUID().toString()
        return cardDao.insertDraftAsCard(
            card = CardEntity(
                id = cardId,
                title = d.title,
                summary = d.summary,
                bodyMd = d.bodyMd,
                status = CardStatus.INBOX,
                createdAt = now,
                updatedAt = now,
                userEditedFields = "",
                promptVersion = d.promptVersion,
                kind = kind,
                eventStartAt = d.event?.startAt,
                eventEndAt = d.event?.endAt,
                eventAllDay = d.event?.allDay ?: false,
            ),
            captureId = captureId,
            tags = d.tags,
            questions = d.openQuestions,
            onlyWhileProcessing = true,
            tasks = d.tasks.mapIndexed { index, task ->
                CardTaskEntity(UUID.randomUUID().toString(), cardId, task.text, false, task.dueAt, task.dueHasTime, index, now)
            },
        )
    }

    override suspend fun refreshCard(captureId: String, draft: IdeaDraft): Boolean =
        cardDao.refreshFromDraft(captureId, draft, System.currentTimeMillis())

    override suspend fun setStatus(captureId: String, status: CaptureStatus, error: String?) {
        // A stopped capture is FAILED already. A cancelled run that is still unwinding must not turn it back into DONE.
        if (status == CaptureStatus.DONE) {
            captureDao.doneIfProcessing(captureId, System.currentTimeMillis())
            return
        }
        captureDao.updateCaptureStatus(captureId, status, error, System.currentTimeMillis())
    }
}
