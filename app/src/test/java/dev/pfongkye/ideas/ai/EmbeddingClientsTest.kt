package dev.pfongkye.ideas.ai

import dev.pfongkye.ideas.ai.gemini.GeminiEmbeddingClient
import dev.pfongkye.ideas.ai.ondevice.ModelCatalogue
import dev.pfongkye.ideas.ai.ondevice.ModelStore
import dev.pfongkye.ideas.ai.ondevice.OnDeviceEmbedder
import dev.pfongkye.ideas.ai.ondevice.OnDeviceEmbeddingClient
import dev.pfongkye.ideas.ai.ondevice.OnDeviceEmbedderFactory
import dev.pfongkye.ideas.ai.ondevice.tempDir
import dev.pfongkye.ideas.ai.ondevice.testModel
import dev.pfongkye.ideas.ai.openai.OpenAiEmbeddingClient
import dev.pfongkye.ideas.ai.openrouter.OpenRouterEmbeddingClient
import dev.pfongkye.ideas.ai.ondevice.ModelTask
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockWebServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The three cloud embedding clients (request shape, reply parsing, batching), the device client, and N4. */
class EmbeddingClientsTest {
    private fun base(server: MockWebServer) = server.url("/").toString()

    private fun cloud(mode: ProcessingMode = ProcessingMode.CLOUD) = FakeConfig(modes = mutableMapOf(Capability.EMBEDDINGS to mode))

    private fun openAiReply(vararg vectors: String, tokens: Int = 7) =
        """{"object":"list","model":"m","data":[${vectors.mapIndexed { i, v -> """{"object":"embedding","index":$i,"embedding":$v}""" }.joinToString(",")}],"usage":{"prompt_tokens":$tokens,"total_tokens":$tokens}}"""

    @Test
    fun openAiPostsTheTextsToV1EmbeddingsAndReadsTheVectorsAndTokens() = runTest {
        val server = newServer(json(openAiReply("[0.5,-0.25]", "[1.0,2.0]", tokens = 12)))
        val config = cloud()
        val result = OpenAiEmbeddingClient(gatewayFor(config), config, base(server)).embed(listOf("première fiche", "second card"))
        assertEquals(1, server.requestCount)
        val request = server.takeRequest()
        assertEquals("/v1/embeddings", request.url.encodedPath)
        assertEquals("Bearer $TEST_KEY", request.headers["Authorization"])
        val body = request.body!!.utf8()
        assertTrue(body.contains("\"model\":\"model-EMBEDDINGS-OPENAI\""))
        assertTrue(body.contains("\"input\":[\"première fiche\",\"second card\"]"))
        assertTrue(body.contains("\"encoding_format\":\"float\""))
        assertFalse(body.contains(TEST_KEY))
        assertArrayEquals(floatArrayOf(0.5f, -0.25f), result.vectors[0], 0f)
        assertArrayEquals(floatArrayOf(1f, 2f), result.vectors[1], 0f)
        assertEquals(12, result.tokens)
        assertEquals(2, result.dimension)
        server.close()
    }

    @Test
    fun openAiReordersVectorsByIndex() = runTest {
        val reply = """{"data":[{"index":1,"embedding":[2.0]},{"index":0,"embedding":[1.0]}],"usage":{"prompt_tokens":2}}"""
        val server = newServer(json(reply))
        val config = cloud()
        val result = OpenAiEmbeddingClient(gatewayFor(config), config, base(server)).embed(listOf("a", "b"))
        assertArrayEquals(floatArrayOf(1f), result.vectors[0], 0f)
        assertArrayEquals(floatArrayOf(2f), result.vectors[1], 0f)
        server.close()
    }

    @Test
    fun openRouterPostsToApiV1EmbeddingsWithPrivacyPreferences() = runTest {
        val server = newServer(json(openAiReply("[0.1,0.2,0.3]")))
        val config = cloud()
        val result = OpenRouterEmbeddingClient(gatewayFor(config), config, base(server)).embed(listOf("hello"))
        val request = server.takeRequest()
        assertEquals("/v1/embeddings", request.url.encodedPath)
        assertEquals("Bearer $TEST_KEY", request.headers["Authorization"])
        val body = request.body!!.utf8()
        assertTrue(body.contains("\"model\":\"model-EMBEDDINGS-OPENROUTER\""))
        assertTrue(body.contains("\"input\":[\"hello\"]"))
        assertTrue(body.contains("\"data_collection\":\"deny\""))
        assertEquals(3, result.dimension)
        server.close()
    }

    @Test
    fun openRouterOmitsThePreferenceWhenTheUserSwitchedItOff() = runTest {
        val server = newServer(json(openAiReply("[0.1]")))
        val config = cloud().also { it.openRouterDenyDataCollection = false }
        OpenRouterEmbeddingClient(gatewayFor(config), config, base(server)).embed(listOf("hello"))
        assertFalse(server.takeRequest().body!!.utf8().contains("data_collection"))
        server.close()
    }

    @Test
    fun geminiPostsBatchEmbedContentsWithOneRequestPerTextAndTheKeyInAHeader() = runTest {
        val server = newServer(json("""{"embeddings":[{"values":[0.5,0.25]},{"values":[1.0,0.0]}]}"""))
        val config = cloud().also { it.models[Capability.EMBEDDINGS to Provider.GEMINI] = "gemini-embedding-2" }
        val result = GeminiEmbeddingClient(gatewayFor(config), config, base(server)).embed(listOf("une fiche", "a card"))
        val request = server.takeRequest()
        assertEquals("/v1beta/models/gemini-embedding-2:batchEmbedContents", request.url.encodedPath)
        assertEquals(TEST_KEY, request.headers["x-goog-api-key"])
        assertNull(request.url.queryParameter("key"))
        val body = request.body!!.utf8()
        assertEquals(2, Regex("\"model\":\"models/gemini-embedding-2\"").findAll(body).count())
        assertTrue(body.contains("\"parts\":[{\"text\":\"une fiche\"}]"))
        assertTrue(body.contains("\"parts\":[{\"text\":\"a card\"}]"))
        assertFalse(body.contains(TEST_KEY))
        assertArrayEquals(floatArrayOf(0.5f, 0.25f), result.vectors[0], 0f)
        assertNull(result.tokens)
        server.close()
    }

    @Test
    fun geminiAcceptsAModelIdWithThePrefix() = runTest {
        val server = newServer(json("""{"embeddings":[{"values":[1.0]}]}"""))
        val config = cloud().also { it.models[Capability.EMBEDDINGS to Provider.GEMINI] = "models/gemini-embedding-2" }
        GeminiEmbeddingClient(gatewayFor(config), config, base(server)).embed(listOf("a"))
        assertEquals("/v1beta/models/gemini-embedding-2:batchEmbedContents", server.takeRequest().url.encodedPath)
        server.close()
    }

    @Test
    fun manyTextsAreSentInBatches() = runTest {
        val texts = (1..EmbeddingLimits.BATCH_SIZE + 3).map { "text $it" }
        fun reply(n: Int) = openAiReply(*Array(n) { "[1.0]" })
        val server = newServer(json(reply(EmbeddingLimits.BATCH_SIZE)), json(reply(3)))
        val config = cloud()
        val result = OpenAiEmbeddingClient(gatewayFor(config), config, base(server)).embed(texts)
        assertEquals(2, server.requestCount)
        assertEquals(texts.size, result.vectors.size)
        assertEquals(14, result.tokens)
        server.close()
    }

    @Test
    fun aLongTextIsClippedBeforeItIsSent() = runTest {
        val server = newServer(json(openAiReply("[1.0]")))
        val config = cloud()
        OpenAiEmbeddingClient(gatewayFor(config), config, base(server)).embed(listOf("x".repeat(EmbeddingLimits.MAX_CHARS + 500)))
        assertEquals(EmbeddingLimits.MAX_CHARS, server.takeRequest().body!!.utf8().count { it == 'x' })
        server.close()
    }

    @Test
    fun noTextsMakeNoRequest() = runTest {
        val server = newServer(json("{}"))
        val config = cloud()
        val gateway = gatewayFor(config)
        assertEquals(0, OpenAiEmbeddingClient(gateway, config, base(server)).embed(emptyList()).vectors.size)
        assertEquals(0, GeminiEmbeddingClient(gateway, config, base(server)).embed(emptyList()).vectors.size)
        assertEquals(0, OpenRouterEmbeddingClient(gateway, config, base(server)).embed(emptyList()).vectors.size)
        assertEquals(0, server.requestCount)
        server.close()
    }

    @Test
    fun aWrongNumberOfVectorsIsAnInvalidReply() = runTest {
        val server = newServer(json(openAiReply("[1.0]")))
        val config = cloud()
        try {
            OpenAiEmbeddingClient(gatewayFor(config), config, base(server)).embed(listOf("a", "b"))
            fail("expected InvalidOutput")
        } catch (_: AiException.InvalidOutput) {
        }
        server.close()
    }

    @Test
    fun anUnreadableReplyIsAnInvalidReplyWithoutTheBody() = runTest {
        val server = newServer(json("<html>secret-body</html>"))
        val config = cloud()
        try {
            GeminiEmbeddingClient(gatewayFor(config), config, base(server)).embed(listOf("a"))
            fail("expected InvalidOutput")
        } catch (e: AiException.InvalidOutput) {
            assertFalse(e.message!!.contains("secret-body"))
        }
        server.close()
    }

    @Test
    fun aHttpErrorStopsTheRun() = runTest {
        val server = newServer(json("{}", 429))
        val config = cloud()
        try {
            OpenAiEmbeddingClient(gatewayFor(config), config, base(server)).embed(listOf("a"))
            fail("expected Http")
        } catch (e: AiException.Http) {
            assertEquals(429, e.code)
            assertTrue(e.retryable)
        }
        server.close()
    }

    // N4

    private suspend fun embedWithAll(config: FakeConfig, secrets: SecretStore, server: MockWebServer): List<AiException> {
        val gateway = gatewayFor(config, secrets)
        val clients = listOf(
            OpenAiEmbeddingClient(gateway, config, base(server)),
            GeminiEmbeddingClient(gateway, config, base(server)),
            OpenRouterEmbeddingClient(gateway, config, base(server)),
        )
        return clients.map { client ->
            try {
                client.embed(listOf("the text of a card"))
                fail("expected a refusal")
                error("unreachable")
            } catch (e: AiException) {
                e
            }
        }
    }

    @Test
    fun noKey_zeroRequests() = runTest {
        val server = newServer(json("{}"))
        assertTrue(embedWithAll(cloud(), InMemorySecretStore(), server).all { it is AiException.MissingApiKey })
        assertEquals(0, server.requestCount)
        server.close()
    }

    @Test
    fun privacySwitch_zeroRequests() = runTest {
        val server = newServer(json("{}"))
        val config = cloud().also { it.onDeviceOnly = true }
        assertTrue(embedWithAll(config, InMemorySecretStore(Provider.entries.associateWith { TEST_KEY }), server).all { it is AiException.CloudBlocked })
        assertEquals(0, server.requestCount)
        server.close()
    }

    @Test
    fun onDeviceMode_zeroRequests() = runTest {
        val server = newServer(json("{}"))
        val config = cloud(ProcessingMode.ON_DEVICE)
        assertTrue(embedWithAll(config, InMemorySecretStore(Provider.entries.associateWith { TEST_KEY }), server).all { it is AiException.CloudBlocked })
        assertEquals(0, server.requestCount)
        server.close()
    }

    @Test
    fun anotherStepSetToTheCloudDoesNotOpenTheEmbeddingStep() = runTest {
        val server = newServer(json("{}"))
        val config = FakeConfig(modes = mutableMapOf(Capability.STRUCTURING to ProcessingMode.CLOUD, Capability.EMBEDDINGS to ProcessingMode.ON_DEVICE))
        assertTrue(embedWithAll(config, InMemorySecretStore(Provider.entries.associateWith { TEST_KEY }), server).all { it is AiException.CloudBlocked })
        assertEquals(0, server.requestCount)
        server.close()
    }

    // Registry and the device

    private class FakeEmbedder(val log: MutableList<List<String>>) : OnDeviceEmbedder {
        var closed = false
        override fun embed(texts: List<String>): List<FloatArray> {
            log += texts
            return texts.map { floatArrayOf(it.length.toFloat(), 1f) }
        }

        override fun close() {
            closed = true
        }
    }

    private val embeddingModel = testModel(id = "embedding-test").copy(task = ModelTask.EMBEDDINGS)

    private fun deviceClient(installed: Boolean, loads: MutableList<FakeEmbedder> = mutableListOf(), log: MutableList<List<String>> = mutableListOf()): OnDeviceEmbeddingClient {
        val store = ModelStore(tempDir())
        if (installed) {
            store.modelDir(embeddingModel).mkdirs()
            store.installedFile(embeddingModel).writeBytes(ByteArray(10))
        }
        return OnDeviceEmbeddingClient(
            ModelCatalogue(listOf(embeddingModel)),
            store,
            OnDeviceEmbedderFactory { _, _ -> FakeEmbedder(log).also { loads += it } },
            tempDir(),
        )
    }

    @Test
    fun deviceClientWithoutAModelThrowsAndNeverLoads() = runTest {
        val loads = mutableListOf<FakeEmbedder>()
        try {
            deviceClient(installed = false, loads = loads).embed(listOf("a"))
            fail("expected ModelNotInstalled")
        } catch (e: AiException.ModelNotInstalled) {
            assertEquals(Capability.EMBEDDINGS, e.capability)
        }
        assertTrue(loads.isEmpty())
    }

    @Test
    fun deviceClientLoadsOnceAndEmbedsInOrder() = runTest {
        val loads = mutableListOf<FakeEmbedder>()
        val log = mutableListOf<List<String>>()
        val client = deviceClient(installed = true, loads = loads, log = log)
        val first = client.embed(listOf("ab", "abc"))
        client.embed(listOf("x"))
        assertEquals(1, loads.size)
        assertArrayEquals(floatArrayOf(2f, 1f), first.vectors[0], 0f)
        assertArrayEquals(floatArrayOf(3f, 1f), first.vectors[1], 0f)
        client.release()
        assertTrue(loads.single().closed)
    }

    @Test
    fun aTextModelIsNotAnEmbeddingModel() = runTest {
        val textModel = testModel(id = "gemma")
        val store = ModelStore(tempDir())
        store.modelDir(textModel).mkdirs()
        store.installedFile(textModel).writeBytes(ByteArray(10))
        val client = OnDeviceEmbeddingClient(ModelCatalogue(listOf(textModel)), store, OnDeviceEmbedderFactory { _, _ -> error("not used") }, tempDir())
        try {
            client.embed(listOf("a"))
            fail("expected ModelNotInstalled")
        } catch (_: AiException.ModelNotInstalled) {
        }
    }

    @Test
    fun registryPicksTheDeviceClientOnDeviceAndTheProviderInTheCloud() = runTest {
        val onDevice = object : EmbeddingClient {
            override suspend fun embed(texts: List<String>) = EmbeddingResult(emptyList(), null)
        }
        val config = cloud(ProcessingMode.ON_DEVICE).also { it.onDeviceOnly = true }
        val registry = SettingsProviderRegistry(config, gatewayFor(config), FakePromptLoader(), EmbSpeechStub, EmbStructurerStub, EmbReaderStub, EmbDecoderStub, onDeviceEmbeddingClient = onDevice)
        assertTrue(registry.embeddingClient() === onDevice)
        config.modes[Capability.EMBEDDINGS] = ProcessingMode.CLOUD
        assertTrue(registry.embeddingClient() is GeminiEmbeddingClient)
        config.providers[Capability.EMBEDDINGS] = Provider.OPENAI
        assertTrue(registry.embeddingClient() is OpenAiEmbeddingClient)
        config.providers[Capability.EMBEDDINGS] = Provider.OPENROUTER
        assertTrue(registry.embeddingClient() is OpenRouterEmbeddingClient)
    }

    @Test
    fun aRegistryBuiltWithoutADeviceClientActsAsIfNoModelWasInstalled() = runTest {
        val config = cloud(ProcessingMode.ON_DEVICE)
        val registry = SettingsProviderRegistry(config, gatewayFor(config), FakePromptLoader(), EmbSpeechStub, EmbStructurerStub, EmbReaderStub, EmbDecoderStub)
        try {
            registry.embeddingClient().embed(listOf("a"))
            fail("expected ModelNotInstalled")
        } catch (_: AiException.ModelNotInstalled) {
        }
    }
}

private object EmbSpeechStub : SpeechToText {
    override suspend fun transcribe(audio: java.io.File, lang: String?): Transcript = error("not used")
}

private object EmbStructurerStub : Structurer {
    override suspend fun structure(input: CaptureContent): IdeaDraft = error("not used")
}

private object EmbReaderStub : ImageReader {
    override suspend fun read(file: java.io.File, mimeType: String, lang: String?): ImageContent = error("not used")
}

private object EmbDecoderStub : dev.pfongkye.ideas.ai.ondevice.AudioDecoder {
    override fun decode(file: java.io.File): dev.pfongkye.ideas.ai.ondevice.PcmAudio = error("not used")
}
