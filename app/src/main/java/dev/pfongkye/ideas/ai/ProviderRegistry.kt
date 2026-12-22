package dev.pfongkye.ideas.ai

import dev.pfongkye.ideas.ai.gemini.GeminiImageReader
import dev.pfongkye.ideas.ai.gemini.GeminiSpeechToText
import dev.pfongkye.ideas.ai.gemini.GeminiStructurer
import dev.pfongkye.ideas.ai.openai.OpenAiImageReader
import dev.pfongkye.ideas.ai.openai.OpenAiSpeechToText
import dev.pfongkye.ideas.ai.openai.OpenAiStructurer
import dev.pfongkye.ideas.ai.ondevice.AudioDecoder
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
}
