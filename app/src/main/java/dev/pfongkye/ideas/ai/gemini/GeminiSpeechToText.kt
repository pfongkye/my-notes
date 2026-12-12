package dev.pfongkye.ideas.ai.gemini

import dev.pfongkye.ideas.ai.AiConfig
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.CloudGateway
import dev.pfongkye.ideas.ai.PromptLoader
import dev.pfongkye.ideas.ai.PromptNames
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.SpeechToText
import dev.pfongkye.ideas.ai.Transcript
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.Base64

class GeminiSpeechToText(
    private val gateway: CloudGateway,
    private val config: AiConfig,
    private val prompts: PromptLoader,
    private val baseUrl: String = GEMINI_BASE_URL,
) : SpeechToText {
    override suspend fun transcribe(audio: File, lang: String?): Transcript {
        val model = config.model(Capability.SPEECH_TO_TEXT, Provider.GEMINI)
        val prompt = prompts.load(PromptNames.TRANSCRIBE).render(mapOf("language" to (lang ?: "auto")))
        val encoded = withContext(Dispatchers.IO) { Base64.getEncoder().encodeToString(audio.readBytes()) }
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
                                                    put("mimeType", "audio/mp4")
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
        }
        val response = gateway.send(Capability.SPEECH_TO_TEXT, Provider.GEMINI) { key ->
            geminiRequest(baseUrl, model, key, body)
        }
        return Transcript(parseGeminiText(response.body).trim(), Provider.GEMINI, model)
    }
}
