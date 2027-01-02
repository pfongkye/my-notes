package dev.pfongkye.ideas.learn.ui

import dev.pfongkye.ideas.ai.KeyTestResult
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.learn.profile.ContentLanguage
import dev.pfongkye.ideas.learn.profile.LearnAvatar
import dev.pfongkye.ideas.learn.profile.LearnerKind
import dev.pfongkye.ideas.learn.settings.CloudAllowed
import dev.pfongkye.ideas.learn.settings.LearnAiDecision
import dev.pfongkye.ideas.learn.settings.LearnProvider
import dev.pfongkye.ideas.learn.settings.LearnStep
import dev.pfongkye.ideas.learn.settings.LearningDefaults
import dev.pfongkye.ideas.learn.settings.ModulePrivacy
import dev.pfongkye.ideas.ui.BrowserState

data class LearnProfileItem(
    val id: String,
    val name: String,
    val avatar: LearnAvatar,
    val kind: LearnerKind,
    val level: String,
    val language: ContentLanguage,
)

/** The profile form. [profileId] is null when a profile is being created. */
data class LearnEditorState(val profileId: String?)

/** One step row of the settings screen. [status] is the answer of `LearnAiGate` for the active profile. */
data class LearnStepUi(
    val step: LearnStep,
    val provider: LearnProvider,
    val model: String,
    /** Recommended ids for the chosen provider, best first. */
    val recommended: List<String>,
    val status: LearnAiDecision,
)

/** The dialog before the first cloud use of a provider (R27.2). [costUsd] is null when the price is unknown. */
data class LearnFirstUseUi(val step: LearnStep, val provider: Provider, val model: String, val costUsd: Double?)

/** Settings of the active profile. */
data class LearnSettingsUi(
    val privacy: ModulePrivacy,
    val cloud: CloudAllowed,
    val globalOnDeviceOnly: Boolean,
    val steps: List<LearnStepUi>,
    val defaults: LearningDefaults,
)

data class LearnState(
    val loaded: Boolean = false,
    val profiles: List<LearnProfileItem> = emptyList(),
    val activeId: String? = null,
    val editor: LearnEditorState? = null,
    val settings: LearnSettingsUi? = null,
    /** Only whether a key exists. A saved key is never exposed to the UI. */
    val keySaved: Map<Provider, Boolean> = Provider.entries.associateWith { false },
    val keyTest: Map<Provider, KeyTestResult> = emptyMap(),
    val keyTesting: Set<Provider> = emptySet(),
    /** Set while the "Allow cloud" confirmation is open (global switch on). */
    val confirmAllowCloud: Boolean = false,
    val firstUse: LearnFirstUseUi? = null,
    val browser: BrowserState? = null,
    /** Number of keys the last "Copy keys from Notes" copied, or null before the first tap. */
    val copiedKeys: Int? = null,
    val dataDeleted: Boolean = false,
    /** True while the learning defaults edit screen is open. */
    val editingDefaults: Boolean = false,
    /** True when the last save or reset of the defaults was refused by the parent gate. */
    val defaultsDenied: Boolean = false,
) {
    val active: LearnProfileItem? get() = profiles.firstOrNull { it.id == activeId }

    /** True on the picker and the home. False on the profile form, where the bottom bar is hidden. */
    val atTopLevel: Boolean get() = editor == null
}

/** Everything the Learn screens can change, so the composables stay free of view models. */
class LearnActions(
    val onSelectProfile: (String) -> Unit = {},
    val onSwitchProfile: () -> Unit = {},
    val onNewProfile: () -> Unit = {},
    val onEditProfile: (String) -> Unit = {},
    val onCancelEditor: () -> Unit = {},
    val onSaveProfile: (id: String?, name: String, kind: LearnerKind, level: String, language: ContentLanguage, avatar: LearnAvatar) -> Unit =
        { _, _, _, _, _, _ -> },
    val onDeleteProfile: (String) -> Unit = {},
    val onOpenSettings: () -> Unit = {},
    val onAddSource: () -> Unit = {},
)

class LearnSettingsActions(
    val onBack: () -> Unit = {},
    val onSelectProfile: (String) -> Unit = {},
    val onPrivacy: (ModulePrivacy) -> Unit = {},
    val onConfirmAllowCloud: () -> Unit = {},
    val onDismissAllowCloud: () -> Unit = {},
    val onStepProvider: (LearnStep, LearnProvider) -> Unit = { _, _ -> },
    val onStepModel: (LearnStep, String) -> Unit = { _, _ -> },
    val onBrowse: (LearnStep) -> Unit = {},
    val onBrowserQuery: (String) -> Unit = {},
    val onBrowserRefresh: () -> Unit = {},
    val onBrowserClose: () -> Unit = {},
    val onPickBrowserModel: (String) -> Unit = {},
    val onReviewFirstUse: (LearnStep) -> Unit = {},
    val onConfirmFirstUse: () -> Unit = {},
    val onDismissFirstUse: () -> Unit = {},
    val onSaveKey: (Provider, String) -> Unit = { _, _ -> },
    val onRemoveKey: (Provider) -> Unit = {},
    val onTestKey: (Provider) -> Unit = {},
    val onCopyKeys: () -> Unit = {},
    val onDeleteAll: () -> Unit = {},
    val onEditDefaults: () -> Unit = {},
    val onCloseDefaults: () -> Unit = {},
    val onSaveDefaults: (LearningDefaults) -> Unit = {},
    val onResetDefaults: () -> Unit = {},
)
