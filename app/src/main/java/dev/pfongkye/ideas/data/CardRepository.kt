package dev.pfongkye.ideas.data

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow

/** The card names used in [CardEntity.userEditedFields]. */
object CardField {
    const val TITLE = "title"
    const val SUMMARY = "summary"
    const val BODY = "body"
    const val TAGS = "tags"
    const val QUESTIONS = "questions"
}

/** What the library and detail screens read and change. */
class CardRepository(
    private val database: IdeasDatabase,
    private val dao: CardDao,
) {
    fun observeCards(): Flow<List<CardWithDetails>> = dao.observeCards()

    fun observeCard(id: String): Flow<CardWithDetails?> = dao.observeCard(id)

    fun observeCardForCapture(captureId: String): Flow<CardWithDetails?> = dao.observeCardForCapture(captureId)

    suspend fun captureIds(cardId: String): List<String> = dao.captureIdsForCard(cardId)

    suspend fun transcript(captureId: String): ExtractionEntity? =
        dao.getExtraction(captureId, ExtractionKind.TRANSCRIPT)

    /** OCR and diagram extractions of a capture, oldest first. */
    suspend fun extractions(captureId: String): List<ExtractionEntity> = dao.getExtractions(captureId)

    /** Saves the user's edit of the three text fields and remembers which ones changed. */
    suspend fun editText(current: CardEntity, title: String, summary: String, bodyMd: String) {
        val edited = editedSet(current.userEditedFields).toMutableSet()
        if (title != current.title) edited += CardField.TITLE
        if (summary != current.summary) edited += CardField.SUMMARY
        if (bodyMd != current.bodyMd) edited += CardField.BODY
        dao.updateCardFields(
            current.id, title, summary, bodyMd, edited.joinToString(","), System.currentTimeMillis(),
        )
    }

    suspend fun editTags(cardId: String, tags: List<String>) = database.withTransaction {
        dao.replaceTags(cardId, tags)
        markEdited(cardId, CardField.TAGS)
    }

    suspend fun editQuestions(cardId: String, questions: List<String>) = database.withTransaction {
        dao.replaceQuestions(cardId, questions)
        markEdited(cardId, CardField.QUESTIONS)
    }

    suspend fun setQuestionResolved(questionId: String, resolved: Boolean) =
        dao.setQuestionResolved(questionId, resolved)

    suspend fun setStatus(cardId: String, status: CardStatus) =
        dao.setStatus(cardId, status, System.currentTimeMillis())

    suspend fun delete(cardId: String) = dao.deleteCard(cardId)

    private suspend fun markEdited(cardId: String, field: String) {
        val edited = editedSet(dao.editedFields(cardId)) + field
        dao.updateEditedFields(cardId, edited.joinToString(","), System.currentTimeMillis())
    }

    private fun editedSet(value: String?): Set<String> =
        value.orEmpty().split(',').filter { it.isNotBlank() }.toSet()
}
