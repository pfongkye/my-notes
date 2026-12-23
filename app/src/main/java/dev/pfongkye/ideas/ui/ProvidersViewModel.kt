package dev.pfongkye.ideas.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.EmbeddingConsent
import dev.pfongkye.ideas.ai.EmbeddingEstimate
import dev.pfongkye.ideas.ai.KeyTestResult
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.ai.ProviderSupport
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.openrouter.CloudModel
import dev.pfongkye.ideas.ai.openrouter.ModelFilter
import dev.pfongkye.ideas.ai.openrouter.ModelKind
import dev.pfongkye.ideas.ai.openrouter.ModelList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private val PRINTABLE_ASCII = 0x21..0x7E

class ProvidersViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as IdeasApp).container
    private val settings = container.settings
    private val secrets = container.secrets

    /** The last OpenRouter lists read, by kind, so a chosen model can be checked against exact modalities. */
    private val catalogues = HashMap<ModelKind, List<CloudModel>>()
    private var keyTest = mapOf<Provider, KeyTestResult>()
    private var keyTesting = setOf<Provider>()
    private var browser: BrowserState? = null
    private var browserList: List<CloudModel> = emptyList()
    private var embeddingChoice: EmbeddingChoiceState? = null
    private var embeddingProgress: dev.pfongkye.ideas.embedding.EmbeddingProgress = dev.pfongkye.ideas.embedding.EmbeddingProgress.Idle

    private val _state = MutableStateFlow(read())
    val state: StateFlow<ProvidersUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            container.embeddingProgress().collect {
                embeddingProgress = it
                publish()
            }
        }
        viewModelScope.launch {
            ModelKind.entries.forEach { kind -> container.openRouterModels.cached(kind)?.let { catalogues[kind] = it.models } }
            publish()
        }
    }

    /** The actions of the screen. [onBack] leaves the screen. */
    fun actions(onBack: () -> Unit) = ProvidersActions(
        onBack = onBack,
        onSaveKey = ::saveKey,
        onRemoveKey = ::removeKey,
        onTestKey = ::testKey,
        onDenyDataCollection = ::setDenyDataCollection,
        onProvider = ::setProvider,
        onModel = ::setModel,
        onResetModel = ::resetModel,
        onBrowse = ::openBrowser,
        onBrowserQuery = ::setQuery,
        onBrowserRefresh = { loadBrowser(refresh = true) },
        onBrowserClose = ::closeBrowser,
        onEmbeddingReview = ::reviewEmbeddings,
        onEmbeddingConfirm = ::confirmEmbeddings,
        onEmbeddingDismiss = ::dismissEmbeddings,
    )

    fun saveKey(provider: Provider, key: String) {
        val trimmed = key.trim()
        if (trimmed.isEmpty() || !trimmed.all { it.code in PRINTABLE_ASCII }) return
        secrets.set(provider, trimmed)
        keyTest = keyTest - provider
        publish()
    }

    fun removeKey(provider: Provider) {
        secrets.clear(provider)
        keyTest = keyTest - provider
        publish()
    }

    fun testKey(provider: Provider) {
        if (provider in keyTesting) return
        keyTesting = keyTesting + provider
        keyTest = keyTest - provider
        publish()
        viewModelScope.launch {
            val result = try {
                container.keyTester.test(provider)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                KeyTestResult.Failed
            }
            keyTesting = keyTesting - provider
            keyTest = keyTest + (provider to result)
            publish()
        }
    }

    fun setDenyDataCollection(value: Boolean) {
        settings.openRouterDenyDataCollection = value
        publish()
    }

    fun setProvider(capability: Capability, provider: Provider) {
        settings.setProvider(capability, provider)
        publish()
    }

    /** Blank is ignored, so a half-edited field never saves an empty name. */
    fun setModel(capability: Capability, model: String) {
        val trimmed = model.trim()
        if (trimmed.isEmpty()) return
        settings.setModel(capability, settings.provider(capability), trimmed)
        publish()
    }

    /** Back to the built-in default of the step's provider. */
    fun resetModel(capability: Capability) {
        settings.setModel(capability, settings.provider(capability), "")
        publish()
    }

    /**
     * Opens the choice dialog with the number of cards and the tokens they hold. Reads the local database only: no
     * request is made and nothing is embedded.
     */
    fun reviewEmbeddings() {
        val onDevice = settings.mode(Capability.EMBEDDINGS) == ProcessingMode.ON_DEVICE
        val provider = settings.provider(Capability.EMBEDDINGS)
        val model = settings.model(Capability.EMBEDDINGS, provider)
        embeddingChoice = EmbeddingChoiceState(
            onDevice = onDevice,
            provider = provider,
            model = model,
            block = if (onDevice) null else embeddingBlock(provider),
            modelInstalled = !onDevice || container.onDeviceEmbeddingReady(),
        )
        publish()
        viewModelScope.launch {
            val lengths = try {
                container.cards.observeCards().first().map { it.card.title.length + it.card.summary.length + it.card.bodyMd.length }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            val price = if (onDevice) null else container.cloudRecommended.usdPerMillionTokens(provider, Capability.EMBEDDINGS, model)
            embeddingChoice = embeddingChoice?.copy(estimate = EmbeddingEstimate.of(lengths, price))
            publish()
        }
    }

    /** Records the choice. Starts nothing: a later step reads [IdeasApp] readiness before it embeds. */
    fun confirmEmbeddings() {
        val choice = embeddingChoice ?: return
        if (choice.block != null || choice.estimate == null) return
        settings.embeddingConsent = EmbeddingConsent.signature(settings)
        embeddingChoice = null
        publish()
    }

    fun dismissEmbeddings() {
        embeddingChoice = null
        publish()
    }

    private fun embeddingBlock(provider: Provider): EmbeddingBlock? = when {
        settings.onDeviceOnly -> EmbeddingBlock.PRIVACY_SWITCH
        !secrets.has(provider) -> EmbeddingBlock.MISSING_KEY
        else -> null
    }

    fun openBrowser(capability: Capability) {
        browser = BrowserState(capability, loading = true)
        browserList = emptyList()
        publish()
        loadBrowser(refresh = false)
    }

    fun closeBrowser() {
        browser = null
        publish()
    }

    fun setQuery(query: String) {
        browser = browser?.copy(query = query)
        publish()
    }

    private fun loadBrowser(refresh: Boolean) {
        val current = browser ?: return
        val kind = kindOf(current.capability)
        browser = current.copy(loading = true, error = null, refreshFailed = false)
        publish()
        viewModelScope.launch {
            val result = try {
                Result.success(container.openRouterModels.load(kind, refresh))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            val now = browser?.takeIf { it.capability == current.capability } ?: return@launch
            browser = result.fold(
                onSuccess = { list -> applyList(now, kind, list) },
                onFailure = { e ->
                    now.copy(loading = false, error = if (e is AiException.CloudBlocked) BrowserError.BLOCKED else BrowserError.FAILED)
                },
            )
            publish()
        }
    }

    private fun applyList(state: BrowserState, kind: ModelKind, list: ModelList): BrowserState {
        catalogues[kind] = list.models
        browserList = ModelFilter.forCapability(state.capability, list.models)
        return state.copy(
            loading = false,
            fetchedAtMillis = list.fetchedAtMillis,
            fromCache = list.fromCache,
            refreshFailed = list.refreshError != null,
        )
    }

    private fun publish() {
        _state.value = read()
    }

    private fun kindOf(capability: Capability) =
        if (capability == Capability.SPEECH_TO_TEXT) ModelKind.TRANSCRIPTION else ModelKind.TEXT

    private fun read(): ProvidersUiState {
        val steps = Capability.entries.map { capability ->
            val provider = settings.provider(capability)
            val model = settings.model(capability, provider)
            val recommended = container.cloudRecommended.forStep(provider, capability)
            val catalogue = if (provider == Provider.OPENROUTER) catalogues[kindOf(capability)] else null
            StepProviderState(
                capability = capability,
                mode = settings.mode(capability),
                provider = provider,
                model = model,
                supported = ProviderSupport.supports(provider, capability),
                options = ProvidersPresentation.pickerOptions(recommended, listOf(settings.defaultModel(capability, provider))),
                warning = ProvidersPresentation.warning(capability, model, catalogue),
                needsChoice = when (capability) {
                    Capability.FORM_FILLING, Capability.ANSWERING -> !settings.hasChosenMode(capability) && !container.onDeviceModelReady()
                    Capability.EMBEDDINGS -> !EmbeddingConsent.isConfirmed(settings, settings.embeddingConsent)
                    else -> false
                },
            )
        }
        val shown = browser?.let { it.copy(models = ModelFilter.search(browserList, it.query), total = browserList.size) }
        return ProvidersUiState(
            onDeviceOnly = settings.onDeviceOnly,
            keySaved = Provider.entries.associateWith { secrets.has(it) },
            keyTest = keyTest,
            keyTesting = keyTesting,
            denyDataCollection = settings.openRouterDenyDataCollection,
            steps = steps,
            browser = shown,
            embeddingChoice = embeddingChoice,
            embeddingProgress = embeddingProgress,
        )
    }
}
