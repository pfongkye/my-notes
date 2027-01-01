package dev.pfongkye.ideas.learn.settings

import dev.pfongkye.ideas.learn.profile.LearnerKind

/**
 * The recommended models of Learn, per step and provider. This is the only place in the module that names a model id.
 * Everything else reads the id from here, from the user's choice or from the OpenRouter list at run time.
 *
 * Review date: 2027-01-01 (docs/learn.md section 14: the OpenRouter `/api/v1/models` list and the Gemini API pages).
 * Ids and prices are a snapshot. Check them against the provider again before trusting an id, and update this file
 * and [REVIEWED_ON] together.
 */
object LearnRecommended {
    const val REVIEWED_ON = "2027-01-01"

    private const val CHEAP = "qwen/qwen3.7-flash"
    private const val CHEAP_ALTERNATIVE = "google/gemini-2.5-flash-lite"
    private const val QUALITY = "google/gemini-3.6-flash"
    private const val CHEAP_GEMINI = "gemini-2.5-flash-lite"
    private const val QUALITY_GEMINI = "gemini-3.6-flash"

    /**
     * The default of [step] for a new profile of [kind] (learn.md section 6). Child profiles run on the device. Adults
     * get the cheap cloud tier through OpenRouter, the higher tier for tree scaffolding, and embeddings stay off.
     */
    fun defaultFor(step: LearnStep, kind: LearnerKind): StepChoice = when {
        step == LearnStep.EMBEDDINGS -> StepChoice(LearnProvider.OFF)
        kind == LearnerKind.CHILD -> StepChoice(LearnProvider.ON_DEVICE)
        else -> StepChoice(LearnProvider.OPENROUTER, recommended(step, LearnProvider.OPENROUTER).first())
    }

    /** Recommended model ids of [step] for [provider], best first. Empty when the user types the id (OpenAI) or none applies. */
    fun recommended(step: LearnStep, provider: LearnProvider): List<String> = when (provider) {
        LearnProvider.OPENROUTER -> when (step) {
            LearnStep.EMBEDDINGS -> emptyList()
            LearnStep.TREE_SCAFFOLDING -> listOf(QUALITY)
            else -> listOf(CHEAP, CHEAP_ALTERNATIVE)
        }
        LearnProvider.GEMINI -> when (step) {
            LearnStep.EMBEDDINGS -> emptyList()
            LearnStep.TREE_SCAFFOLDING -> listOf(QUALITY_GEMINI)
            else -> listOf(CHEAP_GEMINI)
        }
        LearnProvider.OPENAI, LearnProvider.ON_DEVICE, LearnProvider.OFF -> emptyList()
    }

    /** The model to preselect when the user moves [step] to [provider]. Blank when there is no recommendation. */
    fun modelFor(step: LearnStep, provider: LearnProvider): String = recommended(step, provider).firstOrNull().orEmpty()
}
