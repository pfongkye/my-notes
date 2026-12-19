package dev.pfongkye.ideas.ai

import dev.pfongkye.ideas.ai.gemini.GeminiImageReader
import dev.pfongkye.ideas.ai.gemini.GeminiSpeechToText
import dev.pfongkye.ideas.ai.gemini.GeminiStructurer
import dev.pfongkye.ideas.ai.openai.OpenAiImageReader
import dev.pfongkye.ideas.ai.openai.OpenAiSpeechToText
import dev.pfongkye.ideas.ai.openai.OpenAiStructurer

interface ProviderRegistry {
    /**
     * When speech-to-text is set to run on the device this returns the on-device implementation, which throws
     * [AiException.ModelNotInstalled] when no model is installed. Never falls back to the cloud.
     * The other steps throw [AiException.ModelNotInstalled] when set to run on the device.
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
) : ProviderRegistry {
    /** Speech-to-text is the one step that can run on the device so far. */
    override fun speechToText(): SpeechToText {
        if (config.mode(Capability.SPEECH_TO_TEXT) == ProcessingMode.ON_DEVICE) return onDeviceSpeechToText
        return when (config.provider(Capability.SPEECH_TO_TEXT)) {
            Provider.GEMINI -> GeminiSpeechToText(gateway, config, prompts)
            Provider.OPENAI -> OpenAiSpeechToText(gateway, config)
        }
    }

    override fun structurer(): Structurer {
        requireCloud(Capability.STRUCTURING)
        return when (config.provider(Capability.STRUCTURING)) {
            Provider.GEMINI -> GeminiStructurer(gateway, config, prompts)
            Provider.OPENAI -> OpenAiStructurer(gateway, config, prompts)
        }
    }

    override fun imageReader(): ImageReader {
        requireCloud(Capability.IMAGE_READING)
        return when (config.provider(Capability.IMAGE_READING)) {
            Provider.GEMINI -> GeminiImageReader(gateway, config, prompts)
            Provider.OPENAI -> OpenAiImageReader(gateway, config, prompts)
        }
    }

    private fun requireCloud(capability: Capability) {
        if (config.mode(capability) == ProcessingMode.ON_DEVICE) throw AiException.ModelNotInstalled(capability)
    }
}
