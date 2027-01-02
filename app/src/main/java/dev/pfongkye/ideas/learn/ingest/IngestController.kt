package dev.pfongkye.ideas.learn.ingest

import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.learn.profile.LearnerKind
import dev.pfongkye.ideas.learn.profile.LearnerProfile
import dev.pfongkye.ideas.learn.profile.ParentAction
import dev.pfongkye.ideas.learn.profile.ParentGate
import dev.pfongkye.ideas.learn.settings.LearnStep
import dev.pfongkye.ideas.learn.ui.LearnFirstUseUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class IngestStage { ADD, PREVIEW, REVIEW }

enum class IngestBusy { READING, SUMMARISING, GENERATING }

/** A refusal or a failure to show under the current screen. */
sealed interface IngestMessage {
    data class Blocked(val reason: IngestBlock) : IngestMessage

    data class Failed(val error: IngestError) : IngestMessage

    /** A parent has to accept the cards of a child profile (R39.3). */
    data object ParentNeeded : IngestMessage
}

data class IngestUiState(
    val stage: IngestStage = IngestStage.ADD,
    val childProfile: Boolean = false,
    val busy: IngestBusy? = null,
    val message: IngestMessage? = null,
    val source: Source? = null,
    val proposal: LicenseProposal? = null,
    val preview: SourcePreview? = null,
    val pagesRead: Int = 0,
    val pagesTotal: Int = 0,
    val textCut: Boolean = false,
    val drafts: List<DraftCard> = emptyList(),
    val firstUse: LearnFirstUseUi? = null,
    val editing: String? = null,
)

/**
 * The state of the "Add a source" flow for one profile. Input, preview, licence, generation and review all run through
 * [IngestService], so the gate, the privacy value and the child rules apply to every path.
 *
 * [costOf] gives the estimated dollars of the sample document for a provider and model (the existing first-use dialog
 * shows it), or null when the price is unknown.
 */
class IngestController(
    private val service: IngestService,
    private val profile: LearnerProfile,
    private val cards: DraftCardStore,
    private val sources: SourceStore,
    private val parentGate: ParentGate,
    private val scope: CoroutineScope,
    private val costOf: suspend (Provider, String) -> Double? = { _, _ -> null },
) {
    private val _state = MutableStateFlow(IngestUiState(childProfile = profile.kind == LearnerKind.CHILD))
    val state: StateFlow<IngestUiState> = _state.asStateFlow()

    /** What to run again once the first-use dialog was accepted. */
    private var afterFirstUse: (suspend () -> Unit)? = null
    private var cleanupOnDismiss: (() -> Unit)? = null

    // ---- inputs -------------------------------------------------------------------------------------------------

    fun submitUrl(url: String): Unit = run(IngestBusy.READING) { handleImport(service.importUrl(profile, url)) { submitUrl(url) } }

    /** Text typed or shared. A single web address is read as a page (unless blocked), anything else is the text itself. */
    fun submitText(text: String) {
        val trimmed = text.trim()
        if (Regex("^https?://\\S+$").matches(trimmed)) return submitUrl(trimmed)
        run(IngestBusy.READING) { handleImport(service.importText(text)) { submitText(text) } }
    }

    /** [onFinished] runs when the pages are no longer needed, so the caller can close the engine and delete its copy. */
    fun submitPdf(name: String, pages: PdfPages, onFinished: () -> Unit = {}): Unit =
        run(IngestBusy.READING) {
            try {
                handleImport(service.importPdf(profile, name, pages)) { submitPdf(name, pages, onFinished) }
            } finally {
                // While the first-use dialog is open the pages are needed again for the retry.
                if (_state.value.firstUse == null) onFinished() else cleanupOnDismiss = onFinished
            }
        }

    fun submitImages(name: String, files: List<Pair<java.io.File, String>>): Unit =
        run(IngestBusy.READING) { handleImport(service.importImages(profile, name, files)) { submitImages(name, files) } }

    /** Reports a file that could not even be opened. */
    fun fail(error: IngestError) = _state.update { it.copy(busy = null, message = IngestMessage.Failed(error)) }

    private suspend fun handleImport(step: Step<ExtractedDocument>, again: () -> Unit) {
        when (step) {
            is Step.Done -> {
                val doc = step.value
                val source = service.createSource(profile, doc)
                val proposal = service.proposeLicense(doc)
                _state.update {
                    it.copy(source = source, proposal = proposal, pagesRead = doc.pagesRead, pagesTotal = doc.pagesTotal, textCut = doc.textCut, message = null)
                }
                loadPreview(source.id)
            }
            else -> handleOther(step, again)
        }
    }

    private suspend fun loadPreview(sourceId: String) {
        _state.update { it.copy(busy = IngestBusy.SUMMARISING) }
        when (val step = service.preview(profile, sourceId)) {
            is Step.Done -> _state.update { it.copy(stage = IngestStage.PREVIEW, preview = step.value, source = step.value.source, busy = null) }
            else -> handleOther(step) { run(IngestBusy.SUMMARISING) { loadPreview(sourceId) } }
        }
    }

    private suspend fun <T> handleOther(step: Step<T>, again: () -> Unit) {
        when (step) {
            is Step.NeedsFirstUse -> {
                afterFirstUse = { again() }
                _state.update { it.copy(busy = null, firstUse = LearnFirstUseUi(step.step, step.provider, step.model, costOf(step.provider, step.model))) }
            }
            is Step.Blocked -> _state.update { it.copy(busy = null, message = IngestMessage.Blocked(step.reason)) }
            is Step.Failed -> _state.update { it.copy(busy = null, message = IngestMessage.Failed(step.error)) }
            is Step.Done -> Unit
        }
    }

    // ---- first use dialog ---------------------------------------------------------------------------------------

    fun confirmFirstUse() {
        val ui = _state.value.firstUse ?: return
        val next = afterFirstUse
        afterFirstUse = null
        cleanupOnDismiss = null
        _state.update { it.copy(firstUse = null) }
        scope.launch {
            service.acknowledgeFirstUse(profile, ui.provider)
            next?.invoke()
        }
    }

    fun dismissFirstUse() {
        afterFirstUse = null
        cleanupOnDismiss?.invoke()
        cleanupOnDismiss = null
        _state.update { it.copy(firstUse = null) }
    }

    // ---- licence, preview, generation ----------------------------------------------------------------------------

    /** The user confirms or sets the licence. A proposal never applies itself. */
    fun setLicense(license: LicenseId) {
        val source = _state.value.source ?: return
        scope.launch {
            val updated = service.setLicense(profile, source.id, license) ?: return@launch
            _state.update { it.copy(source = updated, preview = it.preview?.copy(source = updated)) }
        }
    }

    /** Creates the cards. Also the retry after a failure: nothing was kept by the failed run. */
    fun generate() {
        val source = _state.value.source ?: return
        run(IngestBusy.GENERATING) {
            when (val step = service.generate(profile, source.id)) {
                is Step.Done -> {
                    val stored = sources.get(profile.id, source.id) ?: source
                    _state.update {
                        it.copy(stage = IngestStage.REVIEW, source = stored, drafts = step.value.cards, busy = null, message = null)
                    }
                }
                else -> {
                    val stored = sources.get(profile.id, source.id)
                    if (stored != null) _state.update { it.copy(source = stored) }
                    handleOther(step) { generate() }
                }
            }
        }
    }

    // ---- review -------------------------------------------------------------------------------------------------

    fun accept(id: String) = decide(listOf(id), DraftStatus.ACCEPTED)

    fun acceptAll() = decide(_state.value.drafts.filter { it.status == DraftStatus.PENDING }.map { it.id }, DraftStatus.ACCEPTED)

    fun reject(id: String) = decide(listOf(id), DraftStatus.REJECTED)

    private fun decide(ids: List<String>, status: DraftStatus) {
        if (ids.isEmpty()) return
        scope.launch {
            // Only a parent can accept on a child profile (R39.3). Rejecting needs no PIN.
            if (status == DraftStatus.ACCEPTED && profile.kind == LearnerKind.CHILD &&
                !parentGate.allow(ParentAction.ACCEPT_GENERATED_CARDS, profile)
            ) {
                _state.update { it.copy(message = IngestMessage.ParentNeeded) }
                return@launch
            }
            cards.setStatus(profile.id, ids, status)
            _state.update { s -> s.copy(message = null, drafts = s.drafts.map { if (it.id in ids) it.copy(status = status) else it }) }
        }
    }

    fun startEdit(id: String) = _state.update { it.copy(editing = id) }

    fun cancelEdit() = _state.update { it.copy(editing = null) }

    /** Saves a new question and answer. The card stays pending: editing is not accepting. */
    fun saveEdit(id: String, prompt: String, answer: String) {
        val card = _state.value.drafts.firstOrNull { it.id == id } ?: return
        if (prompt.isBlank() || answer.isBlank()) return
        val edited = card.copy(prompt = prompt.trim(), answer = answer.trim())
        scope.launch {
            cards.update(edited)
            _state.update { s -> s.copy(editing = null, drafts = s.drafts.map { if (it.id == id) edited else it }) }
        }
    }

    private fun run(busy: IngestBusy, block: suspend () -> Unit) {
        _state.update { it.copy(busy = busy, message = null) }
        scope.launch {
            try {
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(busy = null, message = IngestMessage.Failed(IngestError.READ_FAILED)) }
            }
        }
    }

    /** The step whose model call the last dialog was about, for tests and the dialog text. */
    val firstUseStep: LearnStep? get() = _state.value.firstUse?.step
}
