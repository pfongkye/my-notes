package dev.pfongkye.ideas.ai.openai

import dev.pfongkye.ideas.ai.AiConfig
import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.CloudGateway
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.SpeechToText
import dev.pfongkye.ideas.ai.Transcript
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File

const val OPENAI_BASE_URL = "https://api.openai.com"

class OpenAiSpeechToText(
    private val gateway: CloudGateway,
    private val config: AiConfig,
    private val baseUrl: String = OPENAI_BASE_URL,
) : SpeechToText {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private class Reply(val text: String? = null)

    override suspend fun transcribe(audio: File, lang: String?): Transcript {
        val model = config.model(Capability.SPEECH_TO_TEXT, Provider.OPENAI)
        val response = gateway.send(Capability.SPEECH_TO_TEXT, Provider.OPENAI) { key ->
            val form = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("model", model)
                .addFormDataPart("response_format", "json")
            if (lang != null) form.addFormDataPart("language", lang)
            form.addFormDataPart("file", audio.name, audio.asRequestBody("audio/mp4".toMediaType()))
            Request.Builder()
                .url("${baseUrl.trimEnd('/')}/v1/audio/transcriptions")
                .header("Authorization", "Bearer $key")
                .post(form.build())
                .build()
        }
        val text = try {
            json.decodeFromString<Reply>(response.body).text
        } catch (_: Exception) {
            null
        }
        if (text == null) throw AiException.InvalidOutput("Unreadable reply from OpenAI")
        return Transcript(text.trim(), Provider.OPENAI.name, model)
    }
}
