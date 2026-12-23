package dev.pfongkye.ideas.ai

import dev.pfongkye.ideas.ai.gemini.GeminiAnswerer
import dev.pfongkye.ideas.ai.gemini.GeminiEmbeddingClient
import dev.pfongkye.ideas.ai.gemini.GeminiFormFiller
import dev.pfongkye.ideas.ai.gemini.GeminiImageReader
import dev.pfongkye.ideas.ai.gemini.GeminiSpeechToText
import dev.pfongkye.ideas.ai.gemini.GeminiStructurer
import dev.pfongkye.ideas.ai.openai.OpenAiAnswerer
import dev.pfongkye.ideas.ai.openai.OpenAiEmbeddingClient
import dev.pfongkye.ideas.ai.openai.OpenAiFormFiller
import dev.pfongkye.ideas.ai.openai.OpenAiImageReader
import dev.pfongkye.ideas.ai.openai.OpenAiSpeechToText
import dev.pfongkye.ideas.ai.openai.OpenAiStructurer
import dev.pfongkye.ideas.ai.ondevice.AudioDecoder
import dev.pfongkye.ideas.ai.openrouter.OpenRouterAnswerer
import dev.pfongkye.ideas.ai.openrouter.OpenRouterEmbeddingClient
import dev.pfongkye.ideas.ai.openrouter.OpenRouterFormFiller
import dev.pfongkye.ideas.ai.openrouter.OpenRouterImageReader
import dev.pfongkye.ideas.ai.openrouter.OpenRouterSpeechToText
import dev.pfongkye.ideas.ai.openrouter.OpenRouterStructurer

interface ProviderRegistry {
    /**
     * Each step returns its on-device implementation when it is set to run on the device. That implementation
     * throws [AiException.ModelNotInstalled] when no model is installed. Never falls back to the cloud.
     */
    fun speechToText(): SpeechToText

    fun structurer(): Structurer

    fun imageReader(): ImageReader

    /** Voice filling of PDF forms. Used by the PDF editor, not by the capture pipeline. */
    fun formFiller(): FormFiller

    /** Embeddings for search by meaning. Used by the search index, not by the capture pipeline. */
    fun embeddingClient(): EmbeddingClient

    /** Answers a question from a few cards (Ask my ideas). Used by the Ask screen, not by the capture pipeline. */
    fun answerer(): Answerer
}

/** Picks the implementation from the settings at call time. Never falls back to the cloud silently. */
class SettingsProviderRegistry(
    private val config: AiConfig,
    private val gateway: CloudGateway,
    private val prompts: PromptLoader,
    private val onDeviceSpeechToText: SpeechToText,
    private val onDeviceStructurer: Structurer,
    private val onDeviceImageReader: ImageReader,
    private val audioDecoder: AudioDecoder,
    private val onDeviceFormFiller: FormFiller = UnavailableFormFiller,
    private val onDeviceEmbeddingClient: EmbeddingClient = UnavailableEmbeddingClient,
    private val onDeviceAnswerer: Answerer = UnavailableAnswerer,
) : ProviderRegistry {
    override fun speechToText(): SpeechToText {
        if (config.mode(Capability.SPEECH_TO_TEXT) == ProcessingMode.ON_DEVICE) return onDeviceSpeechToText
        return when (config.provider(Capability.SPEECH_TO_TEXT)) {
            Provider.GEMINI -> GeminiSpeechToText(gateway, config, prompts)
            Provider.OPENAI -> OpenAiSpeechToText(gateway, config)
            Provider.OPENROUTER -> OpenRouterSpeechToText(gateway, config, audioDecoder)
        }
    }

    override fun structurer(): Structurer {
        if (config.mode(Capability.STRUCTURING) == ProcessingMode.ON_DEVICE) return onDeviceStructurer
        return when (config.provider(Capability.STRUCTURING)) {
            Provider.GEMINI -> GeminiStructurer(gateway, config, prompts)
            Provider.OPENAI -> OpenAiStructurer(gateway, config, prompts)
            Provider.OPENROUTER -> OpenRouterStructurer(gateway, config, prompts)
        }
    }

    override fun imageReader(): ImageReader {
        if (config.mode(Capability.IMAGE_READING) == ProcessingMode.ON_DEVICE) return onDeviceImageReader
        return when (config.provider(Capability.IMAGE_READING)) {
            Provider.GEMINI -> GeminiImageReader(gateway, config, prompts)
            Provider.OPENAI -> OpenAiImageReader(gateway, config, prompts)
            Provider.OPENROUTER -> OpenRouterImageReader(gateway, config, prompts)
        }
    }

    override fun formFiller(): FormFiller {
        if (config.mode(Capability.FORM_FILLING) == ProcessingMode.ON_DEVICE) return onDeviceFormFiller
        return when (config.provider(Capability.FORM_FILLING)) {
            Provider.GEMINI -> GeminiFormFiller(gateway, config, prompts)
            Provider.OPENAI -> OpenAiFormFiller(gateway, config, prompts)
            Provider.OPENROUTER -> OpenRouterFormFiller(gateway, config, prompts)
        }
    }

    override fun embeddingClient(): EmbeddingClient {
        if (config.mode(Capability.EMBEDDINGS) == ProcessingMode.ON_DEVICE) return onDeviceEmbeddingClient
        return when (config.provider(Capability.EMBEDDINGS)) {
            Provider.GEMINI -> GeminiEmbeddingClient(gateway, config)
            Provider.OPENAI -> OpenAiEmbeddingClient(gateway, config)
            Provider.OPENROUTER -> OpenRouterEmbeddingClient(gateway, config)
        }
    }

    override fun answerer(): Answerer {
        if (config.mode(Capability.ANSWERING) == ProcessingMode.ON_DEVICE) return onDeviceAnswerer
        return when (config.provider(Capability.ANSWERING)) {
            Provider.GEMINI -> GeminiAnswerer(gateway, config)
            Provider.OPENAI -> OpenAiAnswerer(gateway, config)
            Provider.OPENROUTER -> OpenRouterAnswerer(gateway, config)
        }
    }
}

/** The device filler of a registry built without one: as if no model were installed, never the cloud. */
private object UnavailableFormFiller : FormFiller {
    override suspend fun fill(transcript: String, targets: List<dev.pfongkye.ideas.pdf.voice.FillTarget>, language: String?): List<RawFill> =
        throw AiException.ModelNotInstalled(Capability.FORM_FILLING)
}

/** The device client of a registry built without one: as if no model were installed, never the cloud. */
private object UnavailableEmbeddingClient : EmbeddingClient {
    override suspend fun embed(texts: List<String>): EmbeddingResult = throw AiException.ModelNotInstalled(Capability.EMBEDDINGS)
}

/** The device answerer of a registry built without one: as if no model were installed, never the cloud. */
private object UnavailableAnswerer : Answerer {
    override suspend fun answer(system: String, user: String): String = throw AiException.ModelNotInstalled(Capability.ANSWERING)
}
