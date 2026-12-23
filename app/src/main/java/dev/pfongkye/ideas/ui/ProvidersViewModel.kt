package dev.pfongkye.ideas.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.KeyTestResult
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

    private val _state = MutableStateFlow(read())
    val state: StateFlow<ProvidersUiState> = _state.asStateFlow()

    init {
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
                needsChoice = capability == Capability.FORM_FILLING && !settings.hasChosenMode(capability) && !container.onDeviceModelReady(),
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
        )
    }
}
