package dev.pfongkye.ideas.ai.ondevice

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.EmbeddingClient
import dev.pfongkye.ideas.ai.EmbeddingLimits
import dev.pfongkye.ideas.ai.EmbeddingResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** A loaded embedding model. Blocking and slow, so callers use it off the main thread. */
interface OnDeviceEmbedder : AutoCloseable {
    /** One L2-normalised vector per text, in order. */
    fun embed(texts: List<String>): List<FloatArray>
}

/** The seam to LiteRT-LM for embeddings. Tests use a fake: the native libraries do not load on the JVM. */
fun interface OnDeviceEmbedderFactory {
    fun load(modelPath: String, cacheDir: String): OnDeviceEmbedder
}

/**
 * The lock the on-device models share (see [OnDeviceRuntime]). The embedding model and the language model must not be
 * loaded together, so an embedding batch runs inside it.
 */
interface ModelLock {
    suspend fun <T> run(block: suspend () -> T): T

    /** No shared lock: the client's own lock only. */
    object None : ModelLock {
        override suspend fun <T> run(block: suspend () -> T): T = block()
    }
}

/** Pure choice of the on-device embedding model. */
object OnDeviceEmbeddingPolicy {
    fun pickModel(catalogue: ModelCatalogue, isInstalled: (CatalogueModel) -> Boolean): CatalogueModel? =
        catalogue.models.firstOrNull { it.runtime == ModelRuntime.LITERT_LM && it.task == ModelTask.EMBEDDINGS && isInstalled(it) }
}

/**
 * Embeddings with an installed LiteRT-LM embedding model. Throws [AiException.ModelNotInstalled] when none is
 * installed, never falls back to the cloud, and makes no network request. The loaded model is kept for the next call
 * and freed by [release].
 */
class OnDeviceEmbeddingClient(
    private val catalogue: ModelCatalogue,
    private val store: ModelStore,
    private val factory: OnDeviceEmbedderFactory,
    private val cacheDir: File,
    private val modelLock: ModelLock = ModelLock.None,
) : EmbeddingClient {
    private val lock = Mutex()
    private var loaded: Pair<String, OnDeviceEmbedder>? = null

    override suspend fun embed(texts: List<String>): EmbeddingResult {
        if (texts.isEmpty()) return EmbeddingResult(emptyList(), tokens = null)
        val model = OnDeviceEmbeddingPolicy.pickModel(catalogue, store::isInstalled)
            ?: throw AiException.ModelNotInstalled(Capability.EMBEDDINGS)
        val clipped = texts.map { EmbeddingLimits.clip(it) }
        return modelLock.run {
            lock.withLock {
                withContext(Dispatchers.Default) {
                    val embedder = embedderFor(model)
                    EmbeddingResult(EmbeddingLimits.check(embedder.embed(clipped), texts.size, "The on-device model"), tokens = null)
                }
            }
        }
    }

    private fun embedderFor(model: CatalogueModel): OnDeviceEmbedder {
        loaded?.takeIf { it.first == model.id }?.let { return it.second }
        release()
        val embedder = try {
            factory.load(store.installedFile(model).absolutePath, cacheDir.absolutePath)
        } catch (e: Exception) {
            throw AiException.Unexpected(IllegalStateException("The on-device embedding model could not be loaded: ${e.javaClass.simpleName}"))
        }
        loaded = model.id to embedder
        return embedder
    }

    /** Frees the loaded model. */
    fun release() {
        loaded?.second?.close()
        loaded = null
    }
}
