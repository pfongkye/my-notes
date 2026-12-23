package dev.pfongkye.ideas.ai.openrouter

import dev.pfongkye.ideas.ai.AiConfig
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.CloudGateway
import dev.pfongkye.ideas.ai.EmbeddingClient
import dev.pfongkye.ideas.ai.EmbeddingLimits
import dev.pfongkye.ideas.ai.EmbeddingResult
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.openai.EmbeddingsReply
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Embeddings with OpenRouter: `POST /api/v1/embeddings`, the OpenAI shape (OpenRouterTeam/docs
 * `api_reference/embeddings.mdx`). With the data collection setting on, the `provider.data_collection = deny`
 * preference is sent as for the other steps.
 */
class OpenRouterEmbeddingClient(
    private val gateway: CloudGateway,
    private val config: AiConfig,
    private val baseUrl: String = OPENROUTER_BASE_URL,
) : EmbeddingClient {
    override suspend fun embed(texts: List<String>): EmbeddingResult {
        val model = config.model(Capability.EMBEDDINGS, Provider.OPENROUTER)
        val vectors = ArrayList<FloatArray>(texts.size)
        var tokens: Int? = null
        for (batch in texts.chunked(EmbeddingLimits.BATCH_SIZE)) {
            val body = buildJsonObject {
                put("model", model)
                put("input", buildJsonArray { batch.forEach { add(JsonPrimitive(EmbeddingLimits.clip(it))) } })
                put("encoding_format", "float")
                openRouterProviderPrefs(config)
            }.toString().toRequestBody("application/json".toMediaType())
            val response = gateway.send(Capability.EMBEDDINGS, Provider.OPENROUTER) { key ->
                Request.Builder()
                    .url("${baseUrl.trimEnd('/')}/v1/embeddings")
                    .openRouterHeaders(key)
                    .post(body)
                    .build()
            }
            val reply = EmbeddingsReply.parse(response.body, "OpenRouter")
            vectors += reply.vectors(batch.size, "OpenRouter")
            reply.usage?.prompt_tokens?.let { tokens = (tokens ?: 0) + it }
        }
        return EmbeddingResult(vectors, tokens)
    }
}
