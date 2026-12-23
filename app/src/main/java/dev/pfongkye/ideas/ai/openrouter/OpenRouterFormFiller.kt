package dev.pfongkye.ideas.ai.openrouter

import dev.pfongkye.ideas.ai.AiConfig
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.CloudGateway
import dev.pfongkye.ideas.ai.FormFillRunner
import dev.pfongkye.ideas.ai.FormFillWire
import dev.pfongkye.ideas.ai.FormFiller
import dev.pfongkye.ideas.ai.PromptLoader
import dev.pfongkye.ideas.ai.PromptNames
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.RawFill
import dev.pfongkye.ideas.ai.openai.ChatCompletionsWire
import dev.pfongkye.ideas.pdf.voice.FillTarget
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Voice filling through OpenRouter, with the same body as OpenAI plus `provider` preferences. A model that ignores
 * `response_format` is read leniently, and an unreadable answer is retried once with a smaller list.
 */
class OpenRouterFormFiller(
    private val gateway: CloudGateway,
    private val config: AiConfig,
    private val prompts: PromptLoader,
    private val baseUrl: String = OPENROUTER_BASE_URL,
) : FormFiller {
    override suspend fun fill(transcript: String, targets: List<FillTarget>, language: String?): List<RawFill> {
        val model = config.model(Capability.FORM_FILLING, Provider.OPENROUTER)
        val system = prompts.load(PromptNames.FILL_FORM).render(mapOf("language" to (language ?: "auto")))
        return FormFillRunner(60_000) { text, chunk ->
            val body = ChatCompletionsWire.structureBody(model, system, FormFillWire.userMessage(text, chunk), FormFillWire.schema, "form_fills") {
                openRouterProviderPrefs(config)
            }.toRequestBody("application/json".toMediaType())
            val response = gateway.send(Capability.FORM_FILLING, Provider.OPENROUTER) { key ->
                Request.Builder()
                    .url("${baseUrl.trimEnd('/')}/v1/chat/completions")
                    .openRouterHeaders(key)
                    .post(body)
                    .build()
            }
            ChatCompletionsWire.content(response.body, "OpenRouter")
        }.run(transcript, targets)
    }
}
