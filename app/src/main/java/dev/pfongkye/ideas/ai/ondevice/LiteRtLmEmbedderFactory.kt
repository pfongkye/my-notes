package dev.pfongkye.ideas.ai.ondevice

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.EmbeddingEngine
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.EmbeddingOptions
import com.google.ai.edge.litertlm.InputData

/**
 * Loads an embedding model with `EmbeddingEngine`, which LiteRT-LM 0.20.1 already ships (read with javap, see
 * docs/decisions.md). Text only, CPU backend, vectors L2-normalised by the engine. The native libraries do not load
 * under Robolectric, so this class is not covered by JVM tests. Not verified on a device.
 */
class LiteRtLmEmbedderFactory : OnDeviceEmbedderFactory {
    override fun load(modelPath: String, cacheDir: String): OnDeviceEmbedder {
        val engine = EmbeddingEngine(EmbeddingEngineConfig(modelPath = modelPath, backend = Backend.CPU(), cacheDir = cacheDir))
        try {
            engine.initialize()
        } catch (e: Throwable) {
            engine.close()
            throw e
        }
        return LiteRtLmEmbedder(engine)
    }
}

private class LiteRtLmEmbedder(private val engine: EmbeddingEngine) : OnDeviceEmbedder {
    override fun embed(texts: List<String>): List<FloatArray> =
        engine.computeEmbeddingBatch(texts.map { listOf<InputData>(InputData.Text(it)) }, EmbeddingOptions(normalize = true))
            .map { it.embedding }

    override fun close() = engine.close()
}
