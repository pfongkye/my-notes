package dev.pfongkye.ideas.ai.ondevice

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.take

/**
 * The only file that touches LiteRT-LM. The native libraries do not load under Robolectric, so this
 * class is not covered by JVM tests: it is checked by running the benchmark on a device.
 */
class LiteRtLmEngineFactory : LlmEngineFactory {
    override fun load(modelPath: String, backend: BenchmarkBackend, cacheDir: String): LlmEngine {
        val litertBackend = when (backend) {
            BenchmarkBackend.GPU -> Backend.GPU()
            BenchmarkBackend.CPU -> Backend.CPU()
        }
        val engine = Engine(EngineConfig(modelPath = modelPath, backend = litertBackend, cacheDir = cacheDir))
        try {
            engine.initialize()
        } catch (e: Throwable) {
            engine.close()
            throw e
        }
        return LiteRtLmEngine(engine)
    }
}

private class LiteRtLmEngine(private val engine: Engine) : LlmEngine {
    override suspend fun generate(prompt: String, maxChunks: Int, onChunk: (String) -> Unit) {
        val conversation: Conversation = engine.createConversation()
        try {
            try {
                conversation.sendMessageAsync(prompt).take(maxChunks).collect { message -> onChunk(message.toString()) }
            } catch (e: CancellationException) {
                stopGeneration(conversation)
                throw e
            }
            // Taking fewer chunks than the reply has leaves the model generating, so stop it before closing.
            if (conversation.isAlive) stopGeneration(conversation)
        } finally {
            conversation.close()
        }
    }

    /** Stopping a conversation that already ended can throw, and that is harmless. */
    private fun stopGeneration(conversation: Conversation) {
        try {
            conversation.cancelProcess()
        } catch (_: Exception) {
        }
    }

    override fun close() = engine.close()
}

/**
 * Loads a model with audio input, as the Google AI Edge Gallery does for Gemma: CPU backend for text
 * and CPU for the audio encoder. Each clip is sent as WAV bytes followed by the prompt text.
 */
class LiteRtLmSpeechEngineFactory : SpeechEngineFactory {
    override fun load(modelPath: String, cacheDir: String): SpeechEngine {
        val engine = Engine(
            EngineConfig(modelPath = modelPath, backend = Backend.CPU(), audioBackend = Backend.CPU(), cacheDir = cacheDir),
        )
        try {
            engine.initialize()
        } catch (e: Throwable) {
            engine.close()
            throw e
        }
        return LiteRtLmSpeechEngine(engine)
    }
}

private class LiteRtLmSpeechEngine(private val engine: Engine) : SpeechEngine {
    override suspend fun transcribe(wav: ByteArray, prompt: String): String {
        // A fresh conversation per clip, so clips do not see each other's text.
        val conversation = engine.createConversation()
        try {
            val reply = StringBuilder()
            try {
                conversation.sendMessageAsync(Contents.of(Content.AudioBytes(wav), Content.Text(prompt)))
                    .collect { message -> reply.append(message.toString()) }
            } catch (e: CancellationException) {
                try {
                    conversation.cancelProcess()
                } catch (_: Exception) {
                }
                throw e
            }
            return reply.toString()
        } finally {
            conversation.close()
        }
    }

    override fun close() = engine.close()
}
