package dev.pfongkye.ideas.ai.openai

import dev.pfongkye.ideas.ai.AiConfig
import dev.pfongkye.ideas.ai.Answerer
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.CloudGateway
import dev.pfongkye.ideas.ai.Provider
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Ask my ideas with OpenAI chat completions: the instructions, the text of the retrieved cards and the question are sent. */
class OpenAiAnswerer(
    private val gateway: CloudGateway,
    private val config: AiConfig,
    private val baseUrl: String = OPENAI_BASE_URL,
) : Answerer {
    override suspend fun answer(system: String, user: String): String {
        val model = config.model(Capability.ANSWERING, Provider.OPENAI)
        val body = ChatCompletionsWire.textBody(model, system, user).toRequestBody("application/json".toMediaType())
        val response = gateway.send(Capability.ANSWERING, Provider.OPENAI) { key ->
            Request.Builder()
                .url("${baseUrl.trimEnd('/')}/v1/chat/completions")
                .header("Authorization", "Bearer $key")
                .post(body)
                .build()
        }
        return ChatCompletionsWire.content(response.body, "OpenAI")
    }
}
