package dev.pfongkye.ideas.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
abstract class CardDao : SearchIndexDao() {

    @Transaction
    @Query("SELECT * FROM card ORDER BY createdAt DESC")
    abstract fun observeCards(): Flow<List<CardWithDetails>>

    @Transaction
    @Query("SELECT * FROM card WHERE id = :id")
    abstract fun observeCard(id: String): Flow<CardWithDetails?>

    @Transaction
    @Query(
        "SELECT card.* FROM card JOIN card_capture ON card.id = card_capture.cardId " +
            "WHERE card_capture.captureId = :captureId ORDER BY card.createdAt DESC LIMIT 1",
    )
    abstract fun observeCardForCapture(captureId: String): Flow<CardWithDetails?>

    @Query("SELECT COUNT(*) FROM card_capture WHERE captureId = :captureId")
    abstract suspend fun cardCountForCapture(captureId: String): Int

    @Query("SELECT captureId FROM card_capture WHERE cardId = :cardId")
    abstract suspend fun captureIdsForCard(cardId: String): List<String>

    @Insert
    abstract suspend fun insertCard(card: CardEntity)

    @Insert
    abstract suspend fun insertCardCapture(link: CardCaptureEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertTagIgnore(tag: TagEntity): Long

    @Query("SELECT id FROM tag WHERE name = :name")
    abstract suspend fun tagId(name: String): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertCardTag(link: CardTagEntity)

    @Insert
    abstract suspend fun insertQuestions(questions: List<QuestionEntity>)

    @Query("DELETE FROM card_tag WHERE cardId = :cardId")
    abstract suspend fun clearCardTags(cardId: String)

    @Query("DELETE FROM question WHERE cardId = :cardId")
    abstract suspend fun clearQuestions(cardId: String)

    @Query("SELECT status FROM capture WHERE id = :id")
    abstract suspend fun captureStatus(id: String): CaptureStatus?

    /**
     * Creates the card for a capture in one transaction. Returns false, and writes nothing, when
     * the capture already has a card, so an existing card is never overwritten (R4.3).
     */
    @Transaction
    open suspend fun insertDraftAsCard(
        card: CardEntity,
        captureId: String,
        tags: List<String>,
        questions: List<String>,
        onlyWhileProcessing: Boolean = false,
    ): Boolean {
        if (cardCountForCapture(captureId) > 0) return false
        // A run that was stopped may still reach this point while it unwinds. No card for a stopped capture.
        if (onlyWhileProcessing && captureStatus(captureId) != CaptureStatus.PROCESSING) return false
        insertCard(card)
        insertCardCapture(CardCaptureEntity(card.id, captureId))
        replaceTags(card.id, tags)
        replaceQuestions(card.id, questions)
        reindexCard(card.id)
        return true
    }

    @Transaction
    open suspend fun replaceTags(cardId: String, tags: List<String>) {
        clearCardTags(cardId)
        for (name in tags) {
            insertTagIgnore(TagEntity(name = name))
            insertCardTag(CardTagEntity(cardId, tagId(name)))
        }
        reindexCard(cardId)
    }

    @Transaction
    open suspend fun replaceQuestions(cardId: String, questions: List<String>, resolvedTexts: Set<String> = emptySet()) {
        clearQuestions(cardId)
        insertQuestions(
            questions.mapIndexed { index, text ->
                QuestionEntity(java.util.UUID.randomUUID().toString(), cardId, text, text in resolvedTexts, position = index)
            },
        )
        reindexCard(cardId)
    }

    @Query("SELECT * FROM card WHERE id = :id")
    abstract suspend fun getCard(id: String): CardEntity?

    @Query("SELECT * FROM question WHERE cardId = :cardId ORDER BY position")
    abstract suspend fun questionsOf(cardId: String): List<QuestionEntity>

    /**
     * Applies a new draft to the card of [captureId] without touching what the user edited (see
     * [reconcileDraft]). Questions that were already resolved stay resolved when the new draft asks
     * the same thing. Returns false when the capture has no card.
     */
    @Transaction
    open suspend fun refreshFromDraft(captureId: String, draft: dev.pfongkye.ideas.ai.IdeaDraft, now: Long): Boolean {
        val cardId = cardIdForCapture(captureId) ?: return false
        val card = getCard(cardId) ?: return false
        val refresh = reconcileDraft(card, draft)
        updateCardFields(card.id, refresh.title, refresh.summary, refresh.bodyMd, card.userEditedFields, now)
        if (refresh.replaceTags) replaceTags(card.id, draft.tags)
        if (refresh.replaceQuestions) {
            val resolved = questionsOf(card.id).filter { it.resolved }.map { it.text }.toSet()
            replaceQuestions(card.id, draft.openQuestions, resolved)
        }
        return true
    }

    @Query("SELECT cardId FROM card_capture WHERE captureId = :captureId LIMIT 1")
    abstract suspend fun cardIdForCapture(captureId: String): String?

    @Transaction
    open suspend fun updateCardFields(
        id: String,
        title: String,
        summary: String,
        bodyMd: String,
        userEditedFields: String,
        now: Long,
    ) {
        writeCardFields(id, title, summary, bodyMd, userEditedFields, now)
        reindexCard(id)
    }

    @Query(
        "UPDATE card SET title = :title, summary = :summary, bodyMd = :bodyMd, " +
            "userEditedFields = :userEditedFields, updatedAt = :now WHERE id = :id",
    )
    protected abstract suspend fun writeCardFields(
        id: String,
        title: String,
        summary: String,
        bodyMd: String,
        userEditedFields: String,
        now: Long,
    )

    @Query("UPDATE card SET userEditedFields = :userEditedFields, updatedAt = :now WHERE id = :id")
    abstract suspend fun updateEditedFields(id: String, userEditedFields: String, now: Long)

    @Query("SELECT userEditedFields FROM card WHERE id = :id")
    abstract suspend fun editedFields(id: String): String?

    @Query("UPDATE question SET resolved = :resolved WHERE id = :id")
    abstract suspend fun setQuestionResolved(id: String, resolved: Boolean)

    @Query("UPDATE card SET status = :status, updatedAt = :now WHERE id = :id")
    abstract suspend fun setStatus(id: String, status: CardStatus, now: Long)

    @Transaction
    open suspend fun deleteCard(id: String) {
        deleteCardRow(id)
        removeFromIndex(id)
    }

    @Query("DELETE FROM card WHERE id = :id")
    protected abstract suspend fun deleteCardRow(id: String)

    @Query("SELECT * FROM extraction WHERE captureId = :captureId AND kind = :kind LIMIT 1")
    abstract suspend fun getExtraction(captureId: String, kind: ExtractionKind): ExtractionEntity?

    @Query("SELECT * FROM extraction WHERE captureId = :captureId ORDER BY createdAt, id")
    abstract suspend fun getExtractions(captureId: String): List<ExtractionEntity>

    @Transaction
    open suspend fun deleteExtractionsOfKinds(mediaId: String, kinds: List<ExtractionKind>) {
        deleteExtractionRows(mediaId, kinds)
        reindexCardsOfMedia(mediaId)
    }

    @Query("DELETE FROM extraction WHERE mediaId = :mediaId AND kind IN (:kinds)")
    protected abstract suspend fun deleteExtractionRows(mediaId: String, kinds: List<ExtractionKind>)

    @Transaction
    open suspend fun upsertExtraction(extraction: ExtractionEntity) {
        writeExtraction(extraction)
        reindexCardsOfCapture(extraction.captureId)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun writeExtraction(extraction: ExtractionEntity)

    /** Stores a reading of an image in one transaction: a crash cannot leave the text without its diagram, or the old reading beside the new one. */
    @Transaction
    open suspend fun replaceImageReading(
        mediaId: String,
        extractions: List<ExtractionEntity>,
        dropped: List<ExtractionKind>,
    ) {
        extractions.forEach { upsertExtraction(it) }
        deleteExtractionsOfKinds(mediaId, dropped)
    }
}
