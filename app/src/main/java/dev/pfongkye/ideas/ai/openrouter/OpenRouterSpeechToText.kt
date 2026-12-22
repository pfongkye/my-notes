package dev.pfongkye.ideas.ai.openrouter

import dev.pfongkye.ideas.ai.AiConfig
import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.CloudGateway
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.SpeechToText
import dev.pfongkye.ideas.ai.Transcript
import dev.pfongkye.ideas.ai.ondevice.AudioChunker
import dev.pfongkye.ideas.ai.ondevice.AudioDecoder
import dev.pfongkye.ideas.ai.ondevice.TranscriptMerge
import dev.pfongkye.ideas.ai.ondevice.Wav
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.Base64

/**
 * Speech-to-text through `POST /api/v1/audio/transcriptions` (JSON with base64 `input_audio`). The upstream
 * providers time out after 60 s per request, so the recording is decoded, cut into clips of [CLIP_SECONDS] with the
 * on-device chunker, sent as WAV and the texts are joined with [TranscriptMerge]. Silent clips are not sent.
 */
class OpenRouterSpeechToText(
    private val gateway: CloudGateway,
    private val config: AiConfig,
    private val decoder: AudioDecoder,
    private val baseUrl: String = OPENROUTER_BASE_URL,
) : SpeechToText {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private class Reply(val text: String? = null)

    override suspend fun transcribe(audio: File, lang: String?): Transcript {
        val model = config.model(Capability.SPEECH_TO_TEXT, Provider.OPENROUTER)
        val pcm = withContext(Dispatchers.IO) { decoder.decode(audio) }
        val clips = AudioChunker.plan(pcm.samples, pcm.sampleRate, maxSeconds = CLIP_SECONDS)
            .filterNot { AudioChunker.isSilent(pcm.samples, it) }
        val texts = clips.map { clip ->
            currentCoroutineContext().ensureActive()
            val wav = withContext(Dispatchers.IO) {
                Base64.getEncoder().encodeToString(Wav.encode(pcm.samples, clip.start, clip.end, pcm.sampleRate))
            }
            transcribeClip(model, wav, lang)
        }
        return Transcript(TranscriptMerge.join(texts), Provider.OPENROUTER.name, model)
    }

    private suspend fun transcribeClip(model: String, base64Wav: String, lang: String?): String {
        val body = buildJsonObject {
            put("model", model)
            put("input_audio", buildJsonObject { put("data", base64Wav); put("format", "wav") })
            // The API takes an ISO-639-1 code, so "fr-CA" becomes "fr".
            lang?.substringBefore('-')?.lowercase()?.takeIf { it.length == 2 }?.let { put("language", it) }
            openRouterProviderPrefs(config)
        }.toString().toRequestBody("application/json".toMediaType())
        val response = gateway.send(Capability.SPEECH_TO_TEXT, Provider.OPENROUTER) { key ->
            Request.Builder()
                .url("${baseUrl.trimEnd('/')}/v1/audio/transcriptions")
                .openRouterHeaders(key)
                .post(body)
                .build()
        }
        val text = try {
            json.decodeFromString<Reply>(response.body).text
        } catch (_: Exception) {
            null
        }
        return (text ?: throw AiException.InvalidOutput("Unreadable reply from OpenRouter")).trim()
    }

    companion object {
        /** About 3.8 MB of WAV per clip, far below the size limits and well inside the 60 s upstream timeout. */
        const val CLIP_SECONDS = 120.0
    }
}
