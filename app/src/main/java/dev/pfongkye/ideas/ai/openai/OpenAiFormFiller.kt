package dev.pfongkye.ideas.ai.openai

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
import dev.pfongkye.ideas.pdf.voice.FillTarget
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Voice filling with OpenAI chat completions and a strict JSON schema: only the transcript and the field labels are sent. */
class OpenAiFormFiller(
    private val gateway: CloudGateway,
    private val config: AiConfig,
    private val prompts: PromptLoader,
    private val baseUrl: String = OPENAI_BASE_URL,
) : FormFiller {
    override suspend fun fill(transcript: String, targets: List<FillTarget>, language: String?): List<RawFill> {
        val model = config.model(Capability.FORM_FILLING, Provider.OPENAI)
        val system = prompts.load(PromptNames.FILL_FORM).render(mapOf("language" to (language ?: "auto")))
        return FormFillRunner(60_000) { text, chunk ->
            val body = ChatCompletionsWire.structureBody(model, system, FormFillWire.userMessage(text, chunk), FormFillWire.schema, "form_fills")
                .toRequestBody("application/json".toMediaType())
            val response = gateway.send(Capability.FORM_FILLING, Provider.OPENAI) { key ->
                Request.Builder()
                    .url("${baseUrl.trimEnd('/')}/v1/chat/completions")
                    .header("Authorization", "Bearer $key")
                    .post(body)
                    .build()
            }
            ChatCompletionsWire.content(response.body, "OpenAI")
        }.run(transcript, targets)
    }
}
