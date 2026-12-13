package dev.pfongkye.ideas.ai.openai

import dev.pfongkye.ideas.ai.AiConfig
import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.CaptureContent
import dev.pfongkye.ideas.ai.CloudGateway
import dev.pfongkye.ideas.ai.IdeaDraft
import dev.pfongkye.ideas.ai.IdeaDraftParser
import dev.pfongkye.ideas.ai.PromptLoader
import dev.pfongkye.ideas.ai.PromptNames
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.Structurer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class OpenAiStructurer(
    private val gateway: CloudGateway,
    private val config: AiConfig,
    private val prompts: PromptLoader,
    private val baseUrl: String = OPENAI_BASE_URL,
) : Structurer {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private class Reply(val choices: List<Choice> = emptyList()) {
        @Serializable
        class Choice(val message: Message? = null, val finish_reason: String? = null)

        @Serializable
        class Message(val content: String? = null, val refusal: String? = null)
    }

    override suspend fun structure(input: CaptureContent): IdeaDraft {
        val model = config.model(Capability.STRUCTURING, Provider.OPENAI)
        val prompt = prompts.load(PromptNames.STRUCTURE)
        val system = prompt.render(mapOf("language" to (input.languageHint ?: "auto")))
        val body = buildJsonObject {
            put("model", model)
            put(
                "messages",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "system")
                            put("content", system)
                        },
                    )
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put("content", input.toPromptText())
                        },
                    )
                },
            )
            put(
                "response_format",
                buildJsonObject {
                    put("type", "json_schema")
                    put(
                        "json_schema",
                        buildJsonObject {
                            put("name", "idea_card")
                            put("strict", true)
                            put("schema", IdeaDraftParser.schema)
                        },
                    )
                },
            )
        }.toString().toRequestBody("application/json".toMediaType())
        val response = gateway.send(Capability.STRUCTURING, Provider.OPENAI) { key ->
            Request.Builder()
                .url("${baseUrl.trimEnd('/')}/v1/chat/completions")
                .header("Authorization", "Bearer $key")
                .post(body)
                .build()
        }
        val reply = try {
            json.decodeFromString<Reply>(response.body)
        } catch (_: Exception) {
            throw AiException.InvalidOutput("Unreadable reply from OpenAI")
        }
        val message = reply.choices.firstOrNull()?.message
            ?: throw AiException.InvalidOutput("OpenAI returned no answer")
        if (message.refusal != null) throw AiException.InvalidOutput("OpenAI refused the request")
        val content = message.content?.takeIf { it.isNotBlank() }
            ?: throw AiException.InvalidOutput("OpenAI returned an empty answer")
        return IdeaDraftParser.parse(content).copy(promptVersion = prompt.version)
    }
}
