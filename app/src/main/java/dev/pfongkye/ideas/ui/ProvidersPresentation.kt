package dev.pfongkye.ideas.ui

import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.EmbeddingEstimate
import dev.pfongkye.ideas.ai.KeyTestResult
import dev.pfongkye.ideas.ai.ModelKnowledge
import dev.pfongkye.ideas.ai.ModelWarning
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.RecommendReason
import dev.pfongkye.ideas.ai.RecommendedModel
import dev.pfongkye.ideas.ai.openrouter.CloudModel

/** One line of a model picker. [reason] is set for a recommended model, which is listed first. */
data class PickerOption(val id: String, val name: String, val reason: RecommendReason? = null)

/** What one cloud step shows on the providers screen. A new step is a new [Capability] and one more of these. */
data class StepProviderState(
    val capability: Capability,
    val mode: ProcessingMode,
    val provider: Provider,
    val model: String,
    /** False when [provider] cannot do this step (see ProviderSupport). */
    val supported: Boolean,
    val options: List<PickerOption>,
    val warning: ModelWarning?,
    /** Voice filling only: no mode was chosen and no on-device model is installed, so the user must install one or pick a provider. */
    val needsChoice: Boolean = false,
)

/** Why the confirmation of the embedding choice cannot be given now. */
enum class EmbeddingBlock { PRIVACY_SWITCH, MISSING_KEY }

/**
 * The explicit choice before the first embedding run. [estimate] is null while the cards are counted. For the cloud
 * the text of every card is sent to [provider], so the dialog shows the numbers first and never starts anything: the
 * confirmation only records the choice (see `EmbeddingConsent`).
 */
data class EmbeddingChoiceState(
    val onDevice: Boolean,
    val provider: Provider,
    val model: String,
    val estimate: EmbeddingEstimate? = null,
    val block: EmbeddingBlock? = null,
    /** On-device only: whether an embedding model is installed. */
    val modelInstalled: Boolean = true,
)

enum class BrowserError { BLOCKED, FAILED }

/** The OpenRouter model browser. [models] are already limited to what [capability] can use. */
data class BrowserState(
    val capability: Capability,
    val models: List<CloudModel> = emptyList(),
    /** How many models fit the step before the search. */
    val total: Int = models.size,
    val query: String = "",
    val loading: Boolean = false,
    val fetchedAtMillis: Long? = null,
    val fromCache: Boolean = false,
    val refreshFailed: Boolean = false,
    val error: BrowserError? = null,
)

data class ProvidersUiState(
    val onDeviceOnly: Boolean = false,
    /** Only whether a key exists. A saved key is never exposed to the UI. */
    val keySaved: Map<Provider, Boolean> = Provider.entries.associateWith { false },
    val keyTest: Map<Provider, KeyTestResult> = emptyMap(),
    val keyTesting: Set<Provider> = emptySet(),
    val denyDataCollection: Boolean = true,
    val steps: List<StepProviderState> = emptyList(),
    val browser: BrowserState? = null,
    /** Set while the embedding choice dialog is open. */
    val embeddingChoice: EmbeddingChoiceState? = null,
    /** The background embedding of the library, shown under the embeddings step. */
    val embeddingProgress: dev.pfongkye.ideas.embedding.EmbeddingProgress = dev.pfongkye.ideas.embedding.EmbeddingProgress.Idle,
)

/** Everything the providers screen can change, so the composable stays free of view models. */
class ProvidersActions(
    val onBack: () -> Unit = {},
    val onSaveKey: (Provider, String) -> Unit = { _, _ -> },
    val onRemoveKey: (Provider) -> Unit = {},
    val onTestKey: (Provider) -> Unit = {},
    val onDenyDataCollection: (Boolean) -> Unit = {},
    val onProvider: (Capability, Provider) -> Unit = { _, _ -> },
    val onModel: (Capability, String) -> Unit = { _, _ -> },
    val onResetModel: (Capability) -> Unit = {},
    val onBrowse: (Capability) -> Unit = {},
    val onBrowserQuery: (String) -> Unit = {},
    val onBrowserRefresh: () -> Unit = {},
    val onBrowserClose: () -> Unit = {},
    val onEmbeddingReview: () -> Unit = {},
    val onEmbeddingConfirm: () -> Unit = {},
    val onEmbeddingDismiss: () -> Unit = {},
)

object ProvidersPresentation {
    /** Recommended models first, then other known ids, each id once. */
    fun pickerOptions(recommended: List<RecommendedModel>, known: List<String>): List<PickerOption> {
        val first = recommended.mapNotNull { m -> m.reasonKind?.let { PickerOption(m.id, m.name, it) } }.distinctBy { it.id }
        val seen = first.map { it.id }.toSet()
        return first + known.filter { it.isNotBlank() }.distinct().filter { it !in seen }.map { PickerOption(it, it) }
    }

    /**
     * A warning for [modelId]. A catalogue entry (OpenRouter) is exact. Otherwise the id is checked against known
     * patterns. The model stays saved either way: the app warns and never blocks.
     */
    fun warning(capability: Capability, modelId: String, catalogue: List<CloudModel>?): ModelWarning? {
        val entry = catalogue?.firstOrNull { it.id == modelId }
        return if (entry != null) ModelKnowledge.warning(capability, entry) else ModelKnowledge.warning(capability, modelId)
    }
}
