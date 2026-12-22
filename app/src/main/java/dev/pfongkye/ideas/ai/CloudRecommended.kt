package dev.pfongkye.ideas.ai

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Why a model is recommended. The UI shows a translated label for each. */
enum class RecommendReason { BALANCED, CHEAP, BEST }

@Serializable
data class RecommendedModel(
    val id: String,
    val name: String,
    val step: String,
    val provider: String,
    val reason: String,
    /** ISO date on which the id was checked against the provider's documentation. */
    val checked: String,
) {
    val capability: Capability? get() = Capability.entries.firstOrNull { it.name == step }
    val reasonKind: RecommendReason? get() = RecommendReason.entries.firstOrNull { it.name.equals(reason, ignoreCase = true) }
}

/** `assets/models/cloud-recommended.json`: a short list of model ids per provider and step. Ids are settings, never constants. */
class CloudRecommended(val models: List<RecommendedModel>) {
    fun forStep(provider: Provider, capability: Capability): List<RecommendedModel> =
        models.filter { it.provider == provider.name && it.capability == capability }

    @Serializable
    private class File(val models: List<RecommendedModel> = emptyList())

    companion object {
        const val ASSET_PATH = "models/cloud-recommended.json"

        /** Entries with an unknown provider or step are dropped, so an older app reads a newer file. */
        fun parse(text: String): CloudRecommended {
            val file = Json { ignoreUnknownKeys = true }.decodeFromString<File>(text)
            return CloudRecommended(
                file.models.filter { m -> m.capability != null && m.reasonKind != null && Provider.entries.any { it.name == m.provider } },
            )
        }
    }
}
