package dev.pfongkye.ideas.ai.openrouter

import dev.pfongkye.ideas.ai.AiConfig
import dev.pfongkye.ideas.ai.Answerer
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.CloudGateway
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.openai.ChatCompletionsWire
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Ask my ideas through OpenRouter, with the same body as OpenAI plus `provider` preferences. */
class OpenRouterAnswerer(
    private val gateway: CloudGateway,
    private val config: AiConfig,
    private val baseUrl: String = OPENROUTER_BASE_URL,
) : Answerer {
    override suspend fun answer(system: String, user: String): String {
        val model = config.model(Capability.ANSWERING, Provider.OPENROUTER)
        val body = ChatCompletionsWire.textBody(model, system, user) { openRouterProviderPrefs(config) }
            .toRequestBody("application/json".toMediaType())
        val response = gateway.send(Capability.ANSWERING, Provider.OPENROUTER) { key ->
            Request.Builder()
                .url("${baseUrl.trimEnd('/')}/v1/chat/completions")
                .openRouterHeaders(key)
                .post(body)
                .build()
        }
        return ChatCompletionsWire.content(response.body, "OpenRouter")
    }
}
