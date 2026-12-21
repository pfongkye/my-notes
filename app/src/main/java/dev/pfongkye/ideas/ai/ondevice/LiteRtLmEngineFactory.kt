package dev.pfongkye.ideas.ai.ondevice

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ResponseFormat
import dev.pfongkye.ideas.ai.AiException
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
 * Loads a model for every on-device step, as the Google AI Edge Gallery does for Gemma: CPU backend for
 * text and for the audio encoder, GPU for the vision encoder (the Gallery notes it must be GPU for
 * Gemma 3n). The context is [MAX_NUM_TOKENS] tokens: the structuring prompt plus a long transcript plus the
 * reply. Not verified on a device.
 */
class LiteRtLmOnDeviceEngineFactory : OnDeviceEngineFactory {
    /**
     * Speech and structuring must keep working on a phone whose GPU cannot run the vision encoder, so a
     * failed load with vision is retried without it. Image reading then fails with a clear error.
     */
    override fun load(modelPath: String, cacheDir: String): OnDeviceEngine {
        val withVision = try {
            create(modelPath, cacheDir, Backend.GPU())
        } catch (_: Exception) {
            null
        }
        return LiteRtLmOnDeviceEngine(withVision ?: create(modelPath, cacheDir, null), visionAvailable = withVision != null)
    }

    private fun create(modelPath: String, cacheDir: String, visionBackend: Backend?): Engine {
        val engine = Engine(
            EngineConfig(
                modelPath = modelPath,
                backend = Backend.CPU(),
                visionBackend = visionBackend,
                audioBackend = Backend.CPU(),
                maxNumTokens = MAX_NUM_TOKENS,
                cacheDir = cacheDir,
            ),
        )
        try {
            engine.initialize()
        } catch (e: Throwable) {
            engine.close()
            throw e
        }
        return engine
    }

    companion object {
        const val MAX_NUM_TOKENS = 8192
    }
}

private class LiteRtLmOnDeviceEngine(private val engine: Engine, private val visionAvailable: Boolean) : OnDeviceEngine {
    override suspend fun transcribe(wav: ByteArray, prompt: String): String =
        converse(Contents.of(Content.AudioBytes(wav), Content.Text(prompt)))

    override suspend fun generate(prompt: String): String = converse(Contents.of(Content.Text(prompt)))

    /** Constrained decoding with [ResponseFormat.json]: the conversation must be created with enableResponseFormat. */
    override suspend fun generateJson(prompt: String, schema: String): String =
        converse(Contents.of(Content.Text(prompt)), ResponseFormat.json(schema))

    override suspend fun readImage(image: ByteArray, prompt: String): String {
        if (!visionAvailable) throw AiException.OnDeviceVisionUnavailable()
        return converse(Contents.of(Content.ImageBytes(image), Content.Text(prompt)))
    }

    /** A fresh conversation per request, so requests do not see each other's text. */
    private suspend fun converse(contents: Contents, format: ResponseFormat? = null): String {
        val conversation = if (format == null) engine.createConversation() else engine.createConversation(ConversationConfig(enableResponseFormat = true))
        try {
            val reply = StringBuilder()
            try {
                (if (format == null) conversation.sendMessageAsync(contents) else conversation.sendMessageAsync(contents, responseFormat = format)).collect { message -> reply.append(message.toString()) }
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
