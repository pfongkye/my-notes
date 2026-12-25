package dev.pfongkye.ideas.ai.openai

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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class OpenAiStructurer(
    private val gateway: CloudGateway,
    private val config: AiConfig,
    private val prompts: PromptLoader,
    private val baseUrl: String = OPENAI_BASE_URL,
) : Structurer {
    override suspend fun structure(input: CaptureContent): IdeaDraft {
        val model = config.model(Capability.STRUCTURING, Provider.OPENAI)
        val prompt = prompts.load(PromptNames.structurePrompt(input.kind))
        val system = prompt.render(mapOf("language" to (input.languageHint ?: "auto"), "kind" to input.kind.name))
        val body = ChatCompletionsWire.structureBody(model, system, input.toPromptText(), IdeaDraftParser.schemaFor(input.kind))
            .toRequestBody("application/json".toMediaType())
        val response = gateway.send(Capability.STRUCTURING, Provider.OPENAI) { key ->
            Request.Builder()
                .url("${baseUrl.trimEnd('/')}/v1/chat/completions")
                .header("Authorization", "Bearer $key")
                .post(body)
                .build()
        }
        val content = ChatCompletionsWire.content(response.body, "OpenAI")
        return IdeaDraftParser.parse(content, content = input).copy(promptVersion = prompt.version)
    }
}
