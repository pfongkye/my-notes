package dev.pfongkye.ideas.ai.openrouter

import dev.pfongkye.ideas.ai.AiConfig
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.CaptureContent
import dev.pfongkye.ideas.ai.CloudGateway
import dev.pfongkye.ideas.ai.IdeaDraft
import dev.pfongkye.ideas.ai.IdeaDraftParser
import dev.pfongkye.ideas.ai.PromptLoader
import dev.pfongkye.ideas.ai.PromptNames
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.Structurer
import dev.pfongkye.ideas.ai.openai.ChatCompletionsWire
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Chat completions through OpenRouter, with the same body as OpenAI plus `provider` preferences. `response_format`
 * is sent, and a model that does not support it may ignore it, so the reply goes through the lenient [IdeaDraftParser].
 */
class OpenRouterStructurer(
    private val gateway: CloudGateway,
    private val config: AiConfig,
    private val prompts: PromptLoader,
    private val baseUrl: String = OPENROUTER_BASE_URL,
) : Structurer {
    override suspend fun structure(input: CaptureContent): IdeaDraft {
        val model = config.model(Capability.STRUCTURING, Provider.OPENROUTER)
        val prompt = prompts.load(PromptNames.structurePrompt(input.kind))
        val system = prompt.render(mapOf("language" to (input.languageHint ?: "auto"), "kind" to input.kind.name))
        val body = ChatCompletionsWire.structureBody(model, system, input.toPromptText(), IdeaDraftParser.schemaFor(input.kind)) {
            openRouterProviderPrefs(config)
        }.toRequestBody("application/json".toMediaType())
        val response = gateway.send(Capability.STRUCTURING, Provider.OPENROUTER) { key ->
            Request.Builder()
                .url("${baseUrl.trimEnd('/')}/v1/chat/completions")
                .openRouterHeaders(key)
                .post(body)
                .build()
        }
        val content = ChatCompletionsWire.content(response.body, "OpenRouter")
        return IdeaDraftParser.parse(content, content = input).copy(promptVersion = prompt.version)
    }
}
