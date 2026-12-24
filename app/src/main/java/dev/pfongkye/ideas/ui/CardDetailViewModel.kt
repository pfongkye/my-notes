package dev.pfongkye.ideas.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.data.CaptureStatus
import dev.pfongkye.ideas.data.CardEntity
import dev.pfongkye.ideas.data.CardField
import dev.pfongkye.ideas.data.CardKind
import dev.pfongkye.ideas.data.CardStatus
import dev.pfongkye.ideas.data.CardTaskEntity
import dev.pfongkye.ideas.data.CardWithDetails
import dev.pfongkye.ideas.data.CaptureType
import dev.pfongkye.ideas.data.LinkAction
import dev.pfongkye.ideas.data.MergePlan
import dev.pfongkye.ideas.data.MergeSnapshot
import dev.pfongkye.ideas.data.RelatedState
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.data.ExtractionKind
import dev.pfongkye.ideas.data.MediaKind
import dev.pfongkye.ideas.draw.DrawingFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

data class CardDetail(
    val card: CardEntity,
    val tags: List<String>,
    val questions: List<String>,
    val edited: Set<String>,
    /** Checklist items, in the order the user set. */
    val tasks: List<CardTaskEntity> = emptyList(),
) {
    fun toForm() = CardEditForm(
        title = card.title,
        summary = card.summary,
        body = card.bodyMd,
        tags = tagsToText(tags),
        questions = questionsToText(questions),
    )
}

/** The source recording of a card: when it was made and where the audio is, if it still exists. */
data class CardSource(
    val captureId: String,
    val createdAt: Long,
    val durationMs: Long?,
    val audioFile: File?,
    /** Source images that still exist on disk, oldest first. */
    val images: List<File> = emptyList(),
    val pdfCount: Int = 0,
    /** Stored id of each image that was drawn in the app and can be edited, by file path. */
    val drawings: Map<String, String> = emptyMap(),
    /** Whether an image, drawing or PDF is attached, so it can be read again. */
    val hasVisualMedia: Boolean = false,
    val status: CaptureStatus = CaptureStatus.DONE,
    val error: String? = null,
)

/** One capture a card was made from, for the "Séparer" list. */
data class SourceCapture(val captureId: String, val createdAt: Long, val type: CaptureType, val status: CaptureStatus)

/** Text read from images and PDFs (R3.4): the OCR text per file and Mermaid code of diagrams. */
data class CardExtras(
    val ocr: List<String> = emptyList(),
    val diagrams: List<String> = emptyList(),
    /** An on-device diagram was attempted for an image and none could be built. */
    val diagramFailed: Boolean = false,
)

class CardDetailViewModel(application: Application, private val cardId: String) : AndroidViewModel(application) {
    private val container = (application as IdeasApp).container
    private val audioPlayer = AudioPlayer()

    val playingId: StateFlow<String?> = audioPlayer.playingId

    /** Null while loading or after the card was deleted. */
    val card: StateFlow<CardDetail?> = container.cards.observeCard(cardId)
        .map { it?.toDetail() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _transcript = MutableStateFlow<String?>(null)
    val transcript: StateFlow<String?> = _transcript.asStateFlow()

    private val _source = MutableStateFlow<CardSource?>(null)
    val source: StateFlow<CardSource?> = _source.asStateFlow()

    private val _extras = MutableStateFlow(CardExtras())
    val extras: StateFlow<CardExtras> = _extras.asStateFlow()

    init {
        viewModelScope.launch {
            // Merge and split change the captures of the card, so the source follows them.
            container.cards.observeCaptureIds(cardId).map { it.firstOrNull() }.distinctUntilChanged().collectLatest { captureId ->
                if (captureId == null) {
                    _source.value = null
                    _transcript.value = null
                    return@collectLatest
                }
                observeSource(captureId)
            }
        }
    }

    private suspend fun observeSource(captureId: String) {
        run {
            _transcript.value = container.cards.transcript(captureId)?.text
            container.captures.observeCaptures()
                .map { list -> list.firstOrNull { it.capture.id == captureId } }
                .distinctUntilChanged()
                .collect { found ->
                    // Readings change only when processing ends, so they are loaded again then. A failed
                    // capture may still hold readings saved before the failure.
                    if (found == null || found.capture.status !in IN_PROGRESS) loadExtras(captureId)
                    _source.value = found?.let {
                        val audio = it.media.firstOrNull { m -> m.kind == MediaKind.AUDIO }
                        CardSource(
                            captureId = captureId,
                            createdAt = it.capture.createdAt,
                            durationMs = audio?.durationMs,
                            audioFile = audio?.let { m -> container.captures.mediaFile(m) }?.takeIf { f -> f.exists() },
                            images = it.media.filter { m -> m.kind == MediaKind.IMAGE }
                                .map { m -> container.captures.mediaFile(m) }.filter { f -> f.exists() },
                            pdfCount = it.media.count { m -> m.kind == MediaKind.PDF },
                            drawings = it.media.filter { m -> m.kind == MediaKind.IMAGE }
                                .map { m -> container.captures.mediaFile(m) to m.id }
                                .filter { (file, _) -> file.exists() && DrawingFiles.strokesOf(file) != null }
                                .associate { (file, id) -> file.path to id },
                            hasVisualMedia = it.media.any { m -> m.kind == MediaKind.IMAGE || m.kind == MediaKind.PDF },
                            status = it.capture.status,
                            error = it.capture.error,
                        )
                    }
                }
        }
    }

    /** The captures the card was made from, oldest first. More than one after a merge. */
    val captures: StateFlow<List<SourceCapture>> = combine(
        container.cards.observeCaptureIds(cardId),
        container.captures.observeCaptures(),
    ) { ids, all ->
        ids.mapNotNull { id -> all.firstOrNull { it.capture.id == id }?.capture }
            .map { SourceCapture(it.id, it.createdAt, it.type, it.status) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val relatedRefresh = MutableStateFlow(0)

    /** Related ideas, from the stored vectors. Computed again when the card changes or a link is set. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val related: StateFlow<RelatedState> = combine(
        container.cards.observeCard(cardId).map { it?.card?.updatedAt }.distinctUntilChanged(),
        relatedRefresh,
    ) { _, _ -> Unit }
        .mapLatest { container.cards.related(cardId) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RelatedState(emptyList(), emptyList()))

    private val _mergePreview = MutableStateFlow<MergePlan?>(null)

    /** The merge waiting for the user's confirmation. */
    val mergePreview: StateFlow<MergePlan?> = _mergePreview.asStateFlow()

    private val _undoableMerge = MutableStateFlow<MergeSnapshot?>(null)

    /** The merge that can still be undone. It is dropped when the undo window ends. */
    val undoableMerge: StateFlow<MergeSnapshot?> = _undoableMerge.asStateFlow()

    private val _message = MutableStateFlow<Int?>(null)

    /** A short notice (string resource) to show once, then clear with [messageShown]. */
    val message: StateFlow<Int?> = _message.asStateFlow()

    fun messageShown() {
        _message.value = null
    }

    /** "Lier" or "Ignorer" on a suggestion, or "Délier" on a linked card. */
    fun setLink(otherId: String, action: LinkAction) {
        viewModelScope.launch {
            container.cards.setLink(cardId, otherId, action)
            relatedRefresh.value++
        }
    }

    /** Works out what merging [otherId] into this card does and asks for confirmation. */
    fun requestMerge(otherId: String) {
        viewModelScope.launch { _mergePreview.value = container.cards.previewMerge(cardId, otherId) }
    }

    fun cancelMerge() {
        _mergePreview.value = null
    }

    fun confirmMerge() {
        val plan = _mergePreview.value ?: return
        _mergePreview.value = null
        viewModelScope.launch {
            val snapshot = container.cards.merge(plan)
            if (snapshot == null) _message.value = R.string.merge_changed else _undoableMerge.value = snapshot
            relatedRefresh.value++
        }
    }

    fun undoMerge() {
        val snapshot = _undoableMerge.value ?: return
        _undoableMerge.value = null
        viewModelScope.launch {
            _message.value = if (container.cards.undoMerge(snapshot)) R.string.merge_undone else R.string.merge_undo_failed
            relatedRefresh.value++
        }
    }

    /** The undo window ended: the snapshot is dropped and the merge is final. */
    fun mergeWindowEnded(snapshot: MergeSnapshot) {
        if (_undoableMerge.value === snapshot) _undoableMerge.value = null
    }

    /** "Séparer": detaches [captureId] into a card of its own, made by the normal pipeline. */
    fun split(captureId: String) {
        viewModelScope.launch {
            _message.value = if (container.cards.split(cardId, captureId)) R.string.split_started else R.string.split_failed
            relatedRefresh.value++
        }
    }

    private suspend fun loadExtras(captureId: String) {
        _extras.value = extrasOf(container.cards.extractions(captureId))
    }

    private companion object {
        val IN_PROGRESS = setOf(CaptureStatus.QUEUED, CaptureStatus.PROCESSING)
    }

    /**
     * Reads the images, drawings and PDFs again with the current settings. Does nothing when the
     * capture has none or is already being processed.
     */
    fun reread() {
        val source = _source.value ?: return
        if (!source.hasVisualMedia || source.status == CaptureStatus.QUEUED || source.status == CaptureStatus.PROCESSING) return
        viewModelScope.launch { container.captures.rereadImages(source.captureId) }
    }

    fun setKind(kind: CardKind) {
        viewModelScope.launch { container.cards.setKind(cardId, kind) }
    }

    fun setEvent(start: Long?, end: Long?, allDay: Boolean) {
        viewModelScope.launch { container.cards.setEvent(cardId, start, end, allDay) }
    }

    /** The checklist actions of this card. The repository refuses blank text and unknown ids. */
    val checklist = ChecklistActions(
        onAdd = { text -> viewModelScope.launch { container.cards.addTask(cardId, text) } },
        onEditText = { id, text -> viewModelScope.launch { container.cards.editTaskText(id, text) } },
        onToggle = { id, done -> viewModelScope.launch { container.cards.setTaskDone(id, done) } },
        onDelete = { id -> viewModelScope.launch { container.cards.deleteTask(id) } },
        onMove = { id, delta -> viewModelScope.launch { container.cards.moveTask(id, delta) } },
        onSetDue = { id, dueAt, hasTime -> viewModelScope.launch { container.cards.setTaskDue(id, dueAt, hasTime) } },
    )

    fun setStatus(status: CardStatus) {
        viewModelScope.launch { container.cards.setStatus(cardId, status) }
    }

    /** Writes only what changed, so [CardEntity.userEditedFields] lists exactly the edited fields (R4.3). */
    fun save(edited: CardEditForm, onDone: () -> Unit) {
        val current = card.value ?: return
        val changed = changedFields(current.toForm(), edited)
        viewModelScope.launch {
            val repo = container.cards
            if (changed.any { it == CardField.TITLE || it == CardField.SUMMARY || it == CardField.BODY }) {
                repo.editText(current.card, edited.title, edited.summary, edited.body)
            }
            if (CardField.TAGS in changed) repo.editTags(cardId, parseTags(edited.tags))
            if (CardField.QUESTIONS in changed) repo.editQuestions(cardId, parseQuestions(edited.questions))
            onDone()
        }
    }

    fun togglePlayback() {
        val source = _source.value ?: return
        source.audioFile?.let { audioPlayer.toggle(source.captureId, it) }
    }

    /** Deletes the card and its source recording (R9.3). */
    fun delete(onDone: () -> Unit) {
        audioPlayer.stop()
        viewModelScope.launch {
            val captureIds = container.cards.captureIds(cardId)
            container.cards.delete(cardId)
            captureIds.forEach { container.captures.delete(it) }
            onDone()
        }
    }

    override fun onCleared() {
        audioPlayer.stop()
    }

    private fun CardWithDetails.toDetail() = CardDetail(
        card = card,
        tags = tags.map { it.name }.sorted(),
        questions = questions.sortedBy { it.position }.map { it.text },
        edited = card.userEditedFields.split(',').filter { it.isNotBlank() }.toSet(),
        tasks = tasks.sortedWith(compareBy({ it.position }, { it.createdAt })),
    )
}

/**
 * The readings to show. A reading set aside by "Relire" is shown only for a file that has no new
 * reading yet, which is the case when the re-read failed.
 */
internal fun extrasOf(extractions: List<dev.pfongkye.ideas.data.ExtractionEntity>): CardExtras {
    val readMedia = extractions.filter { it.kind == ExtractionKind.OCR }.map { it.mediaId }.toSet()
    val ocr = extractions.filter { it.kind == ExtractionKind.OCR || (it.kind == ExtractionKind.OCR_PREVIOUS && it.mediaId !in readMedia) }
    val diagrams = extractions.filter {
        it.kind == ExtractionKind.DIAGRAM || (it.kind == ExtractionKind.DIAGRAM_PREVIOUS && it.mediaId !in readMedia)
    }
    return CardExtras(
        ocr = ocr.map { it.text },
        diagrams = diagrams.map { it.text }.filter { it.isNotBlank() },
        diagramFailed = diagrams.any { it.text.isBlank() },
    )
}
