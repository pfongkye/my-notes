package dev.pfongkye.ideas.ai

import dev.pfongkye.ideas.ai.gemini.GeminiStructurer
import dev.pfongkye.ideas.ai.openai.OpenAiStructurer
import dev.pfongkye.ideas.ai.openrouter.OpenRouterStructurer
import dev.pfongkye.ideas.data.CardKind
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** TODO and NOTE captures use prompt v3 and the v3 schema on every provider. IDEA keeps v2 and the old schema. */
class TaskStructuringProvidersTest {
    private val config = FakeConfig(
        models = mutableMapOf(
            (Capability.STRUCTURING to Provider.GEMINI) to "g-struct",
            (Capability.STRUCTURING to Provider.OPENAI) to "o-struct",
            (Capability.STRUCTURING to Provider.OPENROUTER) to "r-struct",
        ),
    )
    private val zone = ZoneId.of("Europe/Paris")
    private val capturedAt = ZonedDateTime.of(2025, 6, 3, 15, 20, 0, 0, zone).toInstant().toEpochMilli()

    private fun todo(kind: CardKind = CardKind.TODO) = CaptureContent("buy milk tomorrow", "en", kind = kind, capturedAt = capturedAt, zone = zone.id)

    private val reply =
        """{"title":"Errands","summary":"s","body_md":"- Buy milk","tags":["errands"],"open_questions":[],""" +
            """"tasks":[{"text":"Buy milk","due":"2025-06-04","due_text":"tomorrow"}],"event":{"start":"","end":"","all_day":false,"text":""}}"""

    private fun quote(s: String) = Json.encodeToString(kotlinx.serialization.serializer<String>(), s)
    private fun geminiBody(text: String) = """{"candidates":[{"content":{"parts":[{"text":${quote(text)}}],"role":"model"},"finishReason":"STOP","index":0}]}"""
    private fun chat(text: String) = """{"choices":[{"index":0,"message":{"role":"assistant","content":${quote(text)}}}]}"""
    private fun base(server: MockWebServer) = server.url("/").toString().trimEnd('/')
    private fun body(server: MockWebServer): JsonObject = Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject

    private fun systemOf(body: JsonObject) = body["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonPrimitive.content
    private fun userOf(body: JsonObject) = body["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonPrimitive.content
    private fun schemaOf(body: JsonObject) = body["response_format"]!!.jsonObject["json_schema"]!!.jsonObject["schema"]!!.jsonObject

    @Test
    fun openAiTodoSendsV3PromptAndSchemaAndReturnsTasks() = runTest {
        val server = newServer(json(chat(reply)))
        val draft = OpenAiStructurer(gatewayFor(config), config, FakePromptLoader(), base(server)).structure(todo())
        assertEquals("structure.v3", draft.promptVersion)
        assertEquals(listOf("Buy milk"), draft.tasks.map { it.text })
        assertEquals(draft.tasks[0].dueAt, ZonedDateTime.of(2025, 6, 4, 9, 0, 0, 0, zone).toInstant().toEpochMilli())
        val b = body(server)
        assertTrue(systemOf(b).startsWith("PROMPT structure.v3"))
        assertEquals(IdeaDraftParser.schemaV3, schemaOf(b))
        assertEquals(7, schemaOf(b)["required"]!!.jsonArray.size)
        assertTrue(userOf(b).startsWith("Capture date: 2025-06-03 15:20 (Tuesday), time zone Europe/Paris"))
        server.close()
    }

    @Test
    fun openAiIdeaKeepsV2PromptOldSchemaAndBareInput() = runTest {
        val server = newServer(json(chat(DRAFT_JSON)))
        val draft = OpenAiStructurer(gatewayFor(config), config, FakePromptLoader(), base(server))
            .structure(CaptureContent("some transcript", null, kind = CardKind.IDEA, capturedAt = capturedAt, zone = zone.id))
        assertEquals("structure.v2", draft.promptVersion)
        assertTrue(draft.tasks.isEmpty())
        val b = body(server)
        assertTrue(systemOf(b).startsWith("PROMPT structure.v2"))
        assertEquals(IdeaDraftParser.schema, schemaOf(b))
        assertEquals("some transcript", userOf(b))
        server.close()
    }

    @Test
    fun openRouterNoteUsesV3() = runTest {
        val server = newServer(json(chat(reply)))
        val draft = OpenRouterStructurer(gatewayFor(config), config, FakePromptLoader(), base(server)).structure(todo(CardKind.NOTE))
        assertEquals("structure.v3", draft.promptVersion)
        assertEquals(1, draft.tasks.size)
        val b = body(server)
        assertEquals(IdeaDraftParser.schemaV3, schemaOf(b))
        server.close()
    }

    @Test
    fun geminiTodoSendsV3SchemaAndIdeaKeepsTheOld() = runTest {
        val server = newServer(json(geminiBody(reply)), json(geminiBody(DRAFT_JSON)))
        val structurer = GeminiStructurer(gatewayFor(config), config, FakePromptLoader(), base(server))
        val draft = structurer.structure(todo())
        assertEquals("structure.v3", draft.promptVersion)
        assertEquals(1, draft.tasks.size)
        val first = body(server)
        assertEquals(IdeaDraftParser.schemaV3, first["generationConfig"]!!.jsonObject["responseJsonSchema"])
        assertTrue(first["systemInstruction"]!!.jsonObject["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content.startsWith("PROMPT structure.v3"))

        val idea = structurer.structure(CaptureContent("x", null))
        assertEquals("structure.v2", idea.promptVersion)
        assertEquals(IdeaDraftParser.schema, body(server)["generationConfig"]!!.jsonObject["responseJsonSchema"])
        server.close()
    }

    @Test
    fun aTodoReplyWithoutTasksIsAPlainCard() = runTest {
        val server = newServer(json(chat(DRAFT_JSON)), json(chat("""{"title":"T","summary":"","body_md":"b","tags":[],"open_questions":[],"tasks":42,"event":7}""")))
        val structurer = OpenAiStructurer(gatewayFor(config), config, FakePromptLoader(), base(server))
        repeat(2) {
            val draft = structurer.structure(todo())
            assertTrue(draft.tasks.isEmpty())
            assertEquals(null, draft.event)
        }
        server.close()
    }

    @Test
    fun theRealPromptFilesExistWithTheirPlaceholders() {
        val dir = java.io.File("src/main/assets/prompts")
        listOf("structure.v3", "structure-ondevice.v3", "structure-ondevice-retry.v2").forEach { name ->
            val text = java.io.File(dir, "$name.txt").readText()
            assertTrue(name, text.contains("{{language}}") && text.contains("{{kind}}"))
            assertTrue(name, text.contains("due_text") && text.contains("\"event\""))
        }
        assertTrue(java.io.File(dir, "structure-ondevice.v3.txt").readText().contains("{{input}}"))
        assertTrue(java.io.File(dir, "structure-ondevice-retry.v2.txt").readText().contains("{{input}}"))
        assertEquals("structure.v2", PromptNames.structurePrompt(CardKind.IDEA))
        assertEquals("structure.v3", PromptNames.structurePrompt(CardKind.TODO))
        assertEquals("structure-ondevice.v2", PromptNames.structureOnDevicePrompt(CardKind.IDEA, false))
        assertEquals("structure-ondevice-retry.v1", PromptNames.structureOnDevicePrompt(CardKind.IDEA, true))
        assertEquals("structure-ondevice.v3", PromptNames.structureOnDevicePrompt(CardKind.NOTE, false))
        assertEquals("structure-ondevice-retry.v2", PromptNames.structureOnDevicePrompt(CardKind.TODO, true))
    }
}
