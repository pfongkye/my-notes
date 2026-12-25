package dev.pfongkye.ideas.data

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import dev.pfongkye.ideas.tasks.NoReminderScheduler
import dev.pfongkye.ideas.tasks.ReminderScheduler
import dev.pfongkye.ideas.tasks.sync

/** The card names used in [CardEntity.userEditedFields]. */
object CardField {
    const val TITLE = "title"
    const val SUMMARY = "summary"
    const val BODY = "body"
    const val TAGS = "tags"
    const val QUESTIONS = "questions"
    const val TASKS = "tasks"
    const val KIND = "kind"
    const val EVENT = "event"
}

/** A card shown in the related ideas of another card. [score] is the cosine similarity, 0 for a card linked by the user. */
data class RelatedCard(val cardId: String, val title: String, val summary: String, val score: Float)

/** The related ideas of a card: suggestions (not linked, not dismissed) and the cards the user linked. */
data class RelatedState(val suggestions: List<RelatedCard>, val linked: List<RelatedCard>) {
    /** Number shown in the "N idées liées" badge. */
    val count: Int get() = suggestions.size + linked.size
}

/** Length of the "due soon" window of the library filter and the reminders. */
const val DUE_SOON_WINDOW_MS = 7L * 24 * 60 * 60 * 1000

/** What the library and detail screens read and change. */
class CardRepository(
    private val database: IdeasDatabase,
    private val dao: CardDao,
    /** Runs the pipeline of a capture. Needed only by [split]. */
    private val queue: dev.pfongkye.ideas.ai.pipeline.ProcessingQueue? = null,
    /** The id of the embedding model in use, or null when none is chosen. Related ideas need it and nothing else. */
    private val modelId: () -> String? = { null },
    private val zone: () -> java.time.ZoneId = { java.time.ZoneId.systemDefault() },
    /** Sets and removes the reminders of tasks. Every change of a task, a status or a card goes through it. */
    private val reminders: ReminderScheduler = NoReminderScheduler,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    fun observeCards(): Flow<List<CardWithDetails>> = dao.observeCards()

    fun observeCard(id: String): Flow<CardWithDetails?> = dao.observeCard(id)

    fun observeCaptureIds(cardId: String): Flow<List<String>> = dao.observeCaptureIds(cardId)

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

    // Checklist, kind and event date. Every edit marks the field as edited, so a re-read never overwrites it.

    /** Adds an item at the end of the checklist. Blank text is refused (null). */
    suspend fun addTask(cardId: String, text: String, now: Long = System.currentTimeMillis()): CardTaskEntity? {
        val clean = text.trim()
        if (clean.isEmpty()) return null
        return database.withTransaction {
            if (dao.getCard(cardId) == null) return@withTransaction null
            val next = (dao.tasksOf(cardId).maxOfOrNull { it.position } ?: -1) + 1
            val task = CardTaskEntity(
                id = java.util.UUID.randomUUID().toString(), cardId = cardId, text = clean, done = false,
                dueAt = null, dueHasTime = false, position = next, createdAt = now,
            )
            dao.insertTask(task)
            afterTaskChange(cardId)
            task
        }
    }

    /** Changes the text of an item. Blank text is refused: false. */
    suspend fun editTaskText(taskId: String, text: String): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        return changeTask(taskId) { dao.setTaskText(taskId, clean) }
    }

    suspend fun setTaskDone(taskId: String, done: Boolean): Boolean = changeTask(taskId) { dao.setTaskDone(taskId, done) }

    /** Sets or, with a null [dueAt], removes the due date. [hasTime] false means the day only. */
    suspend fun setTaskDue(taskId: String, dueAt: Long?, hasTime: Boolean): Boolean =
        changeTask(taskId) { dao.setTaskDue(taskId, dueAt, dueAt != null && hasTime) }

    suspend fun deleteTask(taskId: String): Boolean {
        val deleted = database.withTransaction {
            val task = dao.getTask(taskId) ?: return@withTransaction false
            dao.deleteTaskRow(taskId)
            renumber(task.cardId)
            afterTaskChange(task.cardId)
            true
        }
        if (deleted) reminders.cancel(taskId, dismissNotification = true)
        return deleted
    }

    /** Moves an item up (delta -1) or down (+1). At either end it does nothing. Positions stay 0..n-1. */
    suspend fun moveTask(taskId: String, delta: Int): Boolean = database.withTransaction {
        val task = dao.getTask(taskId) ?: return@withTransaction false
        val tasks = dao.tasksOf(task.cardId).toMutableList()
        val from = tasks.indexOfFirst { it.id == taskId }
        val to = from + delta
        if (to !in tasks.indices) return@withTransaction false
        tasks.add(to, tasks.removeAt(from))
        tasks.forEachIndexed { index, t -> if (t.position != index) dao.setTaskPosition(t.id, index) }
        afterTaskChange(task.cardId)
        true
    }

    suspend fun setKind(cardId: String, kind: CardKind) = database.withTransaction {
        dao.setKind(cardId, kind, System.currentTimeMillis())
        markEdited(cardId, CardField.KIND)
    }

    /** Sets the event dates of a card, or clears them with a null [start]. The end is dropped when it is not after the start. */
    suspend fun setEvent(cardId: String, start: Long?, end: Long?, allDay: Boolean) = database.withTransaction {
        val cleanEnd = if (start == null || end == null || end <= start) null else end
        dao.setEvent(cardId, start, cleanEnd, start != null && allDay, System.currentTimeMillis())
        markEdited(cardId, CardField.EVENT)
    }

    /** Ids of the cards that have an open task due within [windowMs] of [now], overdue included, archived cards left out. */
    fun observeDueSoonCardIds(now: Long, windowMs: Long = DUE_SOON_WINDOW_MS): Flow<Set<String>> =
        dao.observeDueSoon(now + windowMs).map { tasks -> tasks.map { it.cardId }.toSet() }

    fun observeDueSoonTasks(now: Long, windowMs: Long = DUE_SOON_WINDOW_MS): Flow<List<CardTaskEntity>> =
        dao.observeDueSoon(now + windowMs)

    private suspend fun changeTask(taskId: String, change: suspend () -> Unit): Boolean {
        val changed = database.withTransaction {
            val task = dao.getTask(taskId) ?: return@withTransaction false
            change()
            afterTaskChange(task.cardId)
            true
        }
        // Only this task changed (text, done, due): the other reminders of the card are still right.
        if (changed) syncTask(taskId)
        return changed
    }

    /** Plans again the reminder of one task, or removes it when the task is gone. */
    private suspend fun syncTask(taskId: String) {
        val task = dao.getTask(taskId)
        if (task == null) reminders.cancel(taskId, dismissNotification = true) else reminders.sync(task, dao.getCard(task.cardId)?.status, clock(), zone())
    }

    /** Plans again the reminders of every task of the card, after its status changed or tasks moved to it. */
    private suspend fun syncCard(cardId: String) {
        val status = dao.getCard(cardId)?.status
        val now = clock()
        val zone = zone()
        dao.tasksOf(cardId).forEach { reminders.sync(it, status, now, zone) }
    }

    private suspend fun afterTaskChange(cardId: String) {
        dao.reindexCard(cardId)
        markEdited(cardId, CardField.TASKS)
    }

    private suspend fun renumber(cardId: String) {
        dao.tasksOf(cardId).forEachIndexed { index, t -> if (t.position != index) dao.setTaskPosition(t.id, index) }
    }

    suspend fun setStatus(cardId: String, status: CardStatus) {
        dao.setStatus(cardId, status, System.currentTimeMillis())
        syncCard(cardId)
    }

    suspend fun delete(cardId: String) {
        val taskIds = dao.tasksOf(cardId).map { it.id }
        dao.deleteCard(cardId)
        taskIds.forEach { reminders.cancel(it, dismissNotification = true) }
    }

    private suspend fun markEdited(cardId: String, field: String) {
        val edited = editedSet(dao.editedFields(cardId)) + field
        dao.updateEditedFields(cardId, edited.joinToString(","), System.currentTimeMillis())
    }

    private fun editedSet(value: String?): Set<String> =
        value.orEmpty().split(',').filter { it.isNotBlank() }.toSet()

    // Related ideas (R6), merge and split (R4.4)

    /**
     * Up to [SemanticTuning.MAX_RELATED] cards close in meaning to [cardId], and the cards the user linked. Reads the
     * stored vectors only: nothing is sent anywhere. Empty suggestions when no model is chosen or the card has no
     * vector yet. A card with an accepted or dismissed link is not suggested.
     */
    suspend fun related(cardId: String): RelatedState {
        val linked = dao.relatedCardIds(cardId, LinkState.ACCEPTED).distinct().mapNotNull { relatedCard(it, 0f) }
        val model = modelId() ?: return RelatedState(emptyList(), linked)
        val vectors = database.embeddingDao().vectors(model)
        val own = vectors.firstOrNull { it.cardId == cardId } ?: return RelatedState(emptyList(), linked)
        // Suggestions skip archived and completed cards (clutter), before the best are picked. Linked cards are listed whatever their state.
        val excluded = (dao.relatedCardIds(cardId, LinkState.ACCEPTED) + dao.relatedCardIds(cardId, LinkState.DISMISSED)).toSet() + dao.hiddenCardIds()
        val near = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            RelatedIdeas.suggest(dev.pfongkye.ideas.embedding.VectorCodec.decode(own.vector), vectors.asSequence(), cardId, excluded)
        }
        return RelatedState(near.mapNotNull { relatedCard(it.cardId, it.score) }, linked)
    }

    private suspend fun relatedCard(id: String, score: Float): RelatedCard? =
        dao.getCard(id)?.let { RelatedCard(it.id, it.title, it.summary, score) }

    /**
     * Applies [action] to the RELATED link of the pair, following [LinkRules]. Returns the new state, or null when the
     * action is not allowed (a dismissed pair cannot be linked) or a card is missing.
     */
    suspend fun setLink(cardId: String, otherId: String, action: LinkAction): LinkState? = database.withTransaction {
        if (cardId == otherId || dao.getCard(cardId) == null || dao.getCard(otherId) == null) return@withTransaction null
        val existing = dao.relatedLink(cardId, otherId)
        val next = LinkRules.next(existing?.state, action) ?: return@withTransaction null
        if (existing == null) {
            dao.insertLink(LinkEntity(fromCardId = cardId, toCardId = otherId, kind = LinkKind.RELATED, state = next))
        } else if (existing.state != next) {
            dao.setLinkState(existing.id, next)
        }
        next
    }

    /** What merging [absorbedId] into [keptId] would do, for the confirmation. Null when a card is missing. */
    suspend fun previewMerge(keptId: String, absorbedId: String): MergePlan? {
        if (keptId == absorbedId) return null
        val kept = dao.mergeSide(keptId) ?: return null
        val absorbed = dao.mergeSide(absorbedId) ?: return null
        return CardMerge.plan(kept, absorbed, zone())
    }

    /** Writes the merge shown by [plan]. Null when the cards changed since, so the caller shows the preview again. */
    suspend fun merge(plan: MergePlan): MergeSnapshot? {
        val snapshot = dao.applyMerge(plan, System.currentTimeMillis(), zone()) ?: return null
        // The tasks of the absorbed card now belong to the kept card, whose status decides.
        syncCard(plan.keptId)
        return snapshot
    }

    /** Restores both cards. False when the kept card was edited since the merge. */
    suspend fun undoMerge(snapshot: MergeSnapshot): Boolean {
        val undone = dao.undoMerge(snapshot)
        if (undone) {
            syncCard(snapshot.plan.keptId)
            syncCard(snapshot.plan.absorbedId)
        }
        return undone
    }

    /**
     * Detaches [captureId] from the card and runs the normal pipeline on it, which makes a new card with the current
     * mode, privacy and retry settings. False when the capture cannot be detached.
     */
    suspend fun split(cardId: String, captureId: String): Boolean {
        if (!dao.detachCapture(cardId, captureId, System.currentTimeMillis())) return false
        queue?.retry(captureId)
        return true
    }
}
