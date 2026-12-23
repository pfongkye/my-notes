package dev.pfongkye.ideas.ai.ondevice

import dev.pfongkye.ideas.ai.AiException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * A loaded multimodal model. All steps of one capture (transcription, image reading, structuring) use the
 * same instance, so the multi-GB model is loaded once. Closing it releases the native memory.
 */
interface OnDeviceEngine : AutoCloseable {
    /** Transcribes one short clip given as a WAV file in memory. Returns the raw model reply. */
    suspend fun transcribe(wav: ByteArray, prompt: String): String

    /** Sends a text-only prompt in a fresh conversation (structuring). Returns the raw model reply. */
    suspend fun generate(prompt: String): String

    /**
     * Like [generate], with the reply constrained to the JSON [schema] (constrained decoding), so it cannot be
     * malformed. Engines without it answer as [generate] does. Not verified on a device.
     */
    suspend fun generateJson(prompt: String, schema: String): String = generate(prompt)

    /** Sends one encoded image (PNG or JPEG bytes) followed by [prompt] in a fresh conversation. Returns the raw reply. */
    suspend fun readImage(image: ByteArray, prompt: String): String
}

/** The seam to LiteRT-LM for the capture steps, like [LlmEngineFactory] for the benchmark. Tests use a fake. */
fun interface OnDeviceEngineFactory {
    /** Loads the model with audio and image input. Blocking and slow (seconds). */
    fun load(modelPath: String, cacheDir: String): OnDeviceEngine
}

/** Pure choices of the on-device model for steps other than transcription. */
object OnDeviceModelPolicy {
    /**
     * The model for structuring and image reading: the first installed LiteRT-LM text+image model,
     * models that also take audio first so that a capture with voice uses the same model, and so the
     * same loaded engine, for every step.
     */
    fun pickModel(catalogue: ModelCatalogue, isInstalled: (CatalogueModel) -> Boolean): CatalogueModel? =
        catalogue.models
            .filter { it.runtime == ModelRuntime.LITERT_LM && it.task == ModelTask.TEXT_IMAGE && isInstalled(it) }
            .sortedByDescending { it.supportsAudio }
            .firstOrNull()

    /** The installed models that can be chosen for image reading, in catalogue order. */
    fun imageModels(catalogue: ModelCatalogue, isInstalled: (CatalogueModel) -> Boolean): List<CatalogueModel> =
        catalogue.models.filter { it.runtime == ModelRuntime.LITERT_LM && it.task == ModelTask.TEXT_IMAGE && isInstalled(it) }

    /**
     * The model for image reading: the one the user chose when it is still installed, else the automatic
     * pick of [pickModel]. A model that was uninstalled after being chosen silently means automatic.
     */
    fun pickImageModel(catalogue: ModelCatalogue, chosenId: String?, isInstalled: (CatalogueModel) -> Boolean): CatalogueModel? =
        chosenId?.let { id -> imageModels(catalogue, isInstalled).firstOrNull { it.id == id } }
            ?: pickModel(catalogue, isInstalled)
}

/**
 * Remembers which model file a load has started and not finished. Loading a model that does not fit can get the
 * process killed without any exception, so the mark survives a restart. It is cleared when the load ends.
 */
interface LoadMarker {
    var loadingPath: String?

    companion object {
        val None = object : LoadMarker {
            override var loadingPath: String? = null
        }
    }
}

/**
 * Owns the one loaded engine and the lock that keeps a benchmark, a test transcription and the capture
 * steps from running together (two copies of a multi-GB model would not fit). The engine stays loaded
 * between the steps of a capture and between captures, and is closed by [release] when the queue is empty.
 */
class OnDeviceRuntime(
    private val factory: OnDeviceEngineFactory,
    private val cacheDir: File,
    private val probe: DeviceProbe,
    /** The installed models, for the memory policy. A file that is not listed is judged by its size alone. */
    private val installedModels: () -> List<ModelMemoryProfile> = { emptyList() },
    private val loadMarker: LoadMarker = LoadMarker.None,
) {
    private val mutex = Mutex()
    private val beforeLoad = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    private var engine: OnDeviceEngine? = null
    private var loadedPath: String? = null

    /** Runs [block] with the engine for [modelFile], loading it first when needed. Waits for other users of the lock. */
    suspend fun <T> withEngine(modelFile: File, block: suspend (OnDeviceEngine) -> T): T = mutex.withLock {
        block(loaded(modelFile))
    }

    /**
     * Runs [block] holding the lock without loading an engine, and frees the loaded engine first so a model of
     * another kind (the embedding model) does not sit in memory next to it. Used by the embedding step.
     */
    suspend fun <T> withExclusive(block: suspend () -> T): T = mutex.withLock {
        closeEngine()
        block()
    }

    /**
     * Registers [hook] to run, under the lock, before this runtime loads an engine or a benchmark starts. The embedding
     * client uses it to free its own model, so two models are never loaded together.
     */
    fun addBeforeLoadHook(hook: () -> Unit) {
        beforeLoad += hook
    }

    private fun runBeforeLoadHooks() {
        for (hook in beforeLoad) {
            try {
                hook()
            } catch (_: Exception) {
            }
        }
    }

    /** Like [withEngine] but returns null at once when a benchmark or another transcription holds the lock. */
    suspend fun <T> tryWithEngine(modelFile: File, block: suspend (OnDeviceEngine) -> T): T? {
        if (!mutex.tryLock()) return null
        try {
            return block(loaded(modelFile))
        } finally {
            mutex.unlock()
        }
    }

    /**
     * Takes the lock for a benchmark and frees the engine's memory. Returns false when a
     * transcription holds the lock. Pair with [unlockForBenchmark].
     */
    fun tryLockForBenchmark(): Boolean {
        if (!mutex.tryLock()) return false
        runBeforeLoadHooks()
        closeEngine()
        return true
    }

    fun unlockForBenchmark() = mutex.unlock()

    /** Closes the engine unless a step or benchmark is using it. That user releases it later. */
    fun release() {
        if (!mutex.tryLock()) return
        try {
            closeEngine()
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun loaded(modelFile: File): OnDeviceEngine {
        engine?.let { if (loadedPath == modelFile.path) return it }
        runBeforeLoadHooks()
        closeEngine()
        checkMemory(modelFile)
        loadMarker.loadingPath = modelFile.path
        val fresh = try {
            withContext(Dispatchers.Default) { factory.load(modelFile.path, cacheDir.path) }
        } finally {
            loadMarker.loadingPath = null
        }
        engine = fresh
        loadedPath = modelFile.path
        return fresh
    }

    private fun checkMemory(modelFile: File) {
        val models = installedModels()
        val profile = models.firstOrNull { it.path == modelFile.path }
            ?: ModelMemoryProfile(modelFile.path, modelFile.name, modelFile.length(), null, null, readsImages = false)
        val memory = MemorySnapshot(probe.totalRamBytes, probe.availableRamBytes, probe.lowMemory)
        val interrupted = loadMarker.loadingPath
        val decision = OnDeviceMemoryPolicy.check(profile, memory, loadWasInterrupted = interrupted == modelFile.path)
        if (decision is MemoryDecision.Refused) {
            val alternative = OnDeviceMemoryPolicy.fittingAlternative(profile, models, memory, interrupted)
            throw AiException.OnDeviceLowMemory(profile.name, decision.availableBytes, decision.neededBytes, decision.reason, alternative?.name)
        }
    }

    private fun closeEngine() {
        val old = engine ?: return
        engine = null
        loadedPath = null
        try {
            old.close()
        } catch (_: Exception) {
        }
    }
}
