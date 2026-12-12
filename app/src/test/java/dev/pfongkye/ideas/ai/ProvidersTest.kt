package dev.pfongkye.ideas.ai

import dev.pfongkye.ideas.ai.gemini.GeminiSpeechToText
import dev.pfongkye.ideas.ai.gemini.GeminiStructurer
import dev.pfongkye.ideas.ai.openai.OpenAiSpeechToText
import dev.pfongkye.ideas.ai.openai.OpenAiStructurer
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProvidersTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val config = FakeConfig(
        models = mutableMapOf(
            (Capability.SPEECH_TO_TEXT to Provider.GEMINI) to "g-stt",
            (Capability.STRUCTURING to Provider.GEMINI) to "g-struct",
            (Capability.SPEECH_TO_TEXT to Provider.OPENAI) to "o-stt",
            (Capability.STRUCTURING to Provider.OPENAI) to "o-struct",
        ),
    )

    private fun audio() = File(tmp.newFolder(), "audio.m4a").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }

    private fun base(server: MockWebServer) = server.url("/").toString()

    private fun geminiBody(text: String, finish: String = "STOP") = """
        {"candidates":[{"content":{"parts":[{"text":${Json.encodeToString(kotlinx.serialization.serializer<String>(), text)}}],"role":"model"},"finishReason":"$finish","index":0}],
         "usageMetadata":{"promptTokenCount":120,"candidatesTokenCount":80,"totalTokenCount":200},"modelVersion":"g-struct"}
    """.trimIndent()

    private fun openAiChat(content: String?, refusal: String? = null) = buildString {
        append("""{"id":"chatcmpl-1","object":"chat.completion","choices":[{"index":0,"message":{"role":"assistant","content":""")
        append(content?.let { Json.encodeToString(kotlinx.serialization.serializer<String>(), it) } ?: "null")
        append(""","refusal":""")
        append(refusal?.let { "\"$it\"" } ?: "null")
        append("""},"finish_reason":"stop"}],"usage":{"total_tokens":200}}""")
    }

    private suspend fun expectInvalid(block: suspend () -> Unit) {
        try {
            block()
            fail("expected InvalidOutput")
        } catch (e: AiException.InvalidOutput) {
            assertFalse(e.retryable)
        }
    }

    private fun bodyJson(server: MockWebServer, request: mockwebserver3.RecordedRequest): JsonObject =
        Json.parseToJsonElement(request.body!!.utf8()).jsonObject

    // Gemini speech to text

    @Test
    fun geminiSpeechToText_refusesOversizedAudioWithoutSendingIt() = runTest {
        val server = newServer(json(geminiBody("x")))
        val big = File(tmp.newFolder(), "big.m4a").apply {
            java.io.RandomAccessFile(this, "rw").use { it.setLength(15L * 1024 * 1024) }
        }
        try {
            GeminiSpeechToText(gatewayFor(config), config, FakePromptLoader(), base(server)).transcribe(big, null)
            fail("expected AudioTooLarge")
        } catch (e: AiException.AudioTooLarge) {
            assertEquals(0, server.requestCount)
        }
    }

    @Test
    fun geminiSpeechToText_sendsInlineAudioAndParsesTranscript() = runTest {
        val server = newServer(json(geminiBody("Bonjour le monde")))
        val result = GeminiSpeechToText(gatewayFor(config), config, FakePromptLoader(), base(server))
            .transcribe(audio(), "fr")
        assertEquals(Transcript("Bonjour le monde", Provider.GEMINI, "g-stt"), result)
        val request = server.takeRequest()
        assertEquals("/v1beta/models/g-stt:generateContent", request.url.encodedPath)
        assertEquals(TEST_KEY, request.headers["x-goog-api-key"])
        val parts = bodyJson(server, request)["contents"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray
        assertTrue(parts[0].jsonObject["text"]!!.jsonPrimitive.content.contains("lang=fr"))
        val inline = parts[1].jsonObject["inlineData"]!!.jsonObject
        assertEquals("audio/mp4", inline["mimeType"]!!.jsonPrimitive.content)
        assertEquals("AQIDBA==", inline["data"]!!.jsonPrimitive.content)
        server.close()
    }

    @Test
    fun geminiSpeechToText_autoLanguageAndBlockedReplies() = runTest {
        val server = newServer(
            json(geminiBody("hello")),
            json("""{"promptFeedback":{"blockReason":"SAFETY"}}"""),
            json(geminiBody("cut", finish = "MAX_TOKENS")),
            json("""{"candidates":[]}"""),
        )
        val stt = GeminiSpeechToText(gatewayFor(config), config, FakePromptLoader(), base(server))
        stt.transcribe(audio(), null)
        val parts = bodyJson(server, server.takeRequest())["contents"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray
        assertTrue(parts[0].jsonObject["text"]!!.jsonPrimitive.content.contains("lang=auto"))
        repeat(3) { expectInvalid { stt.transcribe(audio(), null) } }
        server.close()
    }

    // Gemini structuring

    @Test
    fun geminiStructurer_sendsSchemaAndParsesDraft() = runTest {
        val server = newServer(json(geminiBody(DRAFT_JSON)))
        val draft = GeminiStructurer(gatewayFor(config), config, FakePromptLoader(), base(server))
            .structure(CaptureContent("some transcript", "fr"))
        assertEquals("Solar bench", draft.title)
        assertEquals(listOf("solar", "urban"), draft.tags)
        assertEquals("structure.v1", draft.promptVersion)
        val request = server.takeRequest()
        assertEquals("/v1beta/models/g-struct:generateContent", request.url.encodedPath)
        assertEquals(TEST_KEY, request.headers["x-goog-api-key"])
        val body = bodyJson(server, request)
        val generation = body["generationConfig"]!!.jsonObject
        assertEquals("application/json", generation["responseMimeType"]!!.jsonPrimitive.content)
        assertTrue(generation["responseJsonSchema"]!!.jsonObject["properties"]!!.jsonObject.containsKey("body_md"))
        assertTrue(
            body["systemInstruction"]!!.jsonObject["parts"]!!.jsonArray[0].jsonObject["text"]!!
                .jsonPrimitive.content.contains("lang=fr"),
        )
        assertEquals(
            "some transcript",
            body["contents"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
        )
        server.close()
    }

    @Test
    fun geminiStructurer_badRepliesAreInvalidOutput() = runTest {
        val server = newServer(
            json(geminiBody("this is not json")),
            json(geminiBody("""{"title":"","body_md":""}""")),
            json("""{"promptFeedback":{"blockReason":"OTHER"}}"""),
            json("garbage"),
        )
        val structurer = GeminiStructurer(gatewayFor(config), config, FakePromptLoader(), base(server))
        repeat(4) { expectInvalid { structurer.structure(CaptureContent("t", null)) } }
        server.close()
    }

    // OpenAI speech to text

    @Test
    fun openAiSpeechToText_sendsMultipartWithLanguage() = runTest {
        val server = newServer(json("""{"text":"Hello there","usage":{"type":"duration","seconds":3}}"""))
        val result = OpenAiSpeechToText(gatewayFor(config), config, base(server)).transcribe(audio(), "en")
        assertEquals(Transcript("Hello there", Provider.OPENAI, "o-stt"), result)
        val request = server.takeRequest()
        assertEquals("/v1/audio/transcriptions", request.url.encodedPath)
        assertEquals("Bearer $TEST_KEY", request.headers["Authorization"])
        assertTrue(request.headers["Content-Type"]!!.startsWith("multipart/form-data"))
        val body = request.body!!.utf8()
        assertTrue(body.contains("name=\"model\"\r\n\r\no-stt"))
        assertTrue(body.contains("name=\"language\"\r\n\r\nen"))
        assertTrue(body.contains("name=\"response_format\"\r\n\r\njson"))
        assertTrue(body.contains("filename=\"audio.m4a\""))
        assertTrue(body.contains("Content-Type: audio/mp4"))
        server.close()
    }

    @Test
    fun openAiSpeechToText_omitsLanguageWhenAuto_andRejectsUnreadableReply() = runTest {
        val server = newServer(json("""{"text":"hi"}"""), json("""{"nothing":1}"""), json("nope"))
        val stt = OpenAiSpeechToText(gatewayFor(config), config, base(server))
        stt.transcribe(audio(), null)
        assertFalse(server.takeRequest().body!!.utf8().contains("name=\"language\""))
        repeat(2) { expectInvalid { stt.transcribe(audio(), null) } }
        server.close()
    }

    // OpenAI structuring

    @Test
    fun openAiStructurer_sendsStrictSchemaAndParsesDraft() = runTest {
        val server = newServer(json(openAiChat(DRAFT_JSON)))
        val draft = OpenAiStructurer(gatewayFor(config), config, FakePromptLoader(), base(server))
            .structure(CaptureContent("some transcript", null))
        assertEquals("Solar bench", draft.title)
        assertEquals("structure.v1", draft.promptVersion)
        val request = server.takeRequest()
        assertEquals("/v1/chat/completions", request.url.encodedPath)
        assertEquals("Bearer $TEST_KEY", request.headers["Authorization"])
        val body = bodyJson(server, request)
        assertEquals("o-struct", body["model"]!!.jsonPrimitive.content)
        assertNull(body["temperature"])
        assertNull(body["max_tokens"])
        val format = body["response_format"]!!.jsonObject
        assertEquals("json_schema", format["type"]!!.jsonPrimitive.content)
        val schema = format["json_schema"]!!.jsonObject
        assertEquals("true", schema["strict"]!!.jsonPrimitive.content)
        assertEquals("false", schema["schema"]!!.jsonObject["additionalProperties"]!!.jsonPrimitive.content)
        assertEquals(5, schema["schema"]!!.jsonObject["required"]!!.jsonArray.size)
        val messages = body["messages"]!!.jsonArray
        assertEquals("system", messages[0].jsonObject["role"]!!.jsonPrimitive.content)
        assertTrue(messages[0].jsonObject["content"]!!.jsonPrimitive.content.contains("lang=auto"))
        assertEquals("some transcript", messages[1].jsonObject["content"]!!.jsonPrimitive.content)
        server.close()
    }

    @Test
    fun openAiStructurer_refusalEmptyAndMalformedAreInvalidOutput() = runTest {
        val server = newServer(
            json(openAiChat(null, refusal = "I cannot help")),
            json(openAiChat(null)),
            json("""{"choices":[]}"""),
            json(openAiChat("{not json")),
        )
        val structurer = OpenAiStructurer(gatewayFor(config), config, FakePromptLoader(), base(server))
        repeat(4) { expectInvalid { structurer.structure(CaptureContent("t", null)) } }
        server.close()
    }
}
