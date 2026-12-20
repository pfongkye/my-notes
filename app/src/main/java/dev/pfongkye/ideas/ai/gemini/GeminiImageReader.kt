package dev.pfongkye.ideas.ai.gemini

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
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.Base64

class GeminiImageReader(
    private val gateway: CloudGateway,
    private val config: AiConfig,
    private val prompts: PromptLoader,
    private val baseUrl: String = GEMINI_BASE_URL,
) : ImageReader {
    override suspend fun read(file: File, mimeType: String, lang: String?): ImageContent {
        if (mimeType !in SUPPORTED_MIME_TYPES) throw AiException.UnsupportedFile(mimeType)
        val model = config.model(Capability.IMAGE_READING, Provider.GEMINI)
        val prompt = prompts.load(PromptNames.READ_IMAGE).render(mapOf("language" to (lang ?: "auto")))
        val encoded = withContext(Dispatchers.IO) {
            if (file.length() > ImageContentParser.MAX_INLINE_FILE_BYTES) throw AiException.FileTooLarge()
            Base64.getEncoder().encodeToString(file.readBytes())
        }
        val body = buildJsonObject {
            put(
                "contents",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put(
                                "parts",
                                buildJsonArray {
                                    add(buildJsonObject { put("text", prompt) })
                                    add(
                                        buildJsonObject {
                                            put(
                                                "inlineData",
                                                buildJsonObject {
                                                    put("mimeType", mimeType)
                                                    put("data", encoded)
                                                },
                                            )
                                        },
                                    )
                                },
                            )
                        },
                    )
                },
            )
            put(
                "generationConfig",
                buildJsonObject {
                    put("responseMimeType", "application/json")
                    put("responseJsonSchema", ImageContentParser.schema)
                },
            )
        }
        val response = gateway.send(Capability.IMAGE_READING, Provider.GEMINI) { key ->
            geminiRequest(baseUrl, model, key, body)
        }
        return ImageContentParser.parse(parseGeminiText(response.body), Provider.GEMINI.name, model)
    }

    private companion object {
        val SUPPORTED_MIME_TYPES = setOf(
            "image/jpeg", "image/png", "image/webp", "image/heic", "image/heif", "application/pdf",
        )
    }
}
