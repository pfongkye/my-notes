package dev.pfongkye.ideas.ai

import kotlinx.coroutines.test.runTest
import okhttp3.Request
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CloudGatewayTest {
    private fun Request.Builder.on(server: mockwebserver3.MockWebServer) = url(server.url("/x"))

    private suspend fun CloudGateway.ping(server: mockwebserver3.MockWebServer): CloudResponse =
        send(Capability.STRUCTURING, Provider.OPENAI) { key ->
            Request.Builder().on(server).header("Authorization", "Bearer $key").build()
        }

    private suspend fun expectFailure(block: suspend () -> Unit): AiException {
        try {
            block()
        } catch (e: AiException) {
            return e
        }
        fail("expected AiException")
        throw AssertionError()
    }

    @Test
    fun blockedWhenOnDeviceOnly_noRequestSent() = runTest {
        val server = newServer(json("{}"))
        val e = expectFailure { gatewayFor(FakeConfig(onDeviceOnly = true)).ping(server) }
        assertTrue(e is AiException.CloudBlocked)
        assertFalse(e.retryable)
        assertEquals(0, server.requestCount)
        server.close()
    }

    @Test
    fun blockedWhenCapabilityIsOnDevice_noRequestSent() = runTest {
        val server = newServer(json("{}"))
        val config = FakeConfig(modes = mutableMapOf(Capability.STRUCTURING to ProcessingMode.ON_DEVICE))
        val e = expectFailure { gatewayFor(config).ping(server) }
        assertTrue(e is AiException.CloudBlocked)
        assertEquals(0, server.requestCount)
        server.close()
    }

    @Test
    fun blockedWhenKeyMissing_noRequestSent() = runTest {
        val server = newServer(json("{}"))
        val e = expectFailure { gatewayFor(FakeConfig(), InMemorySecretStore()).ping(server) }
        assertTrue(e is AiException.MissingApiKey)
        assertFalse(e.retryable)
        assertEquals(0, server.requestCount)
        server.close()
    }

    @Test
    fun blankKeyCountsAsMissing() = runTest {
        val server = newServer(json("{}"))
        val e = expectFailure {
            gatewayFor(FakeConfig(), InMemorySecretStore(mapOf(Provider.OPENAI to "  "))).ping(server)
        }
        assertTrue(e is AiException.MissingApiKey)
        assertEquals(0, server.requestCount)
        server.close()
    }

    @Test
    fun successPassesKeyToBuilderAndReturnsBody() = runTest {
        val server = newServer(json("""{"ok":true}"""))
        val response = gatewayFor(FakeConfig()).ping(server)
        assertEquals("""{"ok":true}""", response.body)
        assertEquals("Bearer $TEST_KEY", server.takeRequest().headers["Authorization"])
        server.close()
    }

    @Test
    fun httpStatusesMapToRetryableOrPermanent() = runTest {
        val expectations = mapOf(
            408 to true, 429 to true, 500 to true, 503 to true,
            400 to false, 401 to false, 403 to false, 404 to false,
        )
        for ((code, retryable) in expectations) {
            // OkHttp itself repeats a request once after a 408, so queue two replies.
            val reply = json("""{"error":"$TEST_KEY secret transcript words"}""", code)
            val server = newServer(reply, reply)
            val e = expectFailure { gatewayFor(FakeConfig()).ping(server) }
            assertTrue(e is AiException.Http)
            assertEquals("code $code", retryable, e.retryable)
            assertEquals(code, (e as AiException.Http).code)
            assertFalse(e.message.orEmpty().contains(TEST_KEY))
            assertFalse(e.message.orEmpty().contains("transcript"))
            server.close()
        }
    }

    @Test
    fun badKeyCharactersNeverEscapeInAMessage() = runTest {
        val server = newServer()
        val gateway = gatewayFor(FakeConfig(), InMemorySecretStore(mapOf(Provider.GEMINI to "bad\u00e9key")))
        val e = expectFailure {
            gateway.send(Capability.STRUCTURING, Provider.GEMINI) { key ->
                Request.Builder().url(server.url("/")).header("x-goog-api-key", key).build()
            }
        }
        assertFalse(e.message.orEmpty().contains("bad"))
        assertFalse(e.cause?.message.orEmpty().contains("bad"))
        server.close()
    }

    @Test
    fun connectionFailureIsRetryableAndHidesUrl() = runTest {
        val server = newServer()
        val url = server.url("/x")
        server.close()
        val e = expectFailure {
            gatewayFor(FakeConfig()).send(Capability.STRUCTURING, Provider.OPENAI) { key ->
                Request.Builder().url(url).header("Authorization", "Bearer $key").build()
            }
        }
        assertTrue(e is AiException.Network)
        assertTrue(e.retryable)
        assertFalse(e.message.orEmpty().contains(TEST_KEY))
    }

    private fun imageFile() = java.io.File.createTempFile("img", ".jpg").apply { writeBytes(byteArrayOf(1, 2)); deleteOnExit() }

    private suspend fun readerRequests(config: FakeConfig, provider: Provider): Pair<AiException, Int> {
        val server = newServer(json("{}"))
        config.providers[Capability.IMAGE_READING] = provider
        val base = server.url("/").toString()
        val reader: ImageReader = when (provider) {
            Provider.GEMINI -> dev.pfongkye.ideas.ai.gemini.GeminiImageReader(gatewayFor(config), config, FakePromptLoader(), base)
            Provider.OPENAI -> dev.pfongkye.ideas.ai.openai.OpenAiImageReader(gatewayFor(config), config, FakePromptLoader(), base)
            Provider.OPENROUTER -> dev.pfongkye.ideas.ai.openrouter.OpenRouterImageReader(gatewayFor(config), config, FakePromptLoader(), base)
        }
        val e = expectFailure { reader.read(imageFile(), "image/jpeg", null) }
        val count = server.requestCount
        server.close()
        return e to count
    }

    @Test
    fun imageReading_blockedWhenOnDeviceOnlySwitchIsOn_noRequestSent() = runTest {
        for (provider in Provider.entries) {
            val (e, count) = readerRequests(FakeConfig(onDeviceOnly = true), provider)
            assertTrue(e is AiException.CloudBlocked)
            assertEquals(0, count)
        }
    }

    @Test
    fun imageReading_blockedWhenCapabilityIsOnDevice_noRequestSent() = runTest {
        for (provider in Provider.entries) {
            val config = FakeConfig(modes = mutableMapOf(Capability.IMAGE_READING to ProcessingMode.ON_DEVICE))
            val (e, count) = readerRequests(config, provider)
            assertTrue(e is AiException.CloudBlocked)
            assertEquals(0, count)
        }
    }

    @Test
    fun imageReading_modeIsIndependentOfOtherCapabilities() = runTest {
        // Only the speech step is on the device: image reading still goes to the cloud.
        val server = newServer(json("""{"candidates":[{"content":{"parts":[{"text":"{\"text\":\"hi\",\"mermaid\":null}"}]},"finishReason":"STOP"}]}"""))
        val config = FakeConfig(modes = mutableMapOf(Capability.SPEECH_TO_TEXT to ProcessingMode.ON_DEVICE))
        val result = dev.pfongkye.ideas.ai.gemini.GeminiImageReader(gatewayFor(config), config, FakePromptLoader(), server.url("/").toString())
            .read(imageFile(), "image/jpeg", null)
        assertEquals("hi", result.text)
        assertEquals(1, server.requestCount)
        server.close()
    }

    @Test
    fun registry_speechOnDeviceUsesTheDeviceImplementation_evenWithThePrivacySwitch() {
        val config = FakeConfig(onDeviceOnly = true, modes = mutableMapOf(Capability.SPEECH_TO_TEXT to ProcessingMode.ON_DEVICE))
        val registry = SettingsProviderRegistry(config, gatewayFor(config), FakePromptLoader(), NoSpeech, NoStructurer, NoReader, NoDecoder)
        assertTrue(registry.speechToText() === NoSpeech)
        config.modes[Capability.SPEECH_TO_TEXT] = ProcessingMode.CLOUD
        assertTrue(registry.speechToText() is dev.pfongkye.ideas.ai.gemini.GeminiSpeechToText)
    }

    @Test
    fun registry_eachStepOnDeviceUsesTheDeviceImplementation_andNeverFallsBackToTheCloud() {
        val config = FakeConfig(
            onDeviceOnly = true,
            modes = mutableMapOf(Capability.STRUCTURING to ProcessingMode.ON_DEVICE, Capability.IMAGE_READING to ProcessingMode.ON_DEVICE),
        )
        val structurer = object : Structurer {
            override suspend fun structure(input: CaptureContent) = throw AiException.ModelNotInstalled(Capability.STRUCTURING)
        }
        val reader = object : ImageReader {
            override suspend fun read(file: java.io.File, mimeType: String, lang: String?) = throw AiException.ModelNotInstalled(Capability.IMAGE_READING)
        }
        val registry = SettingsProviderRegistry(config, gatewayFor(config), FakePromptLoader(), NoSpeech, structurer, reader, NoDecoder)
        assertTrue(registry.structurer() === structurer)
        assertTrue(registry.imageReader() === reader)
        config.modes[Capability.STRUCTURING] = ProcessingMode.CLOUD
        config.modes[Capability.IMAGE_READING] = ProcessingMode.CLOUD
        assertTrue(registry.imageReader() is dev.pfongkye.ideas.ai.gemini.GeminiImageReader)
        assertTrue(registry.structurer() is dev.pfongkye.ideas.ai.gemini.GeminiStructurer)
        config.providers[Capability.IMAGE_READING] = Provider.OPENAI
        assertTrue(registry.imageReader() is dev.pfongkye.ideas.ai.openai.OpenAiImageReader)
    }
}

private object NoSpeech : SpeechToText {
    override suspend fun transcribe(audio: java.io.File, lang: String?): Transcript = error("not used")
}

private object NoStructurer : Structurer {
    override suspend fun structure(input: CaptureContent): IdeaDraft = error("not used")
}

private object NoReader : ImageReader {
    override suspend fun read(file: java.io.File, mimeType: String, lang: String?): ImageContent = error("not used")
}

private object NoDecoder : dev.pfongkye.ideas.ai.ondevice.AudioDecoder {
    override fun decode(file: java.io.File): dev.pfongkye.ideas.ai.ondevice.PcmAudio = error("not used")
}
