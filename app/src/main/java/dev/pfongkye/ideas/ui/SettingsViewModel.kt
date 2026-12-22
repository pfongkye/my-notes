package dev.pfongkye.ideas.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.ai.ondevice.ImageSizing
import dev.pfongkye.ideas.ai.Provider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class CapabilityState(val mode: ProcessingMode, val provider: Provider, val model: String)

/** An installed model that can read images. */
data class ImageModelOption(val id: String, val name: String)

data class SettingsUiState(
    val onDeviceOnly: Boolean,
    val speechToText: CapabilityState,
    val structuring: CapabilityState,
    val imageReading: CapabilityState,
    /** Only whether a key exists. A saved key is never exposed to the UI. */
    val keySaved: Map<Provider, Boolean>,
    /** True when a model that can transcribe is installed, so the on-device option can run. */
    val onDeviceSpeechReady: Boolean = false,
    /** True when a model that can structure text and read images is installed. */
    val onDeviceModelReady: Boolean = false,
    /** True when an installed model can read images. Checked apart from [onDeviceModelReady]. */
    val onDeviceImageReady: Boolean = onDeviceModelReady,
    /** Installed models the user can pick for on-device image reading. */
    val imageModels: List<ImageModelOption> = emptyList(),
    /** The chosen model id, or null for automatic. Already null when the chosen model is no longer installed. */
    val imageModelChoice: String? = null,
    val pdfPages: Int = ImageSizing.MAX_PDF_PAGES,
    /** Bumped when a model name is reset, so the text field reloads the default. */
    val resetCount: Int = 0,
) {
    fun of(capability: Capability) = when (capability) {
        Capability.SPEECH_TO_TEXT -> speechToText
        Capability.STRUCTURING -> structuring
        Capability.IMAGE_READING -> imageReading
    }

    /** Whether the on-device option of [capability] has an installed model to run. */
    fun onDeviceReady(capability: Capability) =
        when (capability) {
            Capability.SPEECH_TO_TEXT -> onDeviceSpeechReady
            Capability.STRUCTURING -> onDeviceModelReady
            Capability.IMAGE_READING -> onDeviceImageReady
        }
}

private val PRINTABLE_ASCII = 0x21..0x7E

class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as IdeasApp).container
    private val settings = container.settings
    private val secrets = container.secrets

    private val _state = MutableStateFlow(read(0))
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    fun setOnDeviceOnly(value: Boolean) {
        settings.onDeviceOnly = value
        refresh()
        runWaitingCaptures()
    }

    fun setMode(capability: Capability, mode: ProcessingMode) {
        settings.setMode(capability, mode)
        refresh()
        runWaitingCaptures()
    }

    /** null means "Automatique". */
    fun setImageModel(id: String?) {
        settings.onDeviceImageModelId = id
        refresh()
    }

    fun setPdfPages(pages: Int) {
        settings.pdfPagesOnDevice = pages
        refresh()
    }

    /** Captures that waited for a setting get another run. Running ones are left alone. */
    private fun runWaitingCaptures() {
        viewModelScope.launch { container.captures.enqueuePending() }
    }

    /** Re-reads the state, for example after a model was installed on the AI models screen. */
    fun refresh() = refresh(bumpReset = false)

    fun setProvider(capability: Capability, provider: Provider) {
        settings.setProvider(capability, provider)
        refresh()
    }

    /** Does not refresh, so the text field keeps what the user is typing. Blank is ignored here. */
    fun setModel(capability: Capability, model: String) {
        if (model.isBlank()) return
        settings.setModel(capability, settings.provider(capability), model)
    }

    fun resetModel(capability: Capability) {
        settings.setModel(capability, settings.provider(capability), "")
        refresh(bumpReset = true)
    }

    fun saveKey(provider: Provider, key: String) {
        val trimmed = key.trim()
        if (trimmed.isEmpty() || !trimmed.all { it.code in PRINTABLE_ASCII }) return
        secrets.set(provider, trimmed)
        refresh()
    }

    fun removeKey(provider: Provider) {
        secrets.clear(provider)
        refresh()
    }

    private fun refresh(bumpReset: Boolean) {
        _state.value = read(_state.value.resetCount + if (bumpReset) 1 else 0)
    }

    private fun read(resetCount: Int): SettingsUiState {
        val imageModels = container.onDeviceImageModels()
        return SettingsUiState(
            onDeviceOnly = settings.onDeviceOnly,
            speechToText = capabilityState(Capability.SPEECH_TO_TEXT),
            structuring = capabilityState(Capability.STRUCTURING),
            imageReading = capabilityState(Capability.IMAGE_READING),
            keySaved = Provider.entries.associateWith { secrets.has(it) },
            onDeviceSpeechReady = container.onDeviceSpeechReady(),
            onDeviceModelReady = container.onDeviceModelReady(),
            onDeviceImageReady = imageModels.isNotEmpty(),
            imageModels = imageModels.map { ImageModelOption(it.id, it.displayName) },
            imageModelChoice = settings.onDeviceImageModelId?.takeIf { id -> imageModels.any { it.id == id } },
            pdfPages = settings.pdfPagesOnDevice,
            resetCount = resetCount,
        )
    }

    private fun capabilityState(capability: Capability): CapabilityState {
        val provider = settings.provider(capability)
        return CapabilityState(settings.mode(capability), provider, settings.model(capability, provider))
    }
}
