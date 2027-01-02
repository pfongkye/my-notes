package dev.pfongkye.ideas.learn.settings

import dev.pfongkye.ideas.ai.Provider

/** Why the gate refused a step. */
enum class LearnBlock {
    NO_PROFILE,

    /** The step is switched off (embeddings by default). */
    STEP_OFF,

    /** [CloudAllowed.No] with [CloudBlockReason.GLOBAL_SWITCH]. */
    GLOBAL_SWITCH,

    /** The profile is On-device only. */
    MODULE_ON_DEVICE_ONLY,

    /** Allow cloud is set, the global switch is on and the user did not accept the dialog. */
    NEEDS_CONFIRMATION,

    MISSING_KEY,
    MISSING_MODEL,
}

/** The answer of [LearnAiGate.decide]. */
sealed interface LearnAiDecision {
    /** Run the step on the device. */
    data object UseDevice : LearnAiDecision

    /** Run it in the cloud with [provider] and [model]. Build a `LearnAiConfig` from these. */
    data class UseCloud(val provider: Provider, val model: String) : LearnAiDecision

    /** Show the first-cloud-use dialog, then call [LearnAiGate.acknowledgeFirstUse] and decide again. Nothing was sent. */
    data class NeedsFirstUse(val provider: Provider, val model: String) : LearnAiDecision

    data class Blocked(val reason: LearnBlock) : LearnAiDecision
}

/**
 * The single door for Learn AI calls. Every Learn step that could reach a cloud provider (card generation, reading,
 * grading, tree scaffolding, tutor, translation, embeddings) must call [decide] first and obey the answer. Order of
 * checks: the step is on, the device is always allowed, then the privacy precedence of [LearnPrivacy], then a key and
 * a model exist, then the first-use dialog was accepted for this provider (R27.2).
 *
 * Reads the global switch through [globalOnDeviceOnly] and never changes it.
 */
class LearnAiGate(
    private val settings: LearnSettingsStore,
    private val globalOnDeviceOnly: () -> Boolean,
    private val hasKey: (Provider) -> Boolean,
) {
    suspend fun decide(profileId: String, step: LearnStep): LearnAiDecision {
        val profile = settings.load(profileId) ?: return LearnAiDecision.Blocked(LearnBlock.NO_PROFILE)
        val choice = profile.step(step)
        val provider = when (choice.provider) {
            LearnProvider.OFF -> return LearnAiDecision.Blocked(LearnBlock.STEP_OFF)
            LearnProvider.ON_DEVICE -> return LearnAiDecision.UseDevice
            else -> choice.provider.cloud!!
        }
        privacyBlock(profile)?.let { return LearnAiDecision.Blocked(it) }
        if (choice.model.isBlank()) return LearnAiDecision.Blocked(LearnBlock.MISSING_MODEL)
        if (!hasKey(provider)) return LearnAiDecision.Blocked(LearnBlock.MISSING_KEY)
        if (profile.firstUseProvider != provider.name) return LearnAiDecision.NeedsFirstUse(provider, choice.model)
        return LearnAiDecision.UseCloud(provider, choice.model)
    }

    /**
     * Whether Learn may send a request that carries no user content (the public OpenRouter model list, a key check) for
     * [profileId]. Only the privacy precedence of [LearnPrivacy] decides: no step, key, model or first-use dialog is
     * needed. Null means allowed, otherwise the reason. Reads the global switch and never changes it.
     */
    suspend fun publicRequestBlock(profileId: String): LearnBlock? {
        val profile = settings.load(profileId) ?: return LearnBlock.NO_PROFILE
        return privacyBlock(profile)
    }

    private fun privacyBlock(profile: ProfileSettings): LearnBlock? =
        when ((LearnPrivacy.resolve(profile.privacy, globalOnDeviceOnly(), profile.cloudConfirmed) as? CloudAllowed.No)?.reason) {
            null -> null
            CloudBlockReason.GLOBAL_SWITCH -> LearnBlock.GLOBAL_SWITCH
            CloudBlockReason.MODULE_ON_DEVICE_ONLY -> LearnBlock.MODULE_ON_DEVICE_ONLY
            CloudBlockReason.NEEDS_CONFIRMATION -> LearnBlock.NEEDS_CONFIRMATION
        }

    /** Records that the user accepted the first-cloud-use dialog for [provider]. A different provider asks again. */
    suspend fun acknowledgeFirstUse(profileId: String, provider: Provider) =
        settings.acknowledgeFirstCloudUse(profileId, provider.name)
}

/**
 * The cost line of the first-cloud-use dialog. Uses the worked example of docs/learn.md section 14: a 50-page PDF is
 * about 25,000 input tokens and 8,000 output tokens. A guide, not a quote.
 */
object LearnCostEstimate {
    const val SAMPLE_INPUT_TOKENS = 25_000
    const val SAMPLE_OUTPUT_TOKENS = 8_000

    /** US dollars for the sample document, or null when either price is unknown. Prices are dollars per token. */
    fun forSampleDocument(promptPricePerToken: Double?, completionPricePerToken: Double?): Double? {
        if (promptPricePerToken == null || completionPricePerToken == null) return null
        return promptPricePerToken * SAMPLE_INPUT_TOKENS + completionPricePerToken * SAMPLE_OUTPUT_TOKENS
    }
}
