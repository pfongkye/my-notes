package dev.pfongkye.ideas.ai.pipeline

import dev.pfongkye.ideas.ai.IdeaDraft
import dev.pfongkye.ideas.ai.Transcript
import dev.pfongkye.ideas.data.CaptureDao
import dev.pfongkye.ideas.data.CaptureStatus
import dev.pfongkye.ideas.data.CardDao
import dev.pfongkye.ideas.data.CardEntity
import dev.pfongkye.ideas.data.CardStatus
import dev.pfongkye.ideas.data.ExtractionEntity
import dev.pfongkye.ideas.data.ExtractionKind
import dev.pfongkye.ideas.data.MediaKind
import java.io.File
import java.util.UUID

class RoomPipelineStore(
    private val filesDir: File,
    private val captureDao: CaptureDao,
    private val cardDao: CardDao,
) : PipelineStore {
    override suspend fun audioFile(captureId: String): File? =
        captureDao.getMedia(captureId, MediaKind.AUDIO)?.let { File(filesDir, it.relativePath) }

    override suspend fun transcript(captureId: String): StoredTranscript? =
        cardDao.getExtraction(captureId, ExtractionKind.TRANSCRIPT)?.let { StoredTranscript(it.text, it.language) }

    override suspend fun saveTranscript(captureId: String, transcript: Transcript, language: String?) {
        cardDao.upsertExtraction(
            ExtractionEntity(
                id = UUID.randomUUID().toString(),
                captureId = captureId,
                mediaId = captureDao.getMedia(captureId, MediaKind.AUDIO)?.id,
                kind = ExtractionKind.TRANSCRIPT,
                text = transcript.text,
                provider = transcript.provider.name,
                model = transcript.model,
                language = language,
                createdAt = System.currentTimeMillis(),
            ),
        )
    }

    override suspend fun hasCard(captureId: String): Boolean = cardDao.cardCountForCapture(captureId) > 0

    override suspend fun createCard(captureId: String, draft: IdeaDraft): Boolean {
        val now = System.currentTimeMillis()
        return cardDao.insertDraftAsCard(
            card = CardEntity(
                id = UUID.randomUUID().toString(),
                title = draft.title,
                summary = draft.summary,
                bodyMd = draft.bodyMd,
                status = CardStatus.INBOX,
                createdAt = now,
                updatedAt = now,
                userEditedFields = "",
                promptVersion = draft.promptVersion,
            ),
            captureId = captureId,
            tags = draft.tags,
            questions = draft.openQuestions,
        )
    }

    override suspend fun setStatus(captureId: String, status: CaptureStatus, error: String?) {
        captureDao.updateCaptureStatus(captureId, status, error, System.currentTimeMillis())
    }
}
