package dev.pfongkye.ideas.ai

import dev.pfongkye.ideas.ai.gemini.GeminiFormFiller
import dev.pfongkye.ideas.ai.openai.OpenAiFormFiller
import dev.pfongkye.ideas.ai.openrouter.OpenRouterFormFiller
import dev.pfongkye.ideas.pdf.PageRect
import dev.pfongkye.ideas.pdf.voice.FillTarget
import dev.pfongkye.ideas.pdf.voice.TargetKind
import dev.pfongkye.ideas.pdf.voice.TargetOption
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/** Voice filling in the cloud: what is sent, and N4 (no request on-device, with the privacy switch on, or with no key). */
class FormFillingCloudTest {
    private val transcript = "le nom c'est Dupont, c'est une fille"
    private val targets = listOf(
        FillTarget("p1t1", 0, TargetKind.TEXT, "NOM", current = "VALEUR-EXISTANTE", rect = PageRect(111f, 222f, 333f, 444f), fieldIndex = 77),
        FillTarget("p1t2", 0, TargetKind.CHECK_GROUP, "GARÇON / FILLE", listOf(TargetOption("GARÇON"), TargetOption("FILLE"))),
    )
    private val answer = """{"fills":[{"targetId":"p1t1","value":"Dupont","quote":"Dupont"},{"targetId":"p1t2","value":"FILLE","quote":"une fille"}]}"""

    private fun base(server: MockWebServer) = server.url("/").toString()

    private fun geminiReply(text: String) =
        """{"candidates":[{"content":{"parts":[{"text":${kotlinx.serialization.json.JsonPrimitive(text)}}]},"finishReason":"STOP"}]}"""

    private fun chatReply(text: String) = """{"choices":[{"message":{"content":${kotlinx.serialization.json.JsonPrimitive(text)}}}]}"""

    private fun cloud(vararg steps: Pair<Capability, ProcessingMode> = arrayOf(Capability.FORM_FILLING to ProcessingMode.CLOUD)) =
        FakeConfig(modes = mutableMapOf(*steps))

    private fun assertOnlyTranscriptAndLabels(body: String) {
        assertTrue(body.contains("Dupont"))
        assertTrue(body.contains("GARÇON"))
        assertTrue(body.contains("p1t1 | text | NOM"))
        assertFalse(body.contains("VALEUR-EXISTANTE"))
        assertFalse(body.contains("333"))
        assertFalse(body.contains("fieldIndex"))
        assertFalse(body.contains(TEST_KEY))
    }

    @Test
    fun openAiSendsOneRequestWithTheStrictSchemaAndOnlyTheTranscriptAndLabels() = runTest {
        val server = newServer(json(chatReply(answer)))
        val config = cloud()
        val out = OpenAiFormFiller(gatewayFor(config), config, FakePromptLoader(), base(server)).fill(transcript, targets, "fr")
        assertEquals(listOf("Dupont", "FILLE"), out.map { it.value })
        assertEquals(1, server.requestCount)
        val request = server.takeRequest()
        val body = request.body!!.utf8()
        assertEquals("Bearer $TEST_KEY", request.headers["Authorization"])
        assertTrue(body.contains("\"strict\":true"))
        assertTrue(body.contains("form_fills"))
        assertOnlyTranscriptAndLabels(body)
        server.close()
    }

    @Test
    fun geminiSendsOneRequestWithTheSchemaAndOnlyTheTranscriptAndLabels() = runTest {
        val server = newServer(json(geminiReply(answer)))
        val config = cloud()
        val out = GeminiFormFiller(gatewayFor(config), config, FakePromptLoader(), base(server)).fill(transcript, targets, "fr")
        assertEquals(2, out.size)
        assertEquals(1, server.requestCount)
        val request = server.takeRequest()
        assertTrue(request.url.encodedPath.contains("model-FORM_FILLING-GEMINI"))
        val body = request.body!!.utf8()
        assertTrue(body.contains("responseJsonSchema"))
        assertOnlyTranscriptAndLabels(body)
        server.close()
    }

    @Test
    fun openRouterSendsOneRequestWithPrivacyPreferencesAndOnlyTheTranscriptAndLabels() = runTest {
        val server = newServer(json(chatReply(answer)))
        val config = cloud()
        val out = OpenRouterFormFiller(gatewayFor(config), config, FakePromptLoader(), base(server)).fill(transcript, targets, "fr")
        assertEquals(2, out.size)
        assertEquals(1, server.requestCount)
        val body = server.takeRequest().body!!.utf8()
        assertTrue(body.contains("\"data_collection\":\"deny\""))
        assertOnlyTranscriptAndLabels(body)
        server.close()
    }

    @Test
    fun anUnreadableCloudReplyIsRetriedOnceWithASmallerList() = runTest {
        val server = newServer(json(chatReply("sorry")), json(chatReply("""{"fills":[{"targetId":"p1t1","value":"Dupont","quote":"Dupont"}]}""")), json(chatReply("""{"fills":[]}""")))
        val config = cloud()
        val out = OpenAiFormFiller(gatewayFor(config), config, FakePromptLoader(), base(server)).fill(transcript, targets, "fr")
        assertEquals(listOf("p1t1"), out.map { it.targetId })
        assertEquals(3, server.requestCount)
        server.takeRequest()
        // The retries carry one target each.
        assertTrue(server.takeRequest().body!!.utf8().let { it.contains("p1t1 | text | NOM") && !it.contains("p1t2 | choice") })
        assertTrue(server.takeRequest().body!!.utf8().let { it.contains("p1t2 | choice") && !it.contains("p1t1 | text") })
        server.close()
    }

    @Test
    fun aHttpErrorIsNotRetriedAsAnUnreadableReply() = runTest {
        val server = newServer(json("{}", 500), json("{}", 500))
        val config = cloud()
        try {
            OpenAiFormFiller(gatewayFor(config), config, FakePromptLoader(), base(server)).fill(transcript, targets, "fr")
            fail("expected Http")
        } catch (e: AiException.Http) {
            assertEquals(500, e.code)
        }
        assertEquals(1, server.requestCount)
        server.close()
    }

    // N4

    private suspend fun fillWith(config: FakeConfig, secrets: SecretStore, server: MockWebServer): AiException {
        val gateway = gatewayFor(config, secrets)
        val fillers = listOf(
            OpenAiFormFiller(gateway, config, FakePromptLoader(), base(server)),
            GeminiFormFiller(gateway, config, FakePromptLoader(), base(server)),
            OpenRouterFormFiller(gateway, config, FakePromptLoader(), base(server)),
        )
        var caught: AiException? = null
        for (f in fillers) {
            try {
                f.fill(transcript, targets, "fr")
                fail("expected a refusal")
            } catch (e: AiException) {
                caught = e
            }
        }
        return caught!!
    }

    @Test
    fun noKey_zeroRequests() = runTest {
        val server = newServer(json("{}"))
        assertTrue(fillWith(cloud(), InMemorySecretStore(), server) is AiException.MissingApiKey)
        assertEquals(0, server.requestCount)
        server.close()
    }

    @Test
    fun privacySwitch_zeroRequests() = runTest {
        val server = newServer(json("{}"))
        val config = cloud().also { it.onDeviceOnly = true }
        assertTrue(fillWith(config, InMemorySecretStore(Provider.entries.associateWith { TEST_KEY }), server) is AiException.CloudBlocked)
        assertEquals(0, server.requestCount)
        server.close()
    }

    @Test
    fun onDeviceMode_zeroRequests() = runTest {
        val server = newServer(json("{}"))
        val config = cloud(Capability.FORM_FILLING to ProcessingMode.ON_DEVICE)
        assertTrue(fillWith(config, InMemorySecretStore(Provider.entries.associateWith { TEST_KEY }), server) is AiException.CloudBlocked)
        assertEquals(0, server.requestCount)
        server.close()
    }

    @Test
    fun registryUsesTheDeviceFillerOnDeviceAndTheProviderInTheCloud() = runTest {
        val onDevice = object : FormFiller {
            override suspend fun fill(transcript: String, targets: List<FillTarget>, language: String?): List<RawFill> =
                throw AiException.ModelNotInstalled(Capability.FORM_FILLING)
        }
        val config = cloud(Capability.FORM_FILLING to ProcessingMode.ON_DEVICE).also { it.onDeviceOnly = true }
        val registry = SettingsProviderRegistry(config, gatewayFor(config), FakePromptLoader(), UnusedSpeech, UnusedStructurer, UnusedReader, UnusedDecoder, onDevice)
        // Even with the privacy switch on the step stays on the device, and it never falls back to the cloud.
        assertTrue(registry.formFiller() === onDevice)
        config.modes[Capability.FORM_FILLING] = ProcessingMode.CLOUD
        assertTrue(registry.formFiller() is GeminiFormFiller)
        config.providers[Capability.FORM_FILLING] = Provider.OPENAI
        assertTrue(registry.formFiller() is OpenAiFormFiller)
        config.providers[Capability.FORM_FILLING] = Provider.OPENROUTER
        assertTrue(registry.formFiller() is OpenRouterFormFiller)
        // Other steps keep their own settings.
        assertEquals(ProcessingMode.CLOUD, config.mode(Capability.STRUCTURING))
        assertNotNull(File("src/main/assets/prompts/fill-form.v1.txt"))
    }

    @Test
    fun aRegistryBuiltWithoutADeviceFillerActsAsIfNoModelWasInstalled() = runTest {
        val config = cloud(Capability.FORM_FILLING to ProcessingMode.ON_DEVICE)
        val registry = SettingsProviderRegistry(config, gatewayFor(config), FakePromptLoader(), UnusedSpeech, UnusedStructurer, UnusedReader, UnusedDecoder)
        try {
            registry.formFiller().fill(transcript, targets, null)
            fail("expected ModelNotInstalled")
        } catch (_: AiException.ModelNotInstalled) {
        }
    }

    // Readiness: default on-device when installed, an explicit choice otherwise, never silent cloud

    private fun ready(config: AiConfig, chosen: Boolean, installed: Boolean, keys: Set<Provider> = emptySet()) =
        FormFillingPolicy.readiness(config, chosen, installed) { it in keys }

    @Test
    fun readinessDefaultsToTheDeviceWhenInstalled() {
        val config = FakeConfig(modes = mutableMapOf(Capability.FORM_FILLING to ProcessingMode.ON_DEVICE))
        assertEquals(FormFillingReadiness.ReadyOnDevice, ready(config, chosen = false, installed = true, keys = Provider.entries.toSet()))
    }

    @Test
    fun readinessAsksForAChoiceWhenNothingIsChosenAndNoModelIsInstalled() {
        val config = FakeConfig(modes = mutableMapOf(Capability.FORM_FILLING to ProcessingMode.ON_DEVICE))
        // Even with keys saved the cloud is not used without a choice.
        assertEquals(FormFillingReadiness.NeedsChoice, ready(config, chosen = false, installed = false, keys = Provider.entries.toSet()))
    }

    @Test
    fun readinessAfterAnExplicitChoice() {
        val onDevice = FakeConfig(modes = mutableMapOf(Capability.FORM_FILLING to ProcessingMode.ON_DEVICE))
        assertEquals(FormFillingReadiness.ModelMissing, ready(onDevice, chosen = true, installed = false))
        val cloudConfig = FakeConfig(modes = mutableMapOf(Capability.FORM_FILLING to ProcessingMode.CLOUD), providers = mutableMapOf(Capability.FORM_FILLING to Provider.OPENAI))
        assertEquals(FormFillingReadiness.ReadyCloud(Provider.OPENAI), ready(cloudConfig, chosen = true, installed = false, keys = setOf(Provider.OPENAI)))
        assertEquals(FormFillingReadiness.MissingKey(Provider.OPENAI), ready(cloudConfig, chosen = true, installed = true))
        cloudConfig.onDeviceOnly = true
        assertEquals(FormFillingReadiness.PrivacyBlocked, ready(cloudConfig, chosen = true, installed = true, keys = Provider.entries.toSet()))
    }
}

private object UnusedSpeech : SpeechToText {
    override suspend fun transcribe(audio: File, lang: String?): Transcript = error("not used")
}

private object UnusedStructurer : Structurer {
    override suspend fun structure(input: CaptureContent): IdeaDraft = error("not used")
}

private object UnusedReader : ImageReader {
    override suspend fun read(file: File, mimeType: String, lang: String?): ImageContent = error("not used")
}

private object UnusedDecoder : dev.pfongkye.ideas.ai.ondevice.AudioDecoder {
    override fun decode(file: File): dev.pfongkye.ideas.ai.ondevice.PcmAudio = error("not used")
}
