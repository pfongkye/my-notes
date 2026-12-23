package dev.pfongkye.ideas.ai.gemini

import dev.pfongkye.ideas.ai.AiConfig
import dev.pfongkye.ideas.ai.Answerer
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.CloudGateway
import dev.pfongkye.ideas.ai.Provider
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Ask my ideas with Gemini: the request holds the instructions, the text of the retrieved cards and the question, nothing else. */
class GeminiAnswerer(
    private val gateway: CloudGateway,
    private val config: AiConfig,
    private val baseUrl: String = GEMINI_BASE_URL,
) : Answerer {
    override suspend fun answer(system: String, user: String): String {
        val model = config.model(Capability.ANSWERING, Provider.GEMINI)
        val body = buildJsonObject {
            put("systemInstruction", buildJsonObject { put("parts", buildJsonArray { add(buildJsonObject { put("text", system) }) }) })
            put(
                "contents",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put("parts", buildJsonArray { add(buildJsonObject { put("text", user) }) })
                        },
                    )
                },
            )
        }
        val response = gateway.send(Capability.ANSWERING, Provider.GEMINI) { key -> geminiRequest(baseUrl, model, key, body) }
        return parseGeminiText(response.body)
    }
}
