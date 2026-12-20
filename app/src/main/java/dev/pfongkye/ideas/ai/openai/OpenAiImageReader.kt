package dev.pfongkye.ideas.ai.openai

import dev.pfongkye.ideas.ai.AiConfig
import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.CloudGateway
import dev.pfongkye.ideas.ai.ImageContent
import dev.pfongkye.ideas.ai.ImageContentParser
import dev.pfongkye.ideas.ai.ImageReader
import dev.pfongkye.ideas.ai.PromptLoader
import dev.pfongkye.ideas.ai.PromptNames
import dev.pfongkye.ideas.ai.Provider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.Base64

/**
 * Chat completions with the file as a content part: `image_url` with a data URI for images and
 * `file` with `file_data` (data URI) for PDFs, as in the OpenAI OpenAPI spec.
 */
class OpenAiImageReader(
    private val gateway: CloudGateway,
    private val config: AiConfig,
    private val prompts: PromptLoader,
    private val baseUrl: String = OPENAI_BASE_URL,
) : ImageReader {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private class Reply(val choices: List<Choice> = emptyList()) {
        @Serializable
        class Choice(val message: Message? = null)

        @Serializable
        class Message(val content: String? = null, val refusal: String? = null)
    }

    override suspend fun read(file: File, mimeType: String, lang: String?): ImageContent {
        val isPdf = mimeType == "application/pdf"
        if (!isPdf && mimeType !in IMAGE_MIME_TYPES) throw AiException.UnsupportedFile(mimeType)
        val model = config.model(Capability.IMAGE_READING, Provider.OPENAI)
        val prompt = prompts.load(PromptNames.READ_IMAGE).render(mapOf("language" to (lang ?: "auto")))
        val dataUri = withContext(Dispatchers.IO) {
            if (file.length() > ImageContentParser.MAX_INLINE_FILE_BYTES) throw AiException.FileTooLarge()
            "data:$mimeType;base64," + Base64.getEncoder().encodeToString(file.readBytes())
        }
        val body = buildJsonObject {
            put("model", model)
            put(
                "messages",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put(
                                "content",
                                buildJsonArray {
                                    add(
                                        buildJsonObject {
                                            put("type", "text")
                                            put("text", prompt)
                                        },
                                    )
                                    add(
                                        if (isPdf) {
                                            buildJsonObject {
                                                put("type", "file")
                                                put(
                                                    "file",
                                                    buildJsonObject {
                                                        put("filename", "document.pdf")
                                                        put("file_data", dataUri)
                                                    },
                                                )
                                            }
                                        } else {
                                            buildJsonObject {
                                                put("type", "image_url")
                                                put("image_url", buildJsonObject { put("url", dataUri) })
                                            }
                                        },
                                    )
                                },
                            )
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
                            put("name", "image_content")
                            put("strict", true)
                            put("schema", ImageContentParser.schema)
                        },
                    )
                },
            )
        }.toString().toRequestBody("application/json".toMediaType())
        val response = gateway.send(Capability.IMAGE_READING, Provider.OPENAI) { key ->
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
        return ImageContentParser.parse(content, Provider.OPENAI.name, model)
    }

    private companion object {
        val IMAGE_MIME_TYPES = setOf("image/jpeg", "image/png", "image/webp")
    }
}
