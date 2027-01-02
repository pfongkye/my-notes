package dev.pfongkye.ideas.learn.curriculum.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Answerer
import dev.pfongkye.ideas.ai.AssetPromptLoader
import dev.pfongkye.ideas.ai.CloudGateway
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.gemini.GeminiAnswerer
import dev.pfongkye.ideas.ai.openai.OpenAiAnswerer
import dev.pfongkye.ideas.ai.openrouter.OpenRouterAnswerer
import dev.pfongkye.ideas.learn.LearnComponents
import dev.pfongkye.ideas.learn.curriculum.Approval
import dev.pfongkye.ideas.learn.curriculum.AssetManagerCurriculumReader
import dev.pfongkye.ideas.learn.curriculum.BundledCurriculum
import dev.pfongkye.ideas.learn.curriculum.CurriculumDraft
import dev.pfongkye.ideas.learn.curriculum.CurriculumEditor
import dev.pfongkye.ideas.learn.curriculum.CurriculumPackImporter
import dev.pfongkye.ideas.learn.curriculum.CurriculumScaffolder
import dev.pfongkye.ideas.learn.curriculum.CurriculumTextModel
import dev.pfongkye.ideas.learn.curriculum.Difficulty
import dev.pfongkye.ideas.learn.curriculum.DocumentTextProvider
import dev.pfongkye.ideas.learn.curriculum.EditOutcome
import dev.pfongkye.ideas.learn.curriculum.FlatSkill
import dev.pfongkye.ideas.learn.curriculum.ImportResult
import dev.pfongkye.ideas.learn.curriculum.NoDocumentTextProvider
import dev.pfongkye.ideas.learn.curriculum.ScaffoldRequest
import dev.pfongkye.ideas.learn.curriculum.ScaffoldResult
import dev.pfongkye.ideas.learn.profile.ParentAction
import dev.pfongkye.ideas.learn.profile.LearnerKind
import dev.pfongkye.ideas.learn.profile.LearnerProfile
import dev.pfongkye.ideas.learn.settings.LearnAiConfig
import dev.pfongkye.ideas.learn.settings.LearnAiDecision
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/** Receives the approved flat skills. The database step provides the real one. */
fun interface ApprovedSkillsSink {
    suspend fun accept(profileId: String, skills: List<FlatSkill>)
}

/** The curriculum screens of one profile. Nothing is created in a database here: approval hands a flat list to the sink. */
class CurriculumViewModel(application: Application) : AndroidViewModel(application) {
    private val learn: LearnComponents = (application as IdeasApp).container.learn
    private val importer = CurriculumPackImporter(
        File(application.filesDir, "learn/curriculum/user"),
        { BundledCurriculum.load(AssetManagerCurriculumReader(application.assets)) },
    )
    private val client = OkHttpClient.Builder().callTimeout(90, TimeUnit.SECONDS).build()
    private val scaffolder = CurriculumScaffolder(learn.gate, ::callModel, AssetPromptLoader(application))

    /** Ingestion replaces this with its extracted sources. */
    var documents: DocumentTextProvider = NoDocumentTextProvider

    /** The database step replaces this. Until then the approved list is only counted. */
    var sink: ApprovedSkillsSink = ApprovedSkillsSink { _, _ -> }

    private var profile: LearnerProfile? = null
    private var editor: CurriculumEditor? = null
    private var selectedId: String? = null
    private val _state = MutableStateFlow(CurriculumUiState())
    val state: StateFlow<CurriculumUiState> = _state.asStateFlow()

    /** Called when the screen opens. A different profile resets everything. */
    fun bind(profileId: String) {
        if (profile?.id == profileId) return
        viewModelScope.launch {
            val p = learn.profiles.get(profileId) ?: return@launch
            profile = p
            editor = null
            selectedId = null
            _state.value = CurriculumUiState(
                profileName = p.name, isChild = p.kind == LearnerKind.CHILD, defaultLevel = p.level,
                defaultLanguage = p.contentLanguage.tag,
            )
            reload()
        }
    }

    private suspend fun reload() {
        val p = profile ?: return
        val rows = withContext(Dispatchers.IO) { importer.list() }.map {
            CurriculumPackRow(it.pack.id, it.pack.names[it.pack.language] ?: it.pack.id, it.pack.skills.size, it.indicative, it.origin == dev.pfongkye.ideas.learn.curriculum.PackOrigin.USER)
        }
        val sources = documents.sources(p.id)
        _state.value = _state.value.copy(packs = rows, sources = sources)
    }

    private suspend fun mayChange(): Boolean {
        val p = profile ?: return false
        val ok = p.kind == LearnerKind.ADULT || learn.parentGate.allow(ParentAction.CHANGE_CHILD_SETTINGS, p)
        if (!ok) _state.value = _state.value.copy(message = CurriculumMessage.ParentOnly)
        return ok
    }

    private fun launch(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    fun importFrom(uri: Uri) = launch {
        if (!mayChange()) return@launch
        val app = getApplication<Application>()
        val result = withContext(Dispatchers.IO) {
            val stream = try {
                app.contentResolver.openInputStream(uri)
            } catch (e: Exception) {
                null
            } ?: return@withContext ImportResult.Rejected(listOf("The file could not be opened"))
            importer.import(stream)
        }
        _state.value = when (result) {
            is ImportResult.Imported -> _state.value.copy(importErrors = emptyList(), message = CurriculumMessage.Imported(result.entry.pack.id))
            is ImportResult.Rejected -> _state.value.copy(importErrors = result.errors, message = null)
        }
        reload()
    }

    fun deletePack(id: String) = launch {
        if (!mayChange()) return@launch
        withContext(Dispatchers.IO) { importer.delete(id) }
        reload()
    }

    fun openPropose() {
        _state.value = _state.value.copy(stage = CurriculumStage.PROPOSE, message = null)
    }

    fun closeProposal() {
        _state.value = _state.value.copy(stage = CurriculumStage.HOME, message = null)
    }

    fun setProposalText(text: String) {
        _state.value = _state.value.copy(proposalText = text)
    }

    fun useSource(sourceId: String) = launch {
        val p = profile ?: return@launch
        documents.text(p.id, sourceId)?.let { _state.value = _state.value.copy(proposalText = it) }
    }

    fun propose(subject: String, level: String, language: String, text: String, strict: Boolean) = launch {
        val p = profile ?: return@launch
        if (!mayChange()) return@launch
        _state.value = _state.value.copy(busy = true, message = null)
        val result = scaffolder.propose(p.id, ScaffoldRequest(text, level, subject, language, strict))
        when (result) {
            is ScaffoldResult.Draft -> {
                startReview(result.draft, level)
                if (result.truncated) _state.value = _state.value.copy(message = CurriculumMessage.Truncated)
            }
            else -> _state.value = _state.value.copy(message = result.toMessage())
        }
        _state.value = _state.value.copy(busy = false)
    }

    private fun ScaffoldResult.toMessage(): CurriculumMessage? = when (this) {
        is ScaffoldResult.Blocked -> CurriculumMessage.Blocked(reason)
        is ScaffoldResult.NeedsFirstUse -> CurriculumMessage.FirstUse(decision.provider.name)
        is ScaffoldResult.Invalid -> CurriculumMessage.InvalidTwice
        is ScaffoldResult.ModelError -> CurriculumMessage.ModelFailed(message)
        ScaffoldResult.EmptyDocument -> CurriculumMessage.EmptyDocument
        is ScaffoldResult.Draft -> null
    }

    fun startEmpty(name: String, level: String) = launch {
        val p = profile ?: return@launch
        if (!mayChange()) return@launch
        startReview(CurriculumDraft.empty("mine-${p.id.take(8)}", name, p.contentLanguage.tag, level.ifBlank { "Level" }), level)
    }

    fun copyExample(packId: String, noteTemplate: (String) -> String) = launch {
        val p = profile ?: return@launch
        if (!mayChange()) return@launch
        val entry = withContext(Dispatchers.IO) { importer.list() }.firstOrNull { it.pack.id == packId } ?: return@launch
        val draft = CurriculumDraft.copyOf(entry.pack, "copy-${entry.pack.id}", noteTemplate(entry.pack.id))
        startReview(draft, p.level)
    }

    private fun startReview(draft: CurriculumDraft, profileLevel: String) {
        val level = draft.levels.firstOrNull { it.id.equals(profileLevel, true) || it.label.equals(profileLevel, true) }?.id
            ?: draft.levels.minByOrNull { it.order }?.id.orEmpty()
        editor = CurriculumEditor(draft, level)
        selectedId = null
        publishReview(CurriculumStage.REVIEW)
    }

    private fun publishReview(stage: CurriculumStage = _state.value.stage, message: CurriculumMessage? = null) {
        val e = editor
        _state.value = _state.value.copy(
            stage = stage, message = message, review = e?.let { review(it) },
        )
    }

    private fun review(e: CurriculumEditor): ReviewUi = buildReviewUi(e, selectedId)

    private fun edit(block: (CurriculumEditor) -> EditOutcome) {
        val e = editor ?: return
        val r = block(e)
        publishReview(message = r.error?.let { CurriculumMessage.Refused(it) })
    }

    val reviewActions = CurriculumReviewActions(
        onSelect = { id -> selectedId = id; publishReview() },
        onRename = { id, t -> edit { it.rename(id, t) } },
        onAddChild = { parent, t ->
            edit { e ->
                e.addSkill(t, parent).also { if (it.ok) selectedId = it.id }
            }
        },
        onAddSubject = { t -> edit { it.addSubject(t) } },
        onDelete = { id -> selectedId = null; edit { it.delete(id) } },
        onMove = { id, parent -> edit { it.move(id, parent) } },
        onAddPrerequisite = { id, pre -> edit { it.addPrerequisite(id, pre) } },
        onRemovePrerequisite = { id, pre -> edit { it.removePrerequisite(id, pre) } },
        onSetLevel = { id, from, to -> edit { it.setLevel(id, from, to) } },
        onToggleDifficulty = { id, d ->
            edit { e ->
                val cur = e.draft.skill(id)?.difficulties.orEmpty()
                e.setDifficulties(id, if (d in cur) cur - d else cur + d)
            }
        },
        onSetAccepted = { id, ok -> edit { it.setAccepted(id, ok) } },
        onAcceptAll = { edit { it.acceptAll() } },
        onUndo = { editor?.undo(); publishReview() },
        onRedo = { editor?.redo(); publishReview() },
        onApprove = ::approve,
        onExport = ::export,
        onClose = { editor = null; selectedId = null; _state.value = _state.value.copy(stage = CurriculumStage.HOME, review = null, message = null) },
    )

    private fun approve() = launch {
        val p = profile ?: return@launch
        val e = editor ?: return@launch
        if (!mayChange()) return@launch
        when (val a = e.approve()) {
            is Approval.Invalid -> publishReview()
            is Approval.Approved -> {
                sink.accept(p.id, a.skills)
                editor = null
                _state.value = _state.value.copy(stage = CurriculumStage.HOME, review = null, message = null, approvedCount = a.skills.size)
            }
        }
    }

    /** The pack JSON of the accepted tree, for the share sheet. Null when no draft is open. */
    fun exportJson(): String? = editor?.export()

    private fun export() {
        // The route reads [exportJson] and opens the share sheet.
        _state.value = _state.value.copy(exportNonce = _state.value.exportNonce + 1)
    }

    private suspend fun callModel(decision: LearnAiDecision, system: String, user: String): String {
        val p = profile ?: throw AiException.Unexpected(IllegalStateException("No profile"))
        return when (decision) {
            LearnAiDecision.UseDevice -> throw AiException.ModelNotInstalled(dev.pfongkye.ideas.ai.Capability.STRUCTURING)
            is LearnAiDecision.UseCloud -> answerer(decision.provider, decision.model).answer(system, user)
            else -> throw AiException.Unexpected(IllegalStateException("Unexpected decision for ${p.id}"))
        }
    }

    private fun answerer(provider: Provider, model: String): Answerer {
        val config = LearnAiConfig(onDeviceOnly = false, provider = provider, model = model)
        val gateway = CloudGateway(client, config, learn.secrets)
        return when (provider) {
            Provider.GEMINI -> GeminiAnswerer(gateway, config)
            Provider.OPENAI -> OpenAiAnswerer(gateway, config)
            Provider.OPENROUTER -> OpenRouterAnswerer(gateway, config)
        }
    }

    fun actions(onBack: () -> Unit, onImport: () -> Unit, emptyName: String, copyNote: (String) -> String) = CurriculumActions(
        onBack = onBack,
        onImport = onImport,
        onDeletePack = ::deletePack,
        onOpenPropose = ::openPropose,
        onPropose = ::propose,
        onProposalText = ::setProposalText,
        onUseSource = ::useSource,
        onStartEmpty = { startEmpty(emptyName, _state.value.defaultLevel) },
        onCopyExample = { id -> copyExample(id, copyNote) },
        onCloseProposal = ::closeProposal,
        review = reviewActions,
    )
}
