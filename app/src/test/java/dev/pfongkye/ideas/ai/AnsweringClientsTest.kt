package dev.pfongkye.ideas.ai

import dev.pfongkye.ideas.ai.gemini.GeminiAnswerer
import dev.pfongkye.ideas.ai.ondevice.ModelCatalogue
import dev.pfongkye.ideas.ai.ondevice.ModelStore
import dev.pfongkye.ideas.ai.ondevice.OnDeviceAnswerer
import dev.pfongkye.ideas.ai.ondevice.OnDeviceEngine
import dev.pfongkye.ideas.ai.ondevice.OnDeviceEngineFactory
import dev.pfongkye.ideas.ai.ondevice.onDeviceRuntime
import dev.pfongkye.ideas.ai.ondevice.tempDir
import dev.pfongkye.ideas.ai.ondevice.testModel
import dev.pfongkye.ideas.ai.openai.OpenAiAnswerer
import dev.pfongkye.ideas.ai.openrouter.OpenRouterAnswerer
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The cloud answerers (request shape, reply), the device answerer, and N4 for the ANSWERING step. */
class AnsweringClientsTest {
    private fun base(server: MockWebServer) = server.url("/").toString()

    private fun cloud(mode: ProcessingMode = ProcessingMode.CLOUD) = FakeConfig(modes = mutableMapOf(Capability.ANSWERING to mode))

    private val system = "SYSTEM RULES"
    private val user = "## NOTES\n\n### NOTE a: Bench\n\nSolar bench.\n\n## QUESTION\nWhat bench?"

    private fun chatReply(text: String) = """{"choices":[{"message":{"role":"assistant","content":"$text"}}]}"""

    @Test
    fun openAiSendsTheInstructionsTheCardsAndTheQuestionOnly() = runTest {
        val server = newServer(json(chatReply("Solar [a]")))
        val config = cloud()
        val reply = OpenAiAnswerer(gatewayFor(config), config, base(server)).answer(system, user)
        assertEquals("Solar [a]", reply)
        val request = server.takeRequest()
        assertEquals("/v1/chat/completions", request.url.encodedPath)
        assertEquals("Bearer $TEST_KEY", request.headers["Authorization"])
        val body = request.body!!.utf8()
        assertTrue(body.contains("\"model\":\"model-ANSWERING-OPENAI\""))
        assertTrue(body.contains("SYSTEM RULES"))
        assertTrue(body.contains("Solar bench."))
        assertFalse(body.contains("response_format"))
        assertFalse(body.contains(TEST_KEY))
        server.close()
    }

    @Test
    fun openRouterAddsThePrivacyPreferences() = runTest {
        val server = newServer(json(chatReply("ok")))
        val config = cloud().also { it.providers[Capability.ANSWERING] = Provider.OPENROUTER }
        assertEquals("ok", OpenRouterAnswerer(gatewayFor(config), config, base(server)).answer(system, user))
        val body = server.takeRequest().body!!.utf8()
        assertTrue(body.contains("\"model\":\"model-ANSWERING-OPENROUTER\""))
        assertTrue(body.contains("\"data_collection\":\"deny\""))
        server.close()
    }

    @Test
    fun geminiPostsToGenerateContentWithTheKeyInTheHeader() = runTest {
        val server = newServer(json("""{"candidates":[{"content":{"parts":[{"text":"Réponse [a]"}]},"finishReason":"STOP"}]}"""))
        val config = cloud()
        assertEquals("Réponse [a]", GeminiAnswerer(gatewayFor(config), config, base(server)).answer(system, user))
        val request = server.takeRequest()
        assertEquals("/v1beta/models/model-ANSWERING-GEMINI:generateContent", request.url.encodedPath)
        assertEquals(TEST_KEY, request.headers["x-goog-api-key"])
        assertTrue(request.body!!.utf8().contains("Solar bench."))
        server.close()
    }

    // N4

    private suspend fun askWithAll(config: FakeConfig, secrets: SecretStore, server: MockWebServer): List<AiException> {
        val gateway = gatewayFor(config, secrets)
        return listOf(
            OpenAiAnswerer(gateway, config, base(server)),
            GeminiAnswerer(gateway, config, base(server)),
            OpenRouterAnswerer(gateway, config, base(server)),
        ).map { client ->
            try {
                client.answer(system, user)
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
        assertTrue(askWithAll(cloud(), InMemorySecretStore(), server).all { it is AiException.MissingApiKey })
        assertEquals(0, server.requestCount)
        server.close()
    }

    @Test
    fun privacySwitch_zeroRequests() = runTest {
        val server = newServer(json("{}"))
        val config = cloud().also { it.onDeviceOnly = true }
        assertTrue(askWithAll(config, InMemorySecretStore(Provider.entries.associateWith { TEST_KEY }), server).all { it is AiException.CloudBlocked })
        assertEquals(0, server.requestCount)
        server.close()
    }

    @Test
    fun onDeviceMode_zeroRequests() = runTest {
        val server = newServer(json("{}"))
        assertTrue(askWithAll(cloud(ProcessingMode.ON_DEVICE), InMemorySecretStore(Provider.entries.associateWith { TEST_KEY }), server).all { it is AiException.CloudBlocked })
        assertEquals(0, server.requestCount)
        server.close()
    }

    @Test
    fun anotherStepSetToTheCloudDoesNotOpenTheAnsweringStep() = runTest {
        val server = newServer(json("{}"))
        val config = FakeConfig(modes = mutableMapOf(Capability.STRUCTURING to ProcessingMode.CLOUD, Capability.ANSWERING to ProcessingMode.ON_DEVICE))
        assertTrue(askWithAll(config, InMemorySecretStore(Provider.entries.associateWith { TEST_KEY }), server).all { it is AiException.CloudBlocked })
        assertEquals(0, server.requestCount)
        server.close()
    }

    // The device

    private class FakeEngine(val prompts: MutableList<String>) : OnDeviceEngine {
        override suspend fun transcribe(wav: ByteArray, prompt: String): String = error("not used")
        override suspend fun generate(prompt: String): String {
            prompts += prompt
            return "Sur l'appareil [a]"
        }
        override suspend fun readImage(image: ByteArray, prompt: String): String = error("not used")
        override fun close() {}
    }

    private fun deviceAnswerer(installed: Boolean, prompts: MutableList<String>, loads: MutableList<String> = mutableListOf()): OnDeviceAnswerer {
        val model = testModel(id = "gemma")
        val store = ModelStore(tempDir())
        if (installed) {
            store.modelDir(model).mkdirs()
            store.installedFile(model).writeBytes(ByteArray(10))
        }
        val runtime = onDeviceRuntime(factory = OnDeviceEngineFactory { path, _ -> loads += path; FakeEngine(prompts) })
        return OnDeviceAnswerer(ModelCatalogue(listOf(model)), store, runtime)
    }

    @Test
    fun deviceAnswererWithoutAModelThrowsAndNeverLoads() = runTest {
        val prompts = mutableListOf<String>()
        val loads = mutableListOf<String>()
        try {
            deviceAnswerer(installed = false, prompts, loads).answer(system, user)
            fail("expected ModelNotInstalled")
        } catch (e: AiException.ModelNotInstalled) {
            assertEquals(Capability.ANSWERING, e.capability)
        }
        assertTrue(loads.isEmpty())
        assertTrue(prompts.isEmpty())
    }

    @Test
    fun deviceAnswererGeneratesFromTheInstructionsThenTheMessage() = runTest {
        val prompts = mutableListOf<String>()
        assertEquals("Sur l'appareil [a]", deviceAnswerer(installed = true, prompts).answer(system, user))
        assertEquals("$system\n\n$user", prompts.single())
    }

    @Test
    fun registryPicksTheDeviceAnswererOnDeviceAndTheProviderInTheCloud() = runTest {
        val onDevice = object : Answerer {
            override suspend fun answer(system: String, user: String) = "x"
        }
        val config = cloud(ProcessingMode.ON_DEVICE).also { it.onDeviceOnly = true }
        val registry = SettingsProviderRegistry(config, gatewayFor(config), FakePromptLoader(), AnsSpeechStub, AnsStructurerStub, AnsReaderStub, AnsDecoderStub, onDeviceAnswerer = onDevice)
        assertTrue(registry.answerer() === onDevice)
        config.modes[Capability.ANSWERING] = ProcessingMode.CLOUD
        assertTrue(registry.answerer() is GeminiAnswerer)
        config.providers[Capability.ANSWERING] = Provider.OPENAI
        assertTrue(registry.answerer() is OpenAiAnswerer)
        config.providers[Capability.ANSWERING] = Provider.OPENROUTER
        assertTrue(registry.answerer() is OpenRouterAnswerer)
    }

    @Test
    fun aRegistryBuiltWithoutADeviceAnswererActsAsIfNoModelWasInstalled() = runTest {
        val config = cloud(ProcessingMode.ON_DEVICE)
        val registry = SettingsProviderRegistry(config, gatewayFor(config), FakePromptLoader(), AnsSpeechStub, AnsStructurerStub, AnsReaderStub, AnsDecoderStub)
        try {
            registry.answerer().answer(system, user)
            fail("expected ModelNotInstalled")
        } catch (_: AiException.ModelNotInstalled) {
        }
    }
}

private object AnsSpeechStub : SpeechToText {
    override suspend fun transcribe(audio: java.io.File, lang: String?): Transcript = error("not used")
}

private object AnsStructurerStub : Structurer {
    override suspend fun structure(input: CaptureContent): IdeaDraft = error("not used")
}

private object AnsReaderStub : ImageReader {
    override suspend fun read(file: java.io.File, mimeType: String, lang: String?): ImageContent = error("not used")
}

private object AnsDecoderStub : dev.pfongkye.ideas.ai.ondevice.AudioDecoder {
    override fun decode(file: java.io.File): dev.pfongkye.ideas.ai.ondevice.PcmAudio = error("not used")
}
