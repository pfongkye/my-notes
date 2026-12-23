package dev.pfongkye.ideas.ai.openai

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.ImageContentParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.Base64

/**
 * The chat completions wire format that OpenAI and OpenRouter share: the request bodies for structuring and for
 * reading an image or PDF, and the reading of the reply. [extra] adds fields of one service, such as OpenRouter's
 * `provider` preferences.
 */
internal object ChatCompletionsWire {
    private val json = Json { ignoreUnknownKeys = true }

    val IMAGE_MIME_TYPES = setOf("image/jpeg", "image/png", "image/webp")

    fun structureBody(
        model: String,
        system: String,
        user: String,
        schema: JsonElement,
        schemaName: String = "idea_card",
        extra: JsonObjectBuilder.() -> Unit = {},
    ): String = buildJsonObject {
        put("model", model)
        put(
            "messages",
            buildJsonArray {
                add(buildJsonObject { put("role", "system"); put("content", system) })
                add(buildJsonObject { put("role", "user"); put("content", user) })
            },
        )
        put("response_format", responseFormat(schemaName, schema))
        extra()
    }.toString()

    /** A plain text answer: no schema, the reply is free text. */
    fun textBody(model: String, system: String, user: String, extra: JsonObjectBuilder.() -> Unit = {}): String = buildJsonObject {
        put("model", model)
        put(
            "messages",
            buildJsonArray {
                add(buildJsonObject { put("role", "system"); put("content", system) })
                add(buildJsonObject { put("role", "user"); put("content", user) })
            },
        )
        extra()
    }.toString()

    fun imageBody(
        model: String,
        prompt: String,
        dataUri: String,
        isPdf: Boolean,
        schema: JsonElement,
        extra: JsonObjectBuilder.() -> Unit = {},
    ): String = buildJsonObject {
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
                                add(buildJsonObject { put("type", "text"); put("text", prompt) })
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
        put("response_format", responseFormat("image_content", schema))
        extra()
    }.toString()

    private fun responseFormat(name: String, schema: JsonElement) = buildJsonObject {
        put("type", "json_schema")
        put(
            "json_schema",
            buildJsonObject {
                put("name", name)
                put("strict", true)
                put("schema", schema)
            },
        )
    }

    /** The data URI of [file], read off the main thread. Throws [AiException.FileTooLarge] above the inline limit. */
    suspend fun dataUri(file: File, mimeType: String): String = withContext(Dispatchers.IO) {
        if (file.length() > ImageContentParser.MAX_INLINE_FILE_BYTES) throw AiException.FileTooLarge()
        "data:$mimeType;base64," + Base64.getEncoder().encodeToString(file.readBytes())
    }

    @Serializable
    private class Reply(val choices: List<Choice> = emptyList()) {
        @Serializable
        class Choice(val message: Message? = null)

        @Serializable
        class Message(val content: String? = null, val refusal: String? = null)
    }

    /** The text of the first choice. [service] names the provider in messages. */
    fun content(body: String, service: String): String {
        val reply = try {
            json.decodeFromString<Reply>(body)
        } catch (_: Exception) {
            throw AiException.InvalidOutput("Unreadable reply from $service")
        }
        val message = reply.choices.firstOrNull()?.message
            ?: throw AiException.InvalidOutput("$service returned no answer")
        if (message.refusal != null) throw AiException.InvalidOutput("$service refused the request")
        return message.content?.takeIf { it.isNotBlank() }
            ?: throw AiException.InvalidOutput("$service returned an empty answer")
    }
}
