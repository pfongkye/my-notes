package dev.pfongkye.ideas.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pfongkye.ideas.AppContainer
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.ai.ondevice.BenchmarkResult
import dev.pfongkye.ideas.ai.ondevice.CatalogueModel
import dev.pfongkye.ideas.ai.ondevice.DeviceInfo
import dev.pfongkye.ideas.ai.ondevice.DownloadStatus
import dev.pfongkye.ideas.ai.ondevice.ModelBenchmarkService
import dev.pfongkye.ideas.ai.ondevice.ModelFileState
import dev.pfongkye.ideas.ai.ondevice.OnDeviceSpeechPolicy
import dev.pfongkye.ideas.ai.ondevice.RunningBenchmark
import dev.pfongkye.ideas.ai.ondevice.TestCapture
import dev.pfongkye.ideas.ai.ondevice.TestTranscriptionService
import dev.pfongkye.ideas.ai.ondevice.TestTranscriptionState
import dev.pfongkye.ideas.ai.ondevice.ThermalLevel
import dev.pfongkye.ideas.ai.ondevice.succeeded
import dev.pfongkye.ideas.data.MediaKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ModelRow(
    val model: CatalogueModel,
    val file: ModelFileState,
    val download: DownloadStatus,
    val licenseAccepted: Boolean,
    val benchmark: BenchmarkResult?,
    val lacksRam: Boolean,
)

data class ModelsUiState(
    val rows: List<ModelRow> = emptyList(),
    val usedBytes: Long = 0,
    val freeBytes: Long = 0,
    val totalRamBytes: Long = 0,
    val availableRamBytes: Long = 0,
    val thermal: ThermalLevel = ThermalLevel.NONE,
    val tokenSaved: Boolean = false,
    val allowMobileData: Boolean = false,
    val benchmarkRunning: RunningBenchmark? = null,
    /** True when an installed model can transcribe, so the test can run. */
    val testReady: Boolean = false,
    /** Installed models that can transcribe, the choices for the test. */
    val testModels: List<CatalogueModel> = emptyList(),
    /** Voice captures, newest first. */
    val testCaptures: List<TestCapture> = emptyList(),
    val transcription: TestTranscriptionState = TestTranscriptionState.Idle,
)

/** The display name of a model by id, or the id itself when it is no longer listed. */
fun ModelsUiState.modelName(id: String): String = rows.firstOrNull { it.model.id == id }?.model?.displayName ?: id

/** Drives the AI models screen: download, delete, benchmark. Does not touch the processing pipeline. */
class ModelsViewModel(application: Application) : AndroidViewModel(application) {
    private val container: AppContainer = (application as IdeasApp).container
    private val catalogue = container.modelCatalogue
    private val store = container.modelStore
    private val settings = container.settings

    /** Bumped after changes that no flow reports: deleting, saving a token, a finished benchmark. */
    private val version = MutableStateFlow(0)

    val state: StateFlow<ModelsUiState> = combine(
        catalogue.models.map { model -> container.modelDownloads.status(model.id).map { model.id to it } }
            .let { flows -> if (flows.isEmpty()) flowOf(emptyList()) else combine(flows) { it.toList() } },
        container.modelBenchmarkRunner.running,
        version,
        container.captures.observeCaptures(),
        container.testTranscription.state,
    ) { statuses, running, _, captures, transcription ->
        val byId = statuses.toMap()
        val rows = catalogue.models.map { model ->
            val benchmark = container.modelBenchmarkRunner.lastResult(model.id)
            ModelRow(
                model = model,
                file = store.state(model),
                download = byId[model.id] ?: DownloadStatus.Idle,
                licenseAccepted = settings.licenseAccepted(model.id),
                benchmark = benchmark,
                lacksRam = DeviceInfo.lacksRam(container.deviceProbe.totalRamBytes, model.minRamGb, benchmark.succeeded),
            )
        }
        ModelsUiState(
            rows = rows,
            usedBytes = store.totalUsedBytes(),
            freeBytes = container.deviceProbe.freeStorageBytes(store.root),
            totalRamBytes = container.deviceProbe.totalRamBytes,
            availableRamBytes = container.deviceProbe.availableRamBytes,
            thermal = DeviceInfo.thermalLevel(container.deviceProbe.thermalStatus),
            tokenSaved = !container.secrets.getNamed(AppContainer.HF_TOKEN_NAME).isNullOrBlank(),
            allowMobileData = settings.allowMobileData,
            benchmarkRunning = running,
            testReady = container.onDeviceSpeechReady(),
            testModels = OnDeviceSpeechPolicy.installedAudioModels(catalogue, store::isInstalled),
            testCaptures = captures
                .mapNotNull { c -> c.media.firstOrNull { it.kind == MediaKind.AUDIO }?.let { TestCapture(c.capture.id, c.capture.createdAt, it.durationMs) } }
                .take(MAX_TEST_CAPTURES),
            transcription = transcription,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ModelsUiState())

    fun download(model: CatalogueModel) = container.modelDownloads.start(model.id)

    fun cancelDownload(model: CatalogueModel) {
        container.modelDownloads.cancel(model.id)
        version.value++
    }

    /** Removes the installed file and any partial download of one model, and stops a running download. */
    fun delete(model: CatalogueModel) {
        container.modelDownloads.cancel(model.id)
        if (container.modelBenchmarkRunner.running.value?.modelId == model.id) cancelBenchmark()
        if (container.testTranscription.state.value is TestTranscriptionState.Running) cancelTestTranscription()
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                store.delete(model)
                settings.setLastBenchmarkJson(model.id, null)
            }
            version.value++
        }
    }

    fun deleteAll() {
        if (container.modelBenchmarkRunner.running.value != null) cancelBenchmark()
        if (container.testTranscription.state.value is TestTranscriptionState.Running) cancelTestTranscription()
        catalogue.models.forEach { container.modelDownloads.cancel(it.id) }
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                store.deleteAll()
                catalogue.models.forEach { settings.setLastBenchmarkJson(it.id, null) }
            }
            version.value++
        }
    }

    fun setLicenseAccepted(model: CatalogueModel, accepted: Boolean) {
        settings.setLicenseAccepted(model.id, accepted)
        version.value++
    }

    fun saveToken(token: String) {
        val trimmed = token.trim()
        if (trimmed.isEmpty() || !trimmed.all { it.code in 0x21..0x7E }) return
        container.secrets.setNamed(AppContainer.HF_TOKEN_NAME, trimmed)
        version.value++
    }

    fun removeToken() {
        container.secrets.clearNamed(AppContainer.HF_TOKEN_NAME)
        version.value++
    }

    fun setAllowMobileData(value: Boolean) {
        settings.allowMobileData = value
        version.value++
    }

    fun testTranscribe(captureId: String, modelId: String) = TestTranscriptionService.start(getApplication(), captureId, modelId)

    fun cancelTestTranscription() = TestTranscriptionService.cancel(getApplication())

    fun clearTestTranscription() = container.testTranscription.clear()

    fun benchmark(model: CatalogueModel) = ModelBenchmarkService.start(getApplication(), model.id)

    fun cancelBenchmark() = ModelBenchmarkService.cancel(getApplication())

    private companion object {
        const val MAX_TEST_CAPTURES = 10
    }
}
