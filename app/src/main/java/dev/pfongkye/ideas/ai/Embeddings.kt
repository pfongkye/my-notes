package dev.pfongkye.ideas.ai

import dev.pfongkye.ideas.ai.ondevice.TokenBudget

/**
 * What an embedding step returns. [vectors] has one vector per input text, in the order of the input. [tokens] is the
 * provider's count of the tokens it read, or null when the provider does not report it.
 */
class EmbeddingResult(val vectors: List<FloatArray>, val tokens: Int?) {
    val dimension: Int get() = vectors.firstOrNull()?.size ?: 0
}

/**
 * Turns texts into vectors. One implementation per provider and one on the device. A cloud client goes through
 * [CloudGateway], so N4 holds: no request is made while the step is set to the device, while "Privacy: on-device
 * only" is on, or without a key. An on-device client throws [AiException.ModelNotInstalled] when no model is installed
 * and never falls back to the cloud.
 */
interface EmbeddingClient {
    /** Vectors for [texts], in order. An empty list returns an empty result without any request. */
    suspend fun embed(texts: List<String>): EmbeddingResult
}

/** Limits shared by the cloud clients. */
object EmbeddingLimits {
    /** Texts per request. The providers accept more (OpenAI 2048 inputs), a smaller batch keeps one failure cheap. */
    const val BATCH_SIZE = 32

    /**
     * Longest text sent for one card, in characters. OpenAI accepts 8192 tokens per input
     * (`EmbeddingCreateParams` of openai-python); at the 3 characters per token of [TokenBudget] that is 24 576
     * characters, so this stays under it for every provider.
     */
    const val MAX_CHARS = 20_000

    fun clip(text: String): String = if (text.length <= MAX_CHARS) text else text.substring(0, MAX_CHARS)

    /** Checks that the provider returned one vector per text, all of one size. Throws [AiException.InvalidOutput]. */
    fun check(vectors: List<FloatArray>, expected: Int, provider: String): List<FloatArray> {
        if (vectors.size != expected) throw AiException.InvalidOutput("$provider returned ${vectors.size} vectors for $expected texts")
        val size = vectors.firstOrNull()?.size ?: 0
        if (vectors.any { it.isEmpty() || it.size != size }) throw AiException.InvalidOutput("$provider returned vectors of different sizes")
        return vectors
    }
}

/** What the user is told before the first run: how many cards, how much text, and what it may cost. */
data class EmbeddingEstimate(
    val cards: Int,
    val chars: Long,
    val approxTokens: Long,
    /** In US dollars, or null when the price of the model is not known. Always null for the device. */
    val costUsd: Double?,
) {
    companion object {
        /**
         * [charCounts] holds the length of the text of each card. A text is clipped at [EmbeddingLimits.MAX_CHARS], as
         * it is when sent. Tokens are estimated from characters like [TokenBudget], which over-counts typical text.
         * [usdPerMillionTokens] comes from `cloud-recommended.json` and is only a guide.
         */
        fun of(charCounts: List<Int>, usdPerMillionTokens: Double?): EmbeddingEstimate {
            val chars = charCounts.sumOf { minOf(it, EmbeddingLimits.MAX_CHARS).toLong() }
            val tokens = (chars + TokenBudget.CHARS_PER_TOKEN - 1) / TokenBudget.CHARS_PER_TOKEN
            return EmbeddingEstimate(charCounts.size, chars, tokens, usdPerMillionTokens?.let { tokens * it / 1_000_000.0 })
        }
    }
}

/** Why embedding cannot start now, or [Ready]. Nothing is sent to find out. */
enum class EmbeddingReadiness {
    /** The user has not confirmed this mode, provider and model yet. Never start. */
    NEEDS_CHOICE,

    /** Set to the cloud while "Privacy: on-device only" is on. */
    BLOCKED_BY_PRIVACY,

    /** Set to the cloud and the provider has no key. */
    MISSING_KEY,

    /** Set to the device and no embedding model is installed. */
    MODEL_MISSING,
    READY,
}

/**
 * The explicit choice before the first embedding run (privacy: embedding the library sends every card's text to the
 * provider). The consent is the signature of the setting that was confirmed, so changing the mode, the provider or the
 * model asks again: the text would go to a different place.
 */
object EmbeddingConsent {
    fun signature(config: AiConfig): String {
        val mode = config.mode(Capability.EMBEDDINGS)
        if (mode == ProcessingMode.ON_DEVICE) return "ON_DEVICE"
        val provider = config.provider(Capability.EMBEDDINGS)
        return "CLOUD|${provider.name}|${config.model(Capability.EMBEDDINGS, provider)}"
    }

    fun isConfirmed(config: AiConfig, confirmedSignature: String?): Boolean =
        confirmedSignature != null && confirmedSignature == signature(config)

    fun readiness(
        config: AiConfig,
        confirmedSignature: String?,
        onDeviceInstalled: Boolean,
        hasKey: (Provider) -> Boolean,
    ): EmbeddingReadiness = when {
        !isConfirmed(config, confirmedSignature) -> EmbeddingReadiness.NEEDS_CHOICE
        config.mode(Capability.EMBEDDINGS) == ProcessingMode.ON_DEVICE ->
            if (onDeviceInstalled) EmbeddingReadiness.READY else EmbeddingReadiness.MODEL_MISSING
        config.onDeviceOnly -> EmbeddingReadiness.BLOCKED_BY_PRIVACY
        !hasKey(config.provider(Capability.EMBEDDINGS)) -> EmbeddingReadiness.MISSING_KEY
        else -> EmbeddingReadiness.READY
    }
}
