package dev.pfongkye.ideas.ai.gemini

import dev.pfongkye.ideas.ai.AiConfig
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.CloudGateway
import dev.pfongkye.ideas.ai.FormFillRunner
import dev.pfongkye.ideas.ai.FormFillWire
import dev.pfongkye.ideas.ai.FormFiller
import dev.pfongkye.ideas.ai.PromptLoader
import dev.pfongkye.ideas.ai.PromptNames
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.RawFill
import dev.pfongkye.ideas.pdf.voice.FillTarget
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Voice filling with Gemini: only the transcript and the field labels are in the request. */
class GeminiFormFiller(
    private val gateway: CloudGateway,
    private val config: AiConfig,
    private val prompts: PromptLoader,
    private val baseUrl: String = GEMINI_BASE_URL,
) : FormFiller {
    override suspend fun fill(transcript: String, targets: List<FillTarget>, language: String?): List<RawFill> {
        val model = config.model(Capability.FORM_FILLING, Provider.GEMINI)
        val system = prompts.load(PromptNames.FILL_FORM).render(mapOf("language" to (language ?: "auto")))
        return FormFillRunner(CLOUD_INPUT_CHARS) { text, chunk ->
            val body = buildJsonObject {
                put("systemInstruction", buildJsonObject { put("parts", buildJsonArray { add(buildJsonObject { put("text", system) }) }) })
                put(
                    "contents",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("role", "user")
                                put("parts", buildJsonArray { add(buildJsonObject { put("text", FormFillWire.userMessage(text, chunk)) }) })
                            },
                        )
                    },
                )
                put(
                    "generationConfig",
                    buildJsonObject {
                        put("responseMimeType", "application/json")
                        put("responseJsonSchema", FormFillWire.schema)
                    },
                )
            }
            val response = gateway.send(Capability.FORM_FILLING, Provider.GEMINI) { key -> geminiRequest(baseUrl, model, key, body) }
            parseGeminiText(response.body)
        }.run(transcript, targets)
    }

    private companion object {
        /** A cloud model has room for far more than the on-device window. */
        const val CLOUD_INPUT_CHARS = 60_000
    }
}
