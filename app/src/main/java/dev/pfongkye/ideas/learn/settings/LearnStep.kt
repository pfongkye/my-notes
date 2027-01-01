package dev.pfongkye.ideas.learn.settings

import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.Provider

/** The AI steps of Learn, each with its own provider and model (learn.md section 6, R25.1). */
enum class LearnStep(
    /** Stable key used in `learn_settings`. Never rename a shipped key. */
    val key: String,
    /** Which kind of model the step needs. It only selects the filter of the OpenRouter browser. */
    val capability: Capability,
) {
    CARD_GENERATION("card_generation", Capability.STRUCTURING),
    DOCUMENT_READING("document_reading", Capability.IMAGE_READING),
    GRADING("grading", Capability.ANSWERING),
    TREE_SCAFFOLDING("tree_scaffolding", Capability.STRUCTURING),
    TUTOR("tutor", Capability.ANSWERING),
    TRANSLATION("translation", Capability.STRUCTURING),
    EMBEDDINGS("embeddings", Capability.EMBEDDINGS),
    ;

    /** Only embeddings may be switched off: the other steps are part of what the module does. */
    val canBeOff: Boolean get() = this == EMBEDDINGS
}

/** Where a step runs. [cloud] is the matching cloud provider, null for the device and for off. */
enum class LearnProvider(val cloud: Provider?) {
    OFF(null),
    ON_DEVICE(null),
    OPENROUTER(Provider.OPENROUTER),
    OPENAI(Provider.OPENAI),
    GEMINI(Provider.GEMINI),
    ;

    companion object {
        fun fromName(name: String?): LearnProvider? = entries.firstOrNull { it.name == name }
    }
}

/** The provider and model chosen for a step. [model] is blank for the device and for off. */
data class StepChoice(val provider: LearnProvider, val model: String = "")
