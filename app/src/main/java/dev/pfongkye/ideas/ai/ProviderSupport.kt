package dev.pfongkye.ideas.ai

import dev.pfongkye.ideas.ai.openrouter.CloudModel

/** Which provider can do which step. The settings UI reads this instead of hard-coding provider names. */
object ProviderSupport {
    private val matrix: Map<Provider, Set<Capability>> = mapOf(
        Provider.GEMINI to Capability.entries.toSet(),
        Provider.OPENAI to Capability.entries.toSet(),
        // Speech goes through /audio/transcriptions in clips (OpenRouterSpeechToText).
        Provider.OPENROUTER to Capability.entries.toSet(),
    )

    fun supports(provider: Provider, capability: Capability): Boolean = capability in matrix.getValue(provider)

    fun providersFor(capability: Capability): List<Provider> = Provider.entries.filter { supports(it, capability) }
}

/** Why a chosen model may not fit its step. The model is still saved: the app warns and never blocks. */
enum class ModelWarning {
    /** The model takes no image input. */
    NO_IMAGE_INPUT,

    /** The model does not produce text, so it cannot structure a card. */
    NOT_A_TEXT_MODEL,

    /** The model is not a speech-to-text model. */
    NOT_A_SPEECH_MODEL,

    /** The model is for speech, so it cannot structure text or read images. */
    SPEECH_ONLY_MODEL,

    /** The id does not look like an embedding model (a chat model returns no vector). */
    NOT_AN_EMBEDDING_MODEL,
}

/** What is known about a model's modalities, from the OpenRouter catalogue or from patterns in its id. */
object ModelKnowledge {
    private val speechOnly = Regex("whisper|transcribe|stt|voxtral-mini-transcribe|speech", RegexOption.IGNORE_CASE)
    private val embedding = Regex("embed", RegexOption.IGNORE_CASE)
    private val nonText = Regex("embedding|tts|image-generation|dall-e|imagen|veo|lyria|moderation", RegexOption.IGNORE_CASE)

    /** A warning from a catalogue entry (OpenRouter), which is exact, or null when the model fits. */
    fun warning(capability: Capability, model: CloudModel): ModelWarning? = when (capability) {
        Capability.STRUCTURING, Capability.FORM_FILLING ->
            if ("text" !in model.inputModalities || "text" !in model.outputModalities) ModelWarning.NOT_A_TEXT_MODEL else null
        Capability.IMAGE_READING ->
            if ("image" !in model.inputModalities) ModelWarning.NO_IMAGE_INPUT else null
        Capability.SPEECH_TO_TEXT ->
            if ("transcription" !in model.outputModalities) ModelWarning.NOT_A_SPEECH_MODEL else null
        Capability.ANSWERING ->
            if ("text" !in model.inputModalities || "text" !in model.outputModalities) ModelWarning.NOT_A_TEXT_MODEL else null
        Capability.EMBEDDINGS ->
            if ("embeddings" !in model.outputModalities) ModelWarning.NOT_AN_EMBEDDING_MODEL else null
    }

    /** A warning guessed from the id alone, for providers without a model list. Null when nothing is known against it. */
    fun warning(capability: Capability, modelId: String): ModelWarning? {
        val id = modelId.trim()
        return when (capability) {
            Capability.SPEECH_TO_TEXT -> null
            Capability.EMBEDDINGS -> if (embedding.containsMatchIn(id)) null else ModelWarning.NOT_AN_EMBEDDING_MODEL
            Capability.STRUCTURING, Capability.IMAGE_READING, Capability.FORM_FILLING, Capability.ANSWERING ->
                if (speechOnly.containsMatchIn(id)) ModelWarning.SPEECH_ONLY_MODEL
                else if (nonText.containsMatchIn(id)) ModelWarning.NOT_A_TEXT_MODEL
                else null
        }
    }
}
