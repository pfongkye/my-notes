package dev.pfongkye.ideas.ai.gemini

import dev.pfongkye.ideas.ai.AiConfig
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.CaptureContent
import dev.pfongkye.ideas.ai.CloudGateway
import dev.pfongkye.ideas.ai.IdeaDraft
import dev.pfongkye.ideas.ai.IdeaDraftParser
import dev.pfongkye.ideas.ai.PromptLoader
import dev.pfongkye.ideas.ai.PromptNames
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.Structurer
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class GeminiStructurer(
    private val gateway: CloudGateway,
    private val config: AiConfig,
    private val prompts: PromptLoader,
    private val baseUrl: String = GEMINI_BASE_URL,
) : Structurer {
    override suspend fun structure(input: CaptureContent): IdeaDraft {
        val model = config.model(Capability.STRUCTURING, Provider.GEMINI)
        val prompt = prompts.load(PromptNames.structurePrompt(input.kind))
        val system = prompt.render(mapOf("language" to (input.languageHint ?: "auto"), "kind" to input.kind.name))
        val body = buildJsonObject {
            put(
                "systemInstruction",
                buildJsonObject {
                    put("parts", buildJsonArray { add(buildJsonObject { put("text", system) }) })
                },
            )
            put(
                "contents",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put(
                                "parts",
                                buildJsonArray { add(buildJsonObject { put("text", input.toPromptText()) }) },
                            )
                        },
                    )
                },
            )
            put(
                "generationConfig",
                buildJsonObject {
                    put("responseMimeType", "application/json")
                    put("responseJsonSchema", IdeaDraftParser.schemaFor(input.kind))
                },
            )
        }
        val response = gateway.send(Capability.STRUCTURING, Provider.GEMINI) { key ->
            geminiRequest(baseUrl, model, key, body)
        }
        return IdeaDraftParser.parse(parseGeminiText(response.body), content = input).copy(promptVersion = prompt.version)
    }
}
