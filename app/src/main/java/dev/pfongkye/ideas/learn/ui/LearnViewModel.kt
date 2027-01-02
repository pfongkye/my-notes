package dev.pfongkye.ideas.learn.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.KeyTestResult
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.openrouter.CloudModel
import dev.pfongkye.ideas.ai.openrouter.ModelFilter
import dev.pfongkye.ideas.ai.openrouter.ModelList
import dev.pfongkye.ideas.learn.LearnComponents
import dev.pfongkye.ideas.learn.profile.ContentLanguage
import dev.pfongkye.ideas.learn.profile.LearnAvatar
import dev.pfongkye.ideas.learn.profile.LearnerKind
import dev.pfongkye.ideas.learn.profile.LearnerProfile
import dev.pfongkye.ideas.learn.profile.ParentAction
import dev.pfongkye.ideas.learn.settings.DefaultsEdit
import dev.pfongkye.ideas.learn.settings.LearnAiDecision
import dev.pfongkye.ideas.learn.settings.LearnCostEstimate
import dev.pfongkye.ideas.learn.settings.LearnPrivacy
import dev.pfongkye.ideas.learn.settings.LearnProvider
import dev.pfongkye.ideas.learn.settings.LearnRecommended
import dev.pfongkye.ideas.learn.settings.LearnStep
import dev.pfongkye.ideas.learn.settings.LearningDefaults
import dev.pfongkye.ideas.learn.settings.ModulePrivacy
import dev.pfongkye.ideas.learn.settings.PrivacyChange
import dev.pfongkye.ideas.learn.settings.StepChoice
import dev.pfongkye.ideas.ui.BrowserError
import dev.pfongkye.ideas.ui.BrowserState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val PRINTABLE_ASCII = 0x21..0x7E

/**
 * State of the Learn module: the profile picker, the profile form and the settings of the active profile. Created only
 * while the module is on, because it opens `learn.db`.
 */
class LearnViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as IdeasApp).container
    private val learn: LearnComponents = container.learn
    private val mutex = Mutex()

    private var activeId: String? = null
    private var editor: LearnEditorState? = null
    private var keyTest = mapOf<Provider, KeyTestResult>()
    private var keyTesting = setOf<Provider>()
    private var confirmAllowCloud = false
    private var firstUse: LearnFirstUseUi? = null
    private var browser: BrowserState? = null
    private var browserStep: LearnStep? = null
    private var browserList: List<CloudModel> = emptyList()
    private var copiedKeys: Int? = null
    private var dataDeleted = false
    private var editingDefaults = false
    private var defaultsDenied = false

    private val _state = MutableStateFlow(LearnState())
    val state: StateFlow<LearnState> = _state.asStateFlow()

    init {
        refresh()
    }

    /** Reads everything again, for example when the settings screen opens after the global switch changed. */
    fun refresh() = act { }

    fun actions(onOpenSettings: () -> Unit, onAddSource: () -> Unit = {}) = LearnActions(
        onSelectProfile = ::select,
        onSwitchProfile = { act { activeId = null } },
        onNewProfile = { act { editor = LearnEditorState(null) } },
        onEditProfile = { id -> act { editor = LearnEditorState(id) } },
        onCancelEditor = { act { editor = null } },
        onSaveProfile = ::saveProfile,
        onDeleteProfile = ::deleteProfile,
        onOpenSettings = onOpenSettings,
        onAddSource = onAddSource,
    )

    fun settingsActions(onBack: () -> Unit) = LearnSettingsActions(
        onBack = onBack,
        onSelectProfile = ::select,
        onPrivacy = ::setPrivacy,
        onConfirmAllowCloud = { act { applyPrivacy(ModulePrivacy.ALLOW_CLOUD, confirmed = true) } },
        onDismissAllowCloud = { act { confirmAllowCloud = false } },
        onStepProvider = ::setStepProvider,
        onStepModel = ::setStepModel,
        onBrowse = ::openBrowser,
        onBrowserQuery = { q -> act { browser = browser?.copy(query = q) } },
        onBrowserRefresh = { loadBrowser(refresh = true) },
        onBrowserClose = { act { browser = null; browserStep = null } },
        onPickBrowserModel = ::pickBrowserModel,
        onReviewFirstUse = ::reviewFirstUse,
        onConfirmFirstUse = ::confirmFirstUse,
        onDismissFirstUse = { act { firstUse = null } },
        onSaveKey = ::saveKey,
        onRemoveKey = { provider -> act { learn.secrets.clear(provider); keyTest = keyTest - provider } },
        onTestKey = ::testKey,
        onCopyKeys = { act { copiedKeys = learn.copyKeysFromNotes() } },
        onDeleteAll = ::deleteAll,
        onEditDefaults = { act { editingDefaults = true; defaultsDenied = false } },
        onCloseDefaults = { act { editingDefaults = false; defaultsDenied = false } },
        onSaveDefaults = ::saveDefaults,
        onResetDefaults = ::resetDefaults,
    )

    /** Runs [block] one at a time, then publishes the state. */
    private fun act(block: suspend () -> Unit) {
        viewModelScope.launch {
            mutex.withLock {
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // A failed write leaves the state as it was; publish reads the truth from the database.
                }
                publish()
            }
        }
    }

    private suspend fun profile(id: String): LearnerProfile? = learn.profiles.get(id)

    /** A change to a child profile needs the parent (step 7). The gate allows everything for now. */
    private suspend fun mayChange(profile: LearnerProfile, action: ParentAction = ParentAction.CHANGE_CHILD_SETTINGS): Boolean =
        profile.kind == LearnerKind.ADULT || learn.parentGate.allow(action, profile)

    private fun select(id: String) = act {
        val profile = profile(id) ?: return@act
        // Switching needs no password. Only opening an adult profile asks the parent gate (step 7).
        if (profile.kind == LearnerKind.ADULT && !learn.parentGate.allow(ParentAction.OPEN_ADULT_PROFILE, profile)) return@act
        activeId = id
        editingDefaults = false
        confirmAllowCloud = false
        firstUse = null
    }

    private fun saveProfile(
        id: String?, name: String, kind: LearnerKind, level: String, language: ContentLanguage, avatar: LearnAvatar,
    ) = act {
        if (id == null) {
            val created = learn.profiles.create(name, kind, level, language, avatar) ?: return@act
            activeId = created.id
            editor = null
        } else {
            val current = profile(id) ?: return@act
            if (!mayChange(current)) return@act
            if (learn.profiles.update(id, name, level, language, avatar)) editor = null
        }
    }

    private fun deleteProfile(id: String) = act {
        val current = profile(id) ?: return@act
        if (!learn.parentGate.allow(ParentAction.DELETE_PROFILE, current)) return@act
        learn.profiles.delete(id)
        if (activeId == id) activeId = null
        editor = null
    }

    private fun setPrivacy(value: ModulePrivacy) = act {
        val current = activeId?.let { profile(it) } ?: return@act
        if (current.kind == LearnerKind.CHILD && value == ModulePrivacy.ALLOW_CLOUD) {
            if (!learn.parentGate.allow(ParentAction.ALLOW_CLOUD_FOR_CHILD, current)) return@act
        } else if (!mayChange(current)) {
            return@act
        }
        applyPrivacy(value, confirmed = false)
    }

    private suspend fun applyPrivacy(value: ModulePrivacy, confirmed: Boolean) {
        val id = activeId ?: return
        confirmAllowCloud = when (learn.settings.setPrivacy(id, value, learn.globalOnDeviceOnly(), confirmed)) {
            PrivacyChange.NeedsConfirmation -> true
            PrivacyChange.Saved -> false
        }
    }

    private fun setStepProvider(step: LearnStep, provider: LearnProvider) = act {
        val id = activeId ?: return@act
        val current = profile(id) ?: return@act
        if (!mayChange(current)) return@act
        learn.settings.setStep(id, step, StepChoice(provider, LearnRecommended.modelFor(step, provider)))
    }

    /** Blank is ignored, so a half-edited field never saves an empty name. */
    private fun setStepModel(step: LearnStep, model: String) = act {
        val id = activeId ?: return@act
        val current = profile(id) ?: return@act
        if (!mayChange(current)) return@act
        val trimmed = model.trim()
        if (trimmed.isEmpty()) return@act
        val choice = learn.settings.load(id)?.step(step) ?: return@act
        learn.settings.setStep(id, step, StepChoice(choice.provider, trimmed))
    }

    private fun saveKey(provider: Provider, key: String) = act {
        val trimmed = key.trim()
        if (trimmed.isEmpty() || !trimmed.all { it.code in PRINTABLE_ASCII }) return@act
        learn.secrets.set(provider, trimmed)
        keyTest = keyTest - provider
    }

    private fun testKey(provider: Provider) {
        val id = activeId ?: return
        if (provider in keyTesting) return
        keyTesting = keyTesting + provider
        keyTest = keyTest - provider
        refresh()
        viewModelScope.launch {
            val result = try {
                learn.testKey(id, provider)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                KeyTestResult.Failed
            }
            keyTesting = keyTesting - provider
            keyTest = keyTest + (provider to result)
            refresh()
        }
    }

    private fun reviewFirstUse(step: LearnStep) = act {
        val id = activeId ?: return@act
        val decision = learn.gate.decide(id, step) as? LearnAiDecision.NeedsFirstUse ?: return@act
        val price = if (decision.provider == Provider.OPENROUTER) {
            learn.models.cached()?.models?.firstOrNull { it.id == decision.model }
        } else {
            null
        }
        firstUse = LearnFirstUseUi(
            step, decision.provider, decision.model,
            LearnCostEstimate.forSampleDocument(price?.promptPrice, price?.completionPrice),
        )
    }

    private fun confirmFirstUse() = act {
        val id = activeId ?: return@act
        val dialog = firstUse ?: return@act
        learn.gate.acknowledgeFirstUse(id, dialog.provider)
        firstUse = null
    }

    private fun openBrowser(step: LearnStep) {
        browserStep = step
        browser = BrowserState(step.capability, loading = true)
        browserList = emptyList()
        refresh()
        loadBrowser(refresh = false)
    }

    private fun loadBrowser(refresh: Boolean) {
        val step = browserStep ?: return
        val profileId = activeId ?: return
        browser = browser?.copy(loading = true, error = null, refreshFailed = false)
        refresh()
        viewModelScope.launch {
            val result = try {
                Result.success(learn.models.load(profileId, refresh))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            val now = browser?.takeIf { browserStep == step } ?: return@launch
            browser = result.fold(
                onSuccess = { list -> applyList(now, step, list) },
                onFailure = { e -> now.copy(loading = false, error = if (e is AiException.CloudBlocked) BrowserError.BLOCKED else BrowserError.FAILED) },
            )
            refresh()
        }
    }

    private fun applyList(state: BrowserState, step: LearnStep, list: ModelList): BrowserState {
        browserList = ModelFilter.forCapability(step.capability, list.models)
        return state.copy(loading = false, fetchedAtMillis = list.fetchedAtMillis, fromCache = list.fromCache, refreshFailed = list.refreshError != null)
    }

    private fun pickBrowserModel(model: String) = act {
        val id = activeId ?: return@act
        val step = browserStep ?: return@act
        val current = profile(id) ?: return@act
        if (mayChange(current)) learn.settings.setStep(id, step, StepChoice(LearnProvider.OPENROUTER, model))
        browser = null
        browserStep = null
    }

    /** The editor checks the ranges again and asks the parent gate for a child profile. The screen closes only on success. */
    private fun saveDefaults(values: LearningDefaults) = act {
        val id = activeId ?: return@act
        val result = learn.defaultsEditor.save(id, values)
        defaultsDenied = result == DefaultsEdit.Denied
        if (result == DefaultsEdit.Saved) editingDefaults = false
    }

    private fun resetDefaults() = act {
        val id = activeId ?: return@act
        defaultsDenied = learn.defaultsEditor.reset(id) == DefaultsEdit.Denied
    }

    private fun deleteAll() = act {
        learn.deleteAllData()
        activeId = null
        editingDefaults = false
        editor = null
        confirmAllowCloud = false
        firstUse = null
        dataDeleted = true
    }

    private suspend fun publish() {
        val profiles = learn.profiles.list()
        if (profiles.none { it.id == activeId }) activeId = null
        val items = profiles.map { LearnProfileItem(it.id, it.name, it.avatar, it.kind, it.level, it.contentLanguage) }
        val loaded = activeId?.let { learn.settings.load(it) }
        val global = learn.globalOnDeviceOnly()
        val settings = loaded?.let { ps ->
            LearnSettingsUi(
                privacy = ps.privacy,
                cloud = LearnPrivacy.resolve(ps.privacy, global, ps.cloudConfirmed),
                globalOnDeviceOnly = global,
                steps = LearnStep.entries.map { step ->
                    val choice = ps.step(step)
                    LearnStepUi(step, choice.provider, choice.model, LearnRecommended.recommended(step, choice.provider), learn.gate.decide(ps.profile.id, step))
                },
                defaults = ps.defaults,
            )
        }
        val shownBrowser = browser?.let { it.copy(models = ModelFilter.search(browserList, it.query), total = browserList.size) }
        _state.value = LearnState(
            loaded = true,
            profiles = items,
            activeId = activeId,
            editor = editor,
            settings = settings,
            keySaved = Provider.entries.associateWith { learn.secrets.has(it) },
            keyTest = keyTest,
            keyTesting = keyTesting,
            confirmAllowCloud = confirmAllowCloud,
            firstUse = firstUse,
            browser = shownBrowser,
            copiedKeys = copiedKeys,
            dataDeleted = dataDeleted,
            editingDefaults = editingDefaults && settings != null,
            defaultsDenied = defaultsDenied,
        )
    }
}
