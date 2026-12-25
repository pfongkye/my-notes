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

    // Checklist tasks, card kind and event dates.

    @Query("SELECT * FROM card_task WHERE cardId = :cardId ORDER BY position, createdAt, id")
    abstract suspend fun tasksOf(cardId: String): List<CardTaskEntity>

    @Query("SELECT * FROM card_task WHERE id = :id")
    abstract suspend fun getTask(id: String): CardTaskEntity?

    @Insert
    abstract suspend fun insertTask(task: CardTaskEntity)

    @Insert
    abstract suspend fun insertTasks(tasks: List<CardTaskEntity>)

    @Query("UPDATE card_task SET text = :text WHERE id = :id")
    abstract suspend fun setTaskText(id: String, text: String)

    @Query("UPDATE card_task SET done = :done WHERE id = :id")
    abstract suspend fun setTaskDone(id: String, done: Boolean)

    @Query("UPDATE card_task SET dueAt = :dueAt, dueHasTime = :hasTime WHERE id = :id")
    abstract suspend fun setTaskDue(id: String, dueAt: Long?, hasTime: Boolean)

    @Query("UPDATE card_task SET position = :position WHERE id = :id")
    abstract suspend fun setTaskPosition(id: String, position: Int)

    @Query("DELETE FROM card_task WHERE id = :id")
    abstract suspend fun deleteTaskRow(id: String)

    @Query("UPDATE card_task SET cardId = :to, position = position + :offset WHERE cardId = :from")
    protected abstract suspend fun moveTasks(from: String, to: String, offset: Int)

    @Query("UPDATE card_task SET cardId = :cardId, position = :position WHERE id = :id")
    protected abstract suspend fun restoreTask(id: String, cardId: String, position: Int)

    @Query("UPDATE card SET kind = :kind, updatedAt = :now WHERE id = :id")
    abstract suspend fun setKind(id: String, kind: CardKind, now: Long)

    @Query(
        "UPDATE card SET eventStartAt = :start, eventEndAt = :end, eventAllDay = :allDay, updatedAt = :now WHERE id = :id",
    )
    abstract suspend fun setEvent(id: String, start: Long?, end: Long?, allDay: Boolean, now: Long)

    /**
     * Open tasks with a due date up to [until] (overdue ones included) whose card is not archived, soonest first.
     * Done tasks and tasks of archived cards are left out.
     */
    @Query(
        "SELECT t.* FROM card_task t JOIN card c ON c.id = t.cardId WHERE t.done = 0 AND t.dueAt IS NOT NULL " +
            "AND t.dueAt <= :until AND c.status != 'ARCHIVED' ORDER BY t.dueAt, t.position",
    )
    abstract fun observeDueSoon(until: Long): Flow<List<CardTaskEntity>>

    /** Open tasks with a due date of cards that are KEPT: the ones a reminder is scheduled for. */
    @Query(
        "SELECT t.* FROM card_task t JOIN card c ON c.id = t.cardId WHERE t.done = 0 AND t.dueAt IS NOT NULL " +
            "AND c.status = 'KEPT' ORDER BY t.dueAt",
    )
    abstract suspend fun remindableTasks(): List<CardTaskEntity>

    @Query("SELECT requestedKind FROM capture WHERE id = :id")
    abstract suspend fun requestedKind(id: String): CardKind?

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
        tasks: List<CardTaskEntity> = emptyList(),
    ): Boolean {
        if (cardCountForCapture(captureId) > 0) return false
        // A run that was stopped may still reach this point while it unwinds. No card for a stopped capture.
        if (onlyWhileProcessing && captureStatus(captureId) != CaptureStatus.PROCESSING) return false
        insertCard(card)
        insertCardCapture(CardCaptureEntity(card.id, captureId))
        replaceTags(card.id, tags)
        replaceQuestions(card.id, questions)
        if (tasks.isNotEmpty()) insertTasks(tasks)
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
        // The link table has no foreign key on its "to" side (see LinkEntity), so the links are removed here.
        deleteLinksOf(id)
        deleteCardRow(id)
        removeFromIndex(id)
    }

    // Links, vectors and captures, for merge, split and the related ideas.

    @Query(
        "SELECT card_capture.captureId FROM card_capture JOIN capture ON capture.id = card_capture.captureId " +
            "WHERE card_capture.cardId = :cardId ORDER BY capture.createdAt, capture.id",
    )
    abstract fun observeCaptureIds(cardId: String): Flow<List<String>>

    @Query("SELECT tagId FROM card_tag WHERE cardId = :cardId ORDER BY tagId")
    abstract suspend fun tagIdsOf(cardId: String): List<Long>

    @Query("SELECT * FROM embedding WHERE card_id = :cardId")
    abstract suspend fun embeddingOf(cardId: String): EmbeddingEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun putEmbedding(row: EmbeddingEntity)

    @Query("DELETE FROM embedding WHERE card_id = :cardId")
    abstract suspend fun deleteEmbedding(cardId: String)

    @Query("SELECT * FROM link WHERE from_card_id = :cardId OR to_card_id = :cardId ORDER BY id")
    abstract suspend fun linksOfCard(cardId: String): List<LinkEntity>

    /** The RELATED link of a pair, whichever card is the "from" side. */
    @Query(
        "SELECT * FROM link WHERE kind = 'RELATED' AND ((from_card_id = :a AND to_card_id = :b) OR (from_card_id = :b AND to_card_id = :a)) LIMIT 1",
    )
    abstract suspend fun relatedLink(a: String, b: String): LinkEntity?

    /** The RELATED links of a card that are in [state], with the id of the card on the other side. */
    @Query(
        "SELECT CASE WHEN from_card_id = :cardId THEN to_card_id ELSE from_card_id END FROM link " +
            "WHERE kind = 'RELATED' AND state = :state AND (from_card_id = :cardId OR to_card_id = :cardId) ORDER BY id",
    )
    abstract suspend fun relatedCardIds(cardId: String, state: LinkState): List<String>

    /** The ids of archived or completed cards (see [CardVisibility]). */
    @Query("SELECT card.id FROM card WHERE card.status = 'ARCHIVED' OR ${CardVisibility.COMPLETED_SQL}")
    abstract suspend fun hiddenCardIds(): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertLink(link: LinkEntity): Long

    @Query("UPDATE link SET state = :state WHERE id = :id")
    abstract suspend fun setLinkState(id: Long, state: LinkState)

    @Query("DELETE FROM link WHERE id IN (:ids)")
    protected abstract suspend fun deleteLinks(ids: List<Long>)

    @Query("DELETE FROM link WHERE from_card_id = :cardId OR to_card_id = :cardId")
    protected abstract suspend fun deleteLinksOf(cardId: String)

    @Query("UPDATE OR IGNORE card_capture SET cardId = :to WHERE cardId = :from")
    protected abstract suspend fun moveCaptures(from: String, to: String)

    @Query("DELETE FROM card_capture WHERE cardId = :cardId AND captureId = :captureId")
    protected abstract suspend fun deleteCardCapture(cardId: String, captureId: String)

    @Query("UPDATE capture SET status = 'QUEUED', error = NULL, updatedAt = :now WHERE id = :id")
    protected abstract suspend fun queueCapture(id: String, now: Long)

    /** Reads a card as a merge sees it, or null when it does not exist. */
    open suspend fun mergeSide(cardId: String): MergeSide? {
        val card = getCard(cardId) ?: return null
        return MergeSide(card, indexTags(cardId), questionsOf(cardId), captureIdsForCard(cardId).sorted(), tasksOf(cardId))
    }

    /**
     * Merges [plan.absorbedId] into [plan.keptId] in one transaction: the other card's captures, tags and questions
     * move to the kept card, the body is written, a MERGED_FROM link is recorded, the absorbed card is removed, and
     * the search index and vectors follow. The plan is worked out again from what is stored now; if the cards changed
     * since [plan] was shown, nothing is written and null is returned. Returns what [undoMerge] needs otherwise.
     */
    @Transaction
    open suspend fun applyMerge(plan: MergePlan, now: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): MergeSnapshot? {
        if (plan.keptId == plan.absorbedId) return null
        val kept = mergeSide(plan.keptId) ?: return null
        val absorbed = mergeSide(plan.absorbedId) ?: return null
        if (CardMerge.plan(kept, absorbed, zone) != plan) return null

        val keptEmbedding = embeddingOf(kept.card.id)
        val absorbedEmbedding = embeddingOf(absorbed.card.id)
        val absorbedLinks = linksOfCard(absorbed.card.id)
        val keptTagIds = tagIdsOf(kept.card.id)
        val absorbedTagIds = tagIdsOf(absorbed.card.id)

        writeCardFields(kept.card.id, plan.title, plan.summary, plan.bodyMd, plan.userEditedFields, now)
        clearCardTags(kept.card.id)
        for (name in plan.tags) {
            insertTagIgnore(TagEntity(name = name))
            insertCardTag(CardTagEntity(kept.card.id, tagId(name)))
        }
        clearQuestions(kept.card.id)
        insertQuestions(
            plan.questions.mapIndexed { index, q ->
                QuestionEntity(java.util.UUID.randomUUID().toString(), kept.card.id, q.text, q.resolved, index)
            },
        )
        moveCaptures(absorbed.card.id, kept.card.id)
        // The checklist of the absorbed card follows, after the kept card's own items. The kept card's kind wins.
        moveTasks(absorbed.card.id, kept.card.id, (kept.tasks.maxOfOrNull { it.position } ?: -1) + 1)
        val k0 = kept.card
        val a0 = absorbed.card
        if (k0.eventStartAt == null && a0.eventStartAt != null) {
            setEvent(k0.id, a0.eventStartAt, a0.eventEndAt, a0.eventAllDay, now)
        }

        // Links of the absorbed card go to the kept card, so an accepted link, or a dismissed pair, is not lost.
        val created = ArrayList<Long>()
        for (link in absorbedLinks) {
            val fromAbsorbed = link.fromCardId == absorbed.card.id
            val other = if (fromAbsorbed) link.toCardId else link.fromCardId
            if (link.kind == LinkKind.RELATED) {
                if (other == kept.card.id || relatedLink(kept.card.id, other) != null) continue
                val moved = if (fromAbsorbed) link.copy(id = 0, fromCardId = kept.card.id) else link.copy(id = 0, toCardId = kept.card.id)
                insertLink(moved).takeIf { it > 0 }?.let { created += it }
            } else if (fromAbsorbed) {
                insertLink(link.copy(id = 0, fromCardId = kept.card.id)).takeIf { it > 0 }?.let { created += it }
            }
        }
        deleteCard(absorbed.card.id)
        insertLink(LinkEntity(fromCardId = kept.card.id, toCardId = absorbed.card.id, kind = LinkKind.MERGED_FROM, state = LinkState.ACCEPTED))
            .takeIf { it > 0 }?.let { created += it }

        // The vector of the kept card no longer matches its text. Until it is embedded again it is the mean of both.
        deleteEmbedding(kept.card.id)
        mergedVector(keptEmbedding, absorbedEmbedding)?.let {
            putEmbedding(EmbeddingEntity(kept.card.id, keptEmbedding!!.modelId, keptEmbedding.dim, it, MERGED_VECTOR_HASH, now))
        }
        reindexCard(kept.card.id)
        return MergeSnapshot(
            plan = plan,
            kept = kept.card,
            absorbed = absorbed.card,
            keptTagIds = keptTagIds,
            absorbedTagIds = absorbedTagIds,
            keptQuestions = kept.questions,
            absorbedQuestions = absorbed.questions,
            keptCaptureIds = kept.captureIds,
            absorbedCaptureIds = absorbed.captureIds,
            keptEmbedding = keptEmbedding,
            absorbedEmbedding = absorbedEmbedding,
            absorbedLinks = absorbedLinks,
            createdLinkIds = created,
            mergedUpdatedAt = now,
            absorbedTasks = absorbed.tasks,
        )
    }

    /**
     * Puts both cards back as [applyMerge] found them, in one transaction. Returns false and changes nothing when the
     * kept card was edited since the merge (its `updatedAt` moved), so an undo never discards a later edit.
     */
    @Transaction
    open suspend fun undoMerge(snapshot: MergeSnapshot): Boolean {
        val keptId = snapshot.kept.id
        val absorbedId = snapshot.absorbed.id
        val current = getCard(keptId) ?: return false
        if (current.updatedAt != snapshot.mergedUpdatedAt || getCard(absorbedId) != null) return false

        val k = snapshot.kept
        writeCardFields(keptId, k.title, k.summary, k.bodyMd, k.userEditedFields, k.updatedAt)
        setEvent(keptId, k.eventStartAt, k.eventEndAt, k.eventAllDay, k.updatedAt)
        insertCard(snapshot.absorbed)
        snapshot.absorbedTasks.forEach { restoreTask(it.id, absorbedId, it.position) }
        for ((id, tagIds) in listOf(keptId to snapshot.keptTagIds, absorbedId to snapshot.absorbedTagIds)) {
            clearCardTags(id)
            tagIds.forEach { insertCardTag(CardTagEntity(id, it)) }
        }
        clearQuestions(keptId)
        insertQuestions(snapshot.keptQuestions + snapshot.absorbedQuestions)
        val moved = snapshot.plan.movedCaptureIds.toSet()
        for (captureId in snapshot.absorbedCaptureIds) {
            // A capture both cards had was never moved: the kept card keeps its own link to it.
            if (captureId in moved) deleteCardCapture(keptId, captureId)
            if (captureStatus(captureId) != null) insertCardCapture(CardCaptureEntity(absorbedId, captureId))
        }
        deleteLinks(snapshot.createdLinkIds)
        for (link in snapshot.absorbedLinks) {
            val other = if (link.fromCardId == absorbedId) link.toCardId else link.fromCardId
            val fromExists = link.fromCardId == absorbedId || getCard(link.fromCardId) != null
            val toExists = link.kind == LinkKind.MERGED_FROM || link.toCardId == absorbedId || getCard(other) != null
            if (fromExists && toExists) insertLink(link)
        }
        deleteEmbedding(keptId)
        snapshot.keptEmbedding?.let { putEmbedding(it) }
        snapshot.absorbedEmbedding?.let { putEmbedding(it) }
        reindexCard(keptId)
        reindexCard(absorbedId)
        return true
    }

    /**
     * Detaches one capture from a card made from several, in one transaction, and queues it so the normal pipeline
     * makes a card of its own from it. The readings of the capture are kept, so only the structuring step runs again.
     * The card keeps everything else, including text already written from the detached capture. Returns false and
     * changes nothing when the capture cannot be detached (see [CardMerge.checkSplit]).
     */
    @Transaction
    open suspend fun detachCapture(cardId: String, captureId: String, now: Long): Boolean {
        if (CardMerge.checkSplit(captureIdsForCard(cardId), captureId) != SplitCheck.OK) return false
        deleteCardCapture(cardId, captureId)
        queueCapture(captureId, now)
        // The text of the card lost that capture's readings, so its vector is stale. It is made again with the next run.
        deleteEmbedding(cardId)
        reindexCard(cardId)
        return true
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
