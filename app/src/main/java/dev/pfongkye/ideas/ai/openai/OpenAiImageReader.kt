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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File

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
    override suspend fun read(file: File, mimeType: String, lang: String?): ImageContent {
        val isPdf = mimeType == "application/pdf"
        if (!isPdf && mimeType !in ChatCompletionsWire.IMAGE_MIME_TYPES) throw AiException.UnsupportedFile(mimeType)
        val model = config.model(Capability.IMAGE_READING, Provider.OPENAI)
        val prompt = prompts.load(PromptNames.READ_IMAGE).render(mapOf("language" to (lang ?: "auto")))
        val dataUri = ChatCompletionsWire.dataUri(file, mimeType)
        val body = ChatCompletionsWire.imageBody(model, prompt, dataUri, isPdf, ImageContentParser.schema)
            .toRequestBody("application/json".toMediaType())
        val response = gateway.send(Capability.IMAGE_READING, Provider.OPENAI) { key ->
            Request.Builder()
                .url("${baseUrl.trimEnd('/')}/v1/chat/completions")
                .header("Authorization", "Bearer $key")
                .post(body)
                .build()
        }
        val content = ChatCompletionsWire.content(response.body, "OpenAI")
        return ImageContentParser.parse(content, Provider.OPENAI.name, model)
    }
}
