package dev.pfongkye.ideas.ai

import dev.pfongkye.ideas.ai.ondevice.AudioDecoder
import dev.pfongkye.ideas.ai.ondevice.PcmAudio
import dev.pfongkye.ideas.ai.openrouter.OpenRouterEmbeddingClient
import dev.pfongkye.ideas.ai.openrouter.OpenRouterFormFiller
import dev.pfongkye.ideas.ai.openrouter.OpenRouterImageReader
import dev.pfongkye.ideas.ai.openrouter.OpenRouterSpeechToText
import dev.pfongkye.ideas.ai.openrouter.OpenRouterStructurer
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.math.sin

class OpenRouterTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val config = FakeConfig(
        providers = mutableMapOf(
            Capability.STRUCTURING to Provider.OPENROUTER,
            Capability.IMAGE_READING to Provider.OPENROUTER,
            Capability.SPEECH_TO_TEXT to Provider.OPENROUTER,
        ),
        models = mutableMapOf(
            (Capability.STRUCTURING to Provider.OPENROUTER) to "vendor/struct",
            (Capability.IMAGE_READING to Provider.OPENROUTER) to "vendor/vision",
            (Capability.SPEECH_TO_TEXT to Provider.OPENROUTER) to "vendor/stt",
        ),
    )

    private fun base(server: MockWebServer) = server.url("/api").toString()

    private fun chat(content: String) =
        """{"id":"gen-1","provider":"Google","model":"vendor/struct","choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant","content":${Json.encodeToString(kotlinx.serialization.serializer<String>(), content)}}}],"usage":{"total_tokens":10}}"""

    private fun bodyOf(request: RecordedRequest): JsonObject = Json.parseToJsonElement(request.body!!.utf8()).jsonObject

    private fun image() = File(tmp.newFolder(), "i.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }

    private fun structurer(server: MockWebServer, c: AiConfig = config) =
        OpenRouterStructurer(gatewayFor(c), c, FakePromptLoader(), base(server))

    // Structuring

    @Test
    fun structurer_sendsChatRequestWithAttributionAndDataPolicy() = runTest {
        val server = newServer(json(chat(DRAFT_JSON)))
        val draft = structurer(server).structure(CaptureContent("hello", "en"))
        assertEquals("Solar bench", draft.title)
        val request = server.takeRequest()
        assertEquals("/api/v1/chat/completions", request.url.encodedPath)
        assertEquals("Bearer $TEST_KEY", request.headers["Authorization"])
        assertTrue(request.headers["HTTP-Referer"]!!.startsWith("https://"))
        assertEquals("Ideas", request.headers["X-Title"])
        assertEquals("Ideas", request.headers["X-OpenRouter-Title"])
        val body = bodyOf(request)
        assertEquals("vendor/struct", body["model"]!!.jsonPrimitive.content)
        assertEquals("json_schema", body["response_format"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("deny", body["provider"]!!.jsonObject["data_collection"]!!.jsonPrimitive.content)
        assertEquals("hello", body["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonPrimitive.content)
        server.close()
    }

    @Test
    fun structurer_omitsProviderPreferencesWhenDataCollectionSettingIsOff() = runTest {
        val server = newServer(json(chat(DRAFT_JSON)))
        val off = FakeConfig(
            providers = config.providers,
            models = config.models,
            openRouterDenyDataCollection = false,
        )
        structurer(server, off).structure(CaptureContent("hello", null))
        assertNull(bodyOf(server.takeRequest())["provider"])
        server.close()
    }

    @Test
    fun structurer_acceptsAReplyThatIgnoredTheSchema() = runTest {
        // A model without structured output support may wrap the JSON in a code fence and prose.
        val server = newServer(json(chat("Here is the card:\n```json\n$DRAFT_JSON\n```")))
        val draft = structurer(server).structure(CaptureContent("hello", null))
        assertEquals("Solar bench", draft.title)
        assertEquals(listOf("solar", "urban"), draft.tags.sorted())
        server.close()
    }

    @Test
    fun structurer_rejectsEmptyAndRefusedReplies() = runTest {
        for (reply in listOf(
            """{"choices":[]}""",
            """{"choices":[{"message":{"content":null,"refusal":"no"}}]}""",
            """{"choices":[{"message":{"content":"  "}}]}""",
            "not json",
        )) {
            val server = newServer(json(reply))
            try {
                structurer(server).structure(CaptureContent("hello", null))
                fail("expected InvalidOutput")
            } catch (e: AiException.InvalidOutput) {
                assertTrue(e.message.orEmpty().contains("OpenRouter"))
            }
            server.close()
        }
    }

    // Image reading

    @Test
    fun imageReader_sendsImageAndParsesReply() = runTest {
        val server = newServer(json(chat("""{"text":"Whiteboard","mermaid":null}""")))
        val result = OpenRouterImageReader(gatewayFor(config), config, FakePromptLoader(), base(server))
            .read(image(), "image/jpeg", "en")
        assertEquals("Whiteboard", result.text)
        assertEquals(Provider.OPENROUTER.name, result.provider)
        assertEquals("vendor/vision", result.model)
        val body = bodyOf(server.takeRequest())
        val part = body["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray[1].jsonObject
        assertEquals("image_url", part["type"]!!.jsonPrimitive.content)
        assertTrue(part["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content.startsWith("data:image/jpeg;base64,"))
        assertEquals("deny", body["provider"]!!.jsonObject["data_collection"]!!.jsonPrimitive.content)
        server.close()
    }

    @Test
    fun imageReader_sendsPdfAsFilePart() = runTest {
        val server = newServer(json(chat("""{"text":"Page","mermaid":null}""")))
        OpenRouterImageReader(gatewayFor(config), config, FakePromptLoader(), base(server))
            .read(image(), "application/pdf", null)
        val part = bodyOf(server.takeRequest())["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray[1].jsonObject
        assertEquals("file", part["type"]!!.jsonPrimitive.content)
        assertTrue(part["file"]!!.jsonObject["file_data"]!!.jsonPrimitive.content.startsWith("data:application/pdf;base64,"))
        server.close()
    }

    @Test
    fun imageReader_refusesOtherFileTypesWithoutARequest() = runTest {
        val server = newServer(json("{}"))
        try {
            OpenRouterImageReader(gatewayFor(config), config, FakePromptLoader(), base(server)).read(image(), "image/gif", null)
            fail("expected UnsupportedFile")
        } catch (_: AiException.UnsupportedFile) {
            assertEquals(0, server.requestCount)
        }
        server.close()
    }

    // Speech to text

    private class ToneDecoder(private val seconds: Int) : AudioDecoder {
        override fun decode(file: File): PcmAudio {
            val rate = 16_000
            val samples = ShortArray(seconds * rate) { (sin(it * 0.05) * 8000).toInt().toShort() }
            return PcmAudio(samples, rate)
        }
    }

    private fun stt(server: MockWebServer, seconds: Int, c: AiConfig = config) =
        OpenRouterSpeechToText(gatewayFor(c), c, ToneDecoder(seconds), base(server))

    @Test
    fun speech_sendsWavInputAudioAsJson() = runTest {
        val server = newServer(json("""{"text":" Bonjour le monde ","usage":{"seconds":3}}"""))
        val result = stt(server, 3).transcribe(File("a.m4a"), "fr-CA")
        assertEquals(Transcript("Bonjour le monde", Provider.OPENROUTER.name, "vendor/stt"), result)
        val request = server.takeRequest()
        assertEquals("/api/v1/audio/transcriptions", request.url.encodedPath)
        assertEquals("Bearer $TEST_KEY", request.headers["Authorization"])
        val body = bodyOf(request)
        assertEquals("vendor/stt", body["model"]!!.jsonPrimitive.content)
        assertEquals("fr", body["language"]!!.jsonPrimitive.content)
        assertEquals("wav", body["input_audio"]!!.jsonObject["format"]!!.jsonPrimitive.content)
        val wav = java.util.Base64.getDecoder().decode(body["input_audio"]!!.jsonObject["data"]!!.jsonPrimitive.content)
        assertEquals("RIFF", String(wav, 0, 4))
        assertEquals("deny", body["provider"]!!.jsonObject["data_collection"]!!.jsonPrimitive.content)
        server.close()
    }

    @Test
    fun speech_cutsLongRecordingsIntoClipsAndJoinsTheText() = runTest {
        val server = newServer(
            json("""{"text":"one two three four"}"""),
            json("""{"text":"three four five six"}"""),
        )
        val result = stt(server, 150).transcribe(File("a.m4a"), null)
        assertEquals(2, server.requestCount)
        assertEquals("one two three four five six", result.text)
        assertNull(bodyOf(server.takeRequest())["language"])
        server.close()
    }

    @Test
    fun speech_doesNotSendSilence() = runTest {
        val server = newServer(json("""{"text":"x"}"""))
        val silent = object : AudioDecoder {
            override fun decode(file: File) = PcmAudio(ShortArray(16_000 * 5), 16_000)
        }
        val result = OpenRouterSpeechToText(gatewayFor(config), config, silent, base(server)).transcribe(File("a.m4a"), null)
        assertEquals("", result.text)
        assertEquals(0, server.requestCount)
        server.close()
    }

    @Test
    fun speech_rejectsAnUnreadableReply() = runTest {
        val server = newServer(json("""{"nope":1}"""))
        try {
            stt(server, 3).transcribe(File("a.m4a"), null)
            fail("expected InvalidOutput")
        } catch (_: AiException.InvalidOutput) {
        }
        server.close()
    }

    // N4: nothing leaves the phone without a key, with the privacy switch on, or when the step runs on the device

    private suspend fun requestsFor(config: FakeConfig, secrets: SecretStore): Pair<AiException, Int> {
        var caught: AiException? = null
        var total = 0
        for (step in Capability.entries) {
            val server = newServer(json("{}"))
            val gateway = gatewayFor(config, secrets)
            try {
                when (step) {
                    Capability.STRUCTURING -> OpenRouterStructurer(gateway, config, FakePromptLoader(), base(server)).structure(CaptureContent("x", null))
                    Capability.IMAGE_READING -> OpenRouterImageReader(gateway, config, FakePromptLoader(), base(server)).read(image(), "image/png", null)
                    Capability.SPEECH_TO_TEXT -> OpenRouterSpeechToText(gateway, config, ToneDecoder(2), base(server)).transcribe(File("a"), null)
                    Capability.FORM_FILLING -> OpenRouterFormFiller(gateway, config, FakePromptLoader(), base(server))
                        .fill("x", listOf(dev.pfongkye.ideas.pdf.voice.FillTarget("p1t1", 0, dev.pfongkye.ideas.pdf.voice.TargetKind.TEXT, "NOM")), null)
                    Capability.EMBEDDINGS -> OpenRouterEmbeddingClient(gateway, config, base(server)).embed(listOf("x"))
                    Capability.ANSWERING -> dev.pfongkye.ideas.ai.openrouter.OpenRouterAnswerer(gateway, config, base(server)).answer("s", "u")
                }
                fail("expected a refusal")
            } catch (e: AiException) {
                caught = e
            }
            total += server.requestCount
            server.close()
        }
        return caught!! to total
    }

    @Test
    fun noKey_noRequest() = runTest {
        val (e, count) = requestsFor(FakeConfig(), InMemorySecretStore())
        assertTrue(e is AiException.MissingApiKey)
        assertEquals(0, count)
    }

    @Test
    fun privacySwitchOn_noRequest() = runTest {
        val (e, count) = requestsFor(FakeConfig(onDeviceOnly = true), InMemorySecretStore(Provider.entries.associateWith { TEST_KEY }))
        assertTrue(e is AiException.CloudBlocked)
        assertEquals(0, count)
    }

    @Test
    fun stepSetToDevice_noRequest() = runTest {
        val onDevice = FakeConfig(modes = Capability.entries.associateWith { ProcessingMode.ON_DEVICE }.toMutableMap())
        val (e, count) = requestsFor(onDevice, InMemorySecretStore(Provider.entries.associateWith { TEST_KEY }))
        assertTrue(e is AiException.CloudBlocked)
        assertEquals(0, count)
    }

    @Test
    fun errorsNeverContainTheKey() = runTest {
        val server = newServer(json("""{"error":{"message":"bad key $TEST_KEY"}}""", code = 401))
        try {
            structurer(server).structure(CaptureContent("x", null))
            fail("expected Http")
        } catch (e: AiException.Http) {
            assertFalse(e.message.orEmpty().contains(TEST_KEY))
            assertFalse(e.toStoredError().contains(TEST_KEY))
            assertFalse(e.retryable)
        }
        server.close()
    }

    // Registry

    @Test
    fun registryPicksOpenRouterClasses() {
        val registry = SettingsProviderRegistry(config, gatewayFor(config), FakePromptLoader(), NoSpeech, NoStructurer, NoReader, ToneDecoder(1))
        assertTrue(registry.speechToText() is OpenRouterSpeechToText)
        assertTrue(registry.structurer() is OpenRouterStructurer)
        assertTrue(registry.imageReader() is OpenRouterImageReader)
    }

    private object NoSpeech : SpeechToText {
        override suspend fun transcribe(audio: File, lang: String?): Transcript = error("unused")
    }

    private object NoStructurer : Structurer {
        override suspend fun structure(input: CaptureContent): IdeaDraft = error("unused")
    }

    private object NoReader : ImageReader {
        override suspend fun read(file: File, mimeType: String, lang: String?): ImageContent = error("unused")
    }
}
