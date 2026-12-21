package dev.pfongkye.ideas.ai

import dev.pfongkye.ideas.ai.gemini.GeminiImageReader
import dev.pfongkye.ideas.ai.gemini.GeminiSpeechToText
import dev.pfongkye.ideas.ai.gemini.GeminiStructurer
import dev.pfongkye.ideas.ai.openai.OpenAiImageReader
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
            (Capability.IMAGE_READING to Provider.GEMINI) to "g-img",
            (Capability.IMAGE_READING to Provider.OPENAI) to "o-img",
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
        assertEquals(Transcript("Bonjour le monde", Provider.GEMINI.name, "g-stt"), result)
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
        assertEquals("structure.v2", draft.promptVersion)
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

    @Test
    fun cloudStructurersRejectRepliesCutOffByTheTokenLimitSoThePipelineRetries() = runTest {
        val cut = """{"title":"Solar bench","summary":"A bench.","body_md":"- Charges phones\n- Lights at ni"""
        val gemini = newServer(json(geminiBody(cut)))
        val g = GeminiStructurer(gatewayFor(config), config, FakePromptLoader(), base(gemini))
        expectInvalid { g.structure(CaptureContent("t", null)) }
        gemini.close()
        val openAi = newServer(json(openAiChat(cut)))
        expectInvalid { OpenAiStructurer(gatewayFor(config), config, FakePromptLoader(), base(openAi)).structure(CaptureContent("t", null)) }
        openAi.close()
    }

    // OpenAI speech to text

    @Test
    fun openAiSpeechToText_sendsMultipartWithLanguage() = runTest {
        val server = newServer(json("""{"text":"Hello there","usage":{"type":"duration","seconds":3}}"""))
        val result = OpenAiSpeechToText(gatewayFor(config), config, base(server)).transcribe(audio(), "en")
        assertEquals(Transcript("Hello there", Provider.OPENAI.name, "o-stt"), result)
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
        assertEquals("structure.v2", draft.promptVersion)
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

    // Image reading

    private val imageReply = """{"text":"Hello board","mermaid":"flowchart TD\n  A --> B"}"""
    private val plainReply = """{"text":"Just words","mermaid":null}"""

    private fun image(name: String = "p.jpg") = File(tmp.newFolder(), name).apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }

    private fun partsOf(body: JsonObject) = body["contents"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray

    @Test
    fun geminiImageReader_sendsInlineImageAndParsesTextAndMermaid() = runTest {
        val server = newServer(json(geminiBody(imageReply)), json(geminiBody(plainReply)))
        val reader = GeminiImageReader(gatewayFor(config), config, FakePromptLoader(), base(server))
        val result = reader.read(image(), "image/png", "fr")
        assertEquals(ImageContent("Hello board", "flowchart TD\n  A --> B", Provider.GEMINI.name, "g-img"), result)
        val request = server.takeRequest()
        assertEquals("/v1beta/models/g-img:generateContent", request.url.encodedPath)
        assertEquals(TEST_KEY, request.headers["x-goog-api-key"])
        val body = bodyJson(server, request)
        val parts = partsOf(body)
        assertTrue(parts[0].jsonObject["text"]!!.jsonPrimitive.content.contains("lang=fr"))
        val inline = parts[1].jsonObject["inlineData"]!!.jsonObject
        assertEquals("image/png", inline["mimeType"]!!.jsonPrimitive.content)
        assertEquals("AQIDBA==", inline["data"]!!.jsonPrimitive.content)
        val generation = body["generationConfig"]!!.jsonObject
        assertEquals("application/json", generation["responseMimeType"]!!.jsonPrimitive.content)
        assertTrue(generation["responseJsonSchema"]!!.jsonObject["properties"]!!.jsonObject.containsKey("mermaid"))

        val plain = reader.read(image(), "image/jpeg", null)
        assertNull(plain.mermaid)
        assertEquals("Just words", plain.text)
        assertTrue(partsOf(bodyJson(server, server.takeRequest()))[0].jsonObject["text"]!!.jsonPrimitive.content.contains("lang=auto"))
        server.close()
    }

    @Test
    fun geminiImageReader_sendsPdfAsInlineData() = runTest {
        val server = newServer(json(geminiBody(plainReply)))
        GeminiImageReader(gatewayFor(config), config, FakePromptLoader(), base(server)).read(image("d.pdf"), "application/pdf", null)
        val inline = partsOf(bodyJson(server, server.takeRequest()))[1].jsonObject["inlineData"]!!.jsonObject
        assertEquals("application/pdf", inline["mimeType"]!!.jsonPrimitive.content)
        server.close()
    }

    @Test
    fun geminiImageReader_stripsCodeFenceFromMermaidAndDropsBlank() = runTest {
        val fenced = """{"text":"t","mermaid":"```mermaid\ngraph LR\n A-->B\n```"}"""
        val blank = """{"text":"t","mermaid":"  "}"""
        val server = newServer(json(geminiBody(fenced)), json(geminiBody(blank)))
        val reader = GeminiImageReader(gatewayFor(config), config, FakePromptLoader(), base(server))
        assertEquals("graph LR\n A-->B", reader.read(image(), "image/jpeg", null).mermaid)
        assertNull(reader.read(image(), "image/jpeg", null).mermaid)
        server.close()
    }

    @Test
    fun geminiImageReader_refusesOversizedAndUnsupportedFilesWithoutSending() = runTest {
        val server = newServer(json(geminiBody(plainReply)))
        val big = File(tmp.newFolder(), "big.jpg").apply {
            java.io.RandomAccessFile(this, "rw").use { it.setLength(15L * 1024 * 1024) }
        }
        val reader = GeminiImageReader(gatewayFor(config), config, FakePromptLoader(), base(server))
        try {
            reader.read(big, "image/jpeg", null)
            fail("expected FileTooLarge")
        } catch (e: AiException.FileTooLarge) {
            assertFalse(e.retryable)
        }
        try {
            reader.read(image(), "image/gif", null)
            fail("expected UnsupportedFile")
        } catch (e: AiException.UnsupportedFile) {
            assertFalse(e.retryable)
        }
        assertEquals(0, server.requestCount)
        server.close()
    }

    @Test
    fun geminiImageReader_badRepliesAreInvalidOutput() = runTest {
        val server = newServer(
            json(geminiBody("not json")),
            json(geminiBody("""{"mermaid":null}""")),
            json("""{"promptFeedback":{"blockReason":"SAFETY"}}"""),
        )
        val reader = GeminiImageReader(gatewayFor(config), config, FakePromptLoader(), base(server))
        repeat(3) { expectInvalid { reader.read(image(), "image/jpeg", null) } }
        server.close()
    }

    @Test
    fun openAiImageReader_sendsImageUrlDataUriAndParsesReply() = runTest {
        val server = newServer(json(openAiChat(imageReply)), json(openAiChat(plainReply)))
        val reader = OpenAiImageReader(gatewayFor(config), config, FakePromptLoader(), base(server))
        val result = reader.read(image(), "image/webp", "en")
        assertEquals(ImageContent("Hello board", "flowchart TD\n  A --> B", Provider.OPENAI.name, "o-img"), result)
        val request = server.takeRequest()
        assertEquals("/v1/chat/completions", request.url.encodedPath)
        assertEquals("Bearer $TEST_KEY", request.headers["Authorization"])
        val body = bodyJson(server, request)
        assertEquals("o-img", body["model"]!!.jsonPrimitive.content)
        val content = body["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray
        assertEquals("text", content[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertTrue(content[0].jsonObject["text"]!!.jsonPrimitive.content.contains("lang=en"))
        assertEquals("image_url", content[1].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals(
            "data:image/webp;base64,AQIDBA==",
            content[1].jsonObject["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content,
        )
        val format = body["response_format"]!!.jsonObject
        assertEquals("json_schema", format["type"]!!.jsonPrimitive.content)
        assertNull(reader.read(image(), "image/jpeg", null).mermaid)
        server.close()
    }

    @Test
    fun openAiImageReader_sendsPdfAsFilePart() = runTest {
        val server = newServer(json(openAiChat(plainReply)))
        OpenAiImageReader(gatewayFor(config), config, FakePromptLoader(), base(server)).read(image("d.pdf"), "application/pdf", null)
        val part = bodyJson(server, server.takeRequest())["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray[1].jsonObject
        assertEquals("file", part["type"]!!.jsonPrimitive.content)
        val file = part["file"]!!.jsonObject
        assertEquals("data:application/pdf;base64,AQIDBA==", file["file_data"]!!.jsonPrimitive.content)
        assertTrue(file["filename"]!!.jsonPrimitive.content.endsWith(".pdf"))
        server.close()
    }

    @Test
    fun openAiImageReader_guardsAndBadReplies() = runTest {
        val server = newServer(json(openAiChat(null, refusal = "no")), json(openAiChat("{bad")))
        val reader = OpenAiImageReader(gatewayFor(config), config, FakePromptLoader(), base(server))
        try {
            reader.read(image(), "image/heic", null)
            fail("expected UnsupportedFile")
        } catch (_: AiException.UnsupportedFile) {
        }
        val big = File(tmp.newFolder(), "big.pdf").apply {
            java.io.RandomAccessFile(this, "rw").use { it.setLength(15L * 1024 * 1024) }
        }
        try {
            reader.read(big, "application/pdf", null)
            fail("expected FileTooLarge")
        } catch (_: AiException.FileTooLarge) {
        }
        assertEquals(0, server.requestCount)
        repeat(2) { expectInvalid { reader.read(image(), "image/jpeg", null) } }
        server.close()
    }

    @Test
    fun imageReaders_mapHttpErrors() = runTest {
        val gemini = newServer(json("{}", 429), json("{}", 429))
        val g = expectHttp { GeminiImageReader(gatewayFor(config), config, FakePromptLoader(), base(gemini)).read(image(), "image/jpeg", null) }
        assertTrue(g.retryable)
        gemini.close()
        val openai = newServer(json("{}", 401))
        val o = expectHttp { OpenAiImageReader(gatewayFor(config), config, FakePromptLoader(), base(openai)).read(image(), "image/jpeg", null) }
        assertFalse(o.retryable)
        assertEquals(401, o.code)
        openai.close()
    }

    private suspend fun expectHttp(block: suspend () -> Unit): AiException.Http {
        try {
            block()
        } catch (e: AiException.Http) {
            return e
        }
        fail("expected Http")
        throw AssertionError()
    }

    @Test
    fun structurersSendLabeledSectionsWhenThereAreImages() = runTest {
        val server = newServer(json(geminiBody(DRAFT_JSON)))
        GeminiStructurer(gatewayFor(config), config, FakePromptLoader(), base(server))
            .structure(CaptureContent("spoken", null, listOf("page one"), listOf("graph TD\n A-->B")))
        val text = partsOf(bodyJson(server, server.takeRequest()))[0].jsonObject["text"]!!.jsonPrimitive.content
        assertTrue(text.contains("spoken"))
        assertTrue(text.contains("page one"))
        assertTrue(text.contains("```mermaid\ngraph TD\n A-->B\n```"))
        server.close()
    }
}
