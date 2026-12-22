package dev.pfongkye.ideas.ai

import dev.pfongkye.ideas.ai.openrouter.ModelFilter
import dev.pfongkye.ideas.ai.openrouter.ModelKind
import dev.pfongkye.ideas.ai.openrouter.OpenRouterModelList
import dev.pfongkye.ideas.ai.openrouter.OpenRouterModelParser
import dev.pfongkye.ideas.ai.openrouter.PriceFormat
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Locale

class OpenRouterModelsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** Shaped like GET /api/v1/models (see the Model schema in the OpenRouter OpenAPI file), trimmed. */
    private val fixture = """
    {"data":[
      {"id":"google/gemini-3.8-flash","canonical_slug":"google/gemini-3.8-flash","name":"Google: Gemini 3.8 Flash","created":1766000000,
       "context_length":1048576,
       "architecture":{"modality":"text+image+file->text","input_modalities":["text","image","file"],"output_modalities":["text"],"tokenizer":"Gemini"},
       "pricing":{"prompt":"0.00000015","completion":"0.0000006","request":"0","image":"0"},
       "top_provider":{"context_length":1048576,"max_completion_tokens":65536,"is_moderated":false},
       "supported_parameters":["structured_outputs","response_format","temperature"]},
      {"id":"meta-llama/llama-3.3-70b-instruct","name":"Meta: Llama 3.3 70B Instruct","context_length":131072,
       "architecture":{"input_modalities":["text"],"output_modalities":["text"]},
       "pricing":{"prompt":"0.0000001","completion":"0.00000032"}},
      {"id":"vendor/free-model:free","name":"Free Model","context_length":32768,
       "architecture":{"input_modalities":["text","image"],"output_modalities":["text"]},
       "pricing":{"prompt":"0","completion":"0"}},
      {"id":"openrouter/auto","name":"Auto Router","context_length":2000000,
       "architecture":{"input_modalities":["text","image"],"output_modalities":["text"]},
       "pricing":{"prompt":"-1","completion":"-1"}},
      {"id":"openai/whisper-large-v3","name":"OpenAI: Whisper Large v3",
       "architecture":{"input_modalities":["audio"],"output_modalities":["transcription"]},
       "pricing":{"prompt":"0.000001"}},
      {"name":"No id, skipped"},
      "not an object",
      {"id":"odd/shape","context_length":"big","architecture":"none","pricing":{"prompt":"free"}}
    ]}
    """.trimIndent()

    private val models get() = OpenRouterModelParser.parse(fixture)

    @Test
    fun parser_readsFieldsAndSkipsBrokenEntries() {
        val all = models
        assertEquals(
            listOf("google/gemini-3.8-flash", "meta-llama/llama-3.3-70b-instruct", "vendor/free-model:free", "openrouter/auto", "openai/whisper-large-v3", "odd/shape"),
            all.map { it.id },
        )
        val gemini = all.first()
        assertEquals("Google: Gemini 3.8 Flash", gemini.name)
        assertEquals(1048576, gemini.contextLength)
        assertEquals(setOf("text", "image", "file"), gemini.inputModalities)
        assertEquals(1.5e-7, gemini.promptPrice!!, 1e-12)
        assertEquals(6e-7, gemini.completionPrice!!, 1e-12)
    }

    @Test
    fun parser_treatsVariablePricesAndOddFieldsAsUnknown() {
        val auto = models.first { it.id == "openrouter/auto" }
        assertNull(auto.promptPrice)
        val odd = models.first { it.id == "odd/shape" }
        assertEquals("odd/shape", odd.name)
        assertNull(odd.contextLength)
        assertNull(odd.promptPrice)
        assertTrue(odd.inputModalities.isEmpty())
    }

    @Test
    fun parser_emptyOrMissingDataGivesAnEmptyList() {
        assertTrue(OpenRouterModelParser.parse("""{"data":[]}""").isEmpty())
        assertTrue(OpenRouterModelParser.parse("""{}""").isEmpty())
    }

    @Test
    fun filter_structuringNeedsTextInAndOut() {
        val ids = ModelFilter.forStructuring(models).map { it.id }
        assertTrue("meta-llama/llama-3.3-70b-instruct" in ids)
        assertTrue("google/gemini-3.8-flash" in ids)
        assertFalse("openai/whisper-large-v3" in ids)
        assertFalse("odd/shape" in ids)
    }

    @Test
    fun filter_imageReadingNeedsImageInput() {
        val ids = ModelFilter.forImageReading(models).map { it.id }
        assertEquals(listOf("google/gemini-3.8-flash", "vendor/free-model:free", "openrouter/auto"), ids)
    }

    @Test
    fun filter_speechNeedsTranscriptionOutput() {
        assertEquals(listOf("openai/whisper-large-v3"), ModelFilter.forCapability(Capability.SPEECH_TO_TEXT, models).map { it.id })
    }

    @Test
    fun filter_searchMatchesNameOrIdIgnoringCase() {
        assertEquals(listOf("meta-llama/llama-3.3-70b-instruct"), ModelFilter.search(models, " LLAMA ").map { it.id })
        assertEquals(models.size, ModelFilter.search(models, "  ").size)
    }

    @Test
    fun price_isPerMillionTokensInTheLocaleFormat() {
        assertEquals("$0.15", PriceFormat.perMillion(1.5e-7, Locale.US))
        val fr = PriceFormat.perMillion(1.5e-7, Locale.FRANCE)!!
        assertTrue(fr, fr.startsWith("0,15"))
        assertEquals("$0.075", PriceFormat.perMillion(7.5e-8, Locale.US))
        assertEquals("$3.00", PriceFormat.perMillion(3e-6, Locale.US))
        assertNull(PriceFormat.perMillion(null, Locale.US))
        assertTrue(PriceFormat.isFree(models.first { it.id.endsWith(":free") }))
        assertFalse(PriceFormat.isFree(models.first()))
    }

    // List with cache

    private fun listFor(config: AiConfig, now: () -> Long, base: String, dir: File = File(tmp.root, "cache")) =
        OpenRouterModelList(CloudGateway(OkHttpClient(), config, InMemorySecretStore()), dir, now, base)

    @Test
    fun list_fetchesWithoutAKeyAndCaches() = runTest {
        val server = newServer(json(fixture))
        val list = listFor(FakeConfig(), { 1_000L }, server.url("/api").toString())
        val first = list.load(ModelKind.TEXT)
        assertFalse(first.fromCache)
        assertEquals(1_000L, first.fetchedAtMillis)
        val request = server.takeRequest()
        assertEquals("/api/v1/models", request.url.encodedPath)
        assertNull(request.headers["Authorization"])
        // A second call inside the age limit reads the file.
        val second = list.load(ModelKind.TEXT)
        assertTrue(second.fromCache)
        assertEquals(first.models, second.models)
        assertEquals(1, server.requestCount)
        server.close()
    }

    @Test
    fun list_transcriptionKindAsksForTranscriptionOutputsAndKeepsItsOwnCache() = runTest {
        val server = newServer(json(fixture), json("""{"data":[{"id":"x/stt","name":"X","architecture":{"output_modalities":["transcription"]}}]}"""))
        val list = listFor(FakeConfig(), { 5L }, server.url("/api").toString())
        list.load(ModelKind.TEXT)
        server.takeRequest()
        val stt = list.load(ModelKind.TRANSCRIPTION)
        assertEquals(listOf("x/stt"), stt.models.map { it.id })
        assertEquals("output_modalities=transcription", server.takeRequest().url.encodedQuery)
        server.close()
    }

    @Test
    fun list_refreshReplacesTheCache() = runTest {
        val server = newServer(json(fixture), json("""{"data":[{"id":"only/one","name":"One"}]}"""))
        var clock = 1L
        val list = listFor(FakeConfig(), { clock }, server.url("/api").toString())
        list.load(ModelKind.TEXT)
        clock = 2L
        val refreshed = list.load(ModelKind.TEXT, refresh = true)
        assertEquals(listOf("only/one"), refreshed.models.map { it.id })
        assertEquals(2L, refreshed.fetchedAtMillis)
        assertEquals(listOf("only/one"), list.cached(ModelKind.TEXT)!!.models.map { it.id })
        server.close()
    }

    @Test
    fun list_refetchesWhenTheCacheIsOld() = runTest {
        val server = newServer(json(fixture), json("""{"data":[{"id":"new/one","name":"New"}]}"""))
        var clock = 0L
        val list = listFor(FakeConfig(), { clock }, server.url("/api").toString())
        list.load(ModelKind.TEXT)
        clock = 25L * 60 * 60 * 1000
        assertEquals(listOf("new/one"), list.load(ModelKind.TEXT).models.map { it.id })
        server.close()
    }

    @Test
    fun list_worksOfflineFromTheCache() = runTest {
        val server = newServer(json(fixture))
        val dir = File(tmp.root, "cache")
        listFor(FakeConfig(), { 1L }, server.url("/api").toString(), dir).load(ModelKind.TEXT)
        server.close() // the network is gone
        val offline = listFor(FakeConfig(), { 1L }, server.url("/api").toString(), dir)
        val result = offline.load(ModelKind.TEXT, refresh = true)
        assertTrue(result.fromCache)
        assertTrue(result.refreshError is AiException.Network)
        assertEquals(6, result.models.size)
        assertEquals(1L, result.fetchedAtMillis)
    }

    @Test
    fun list_failsWithoutACacheWhenTheNetworkIsGone() = runTest {
        val server = newServer()
        val base = server.url("/api").toString()
        server.close()
        try {
            listFor(FakeConfig(), { 1L }, base).load(ModelKind.TEXT)
            fail("expected Network")
        } catch (e: AiException.Network) {
            assertTrue(e.retryable)
        }
    }

    @Test
    fun list_privacySwitchSendsNothingAndServesTheCache() = runTest {
        val server = newServer(json(fixture))
        val dir = File(tmp.root, "cache")
        listFor(FakeConfig(), { 1L }, server.url("/api").toString(), dir).load(ModelKind.TEXT)
        assertEquals(1, server.requestCount)
        val blocked = listFor(FakeConfig(onDeviceOnly = true), { 1L }, server.url("/api").toString(), dir)
        val result = blocked.load(ModelKind.TEXT, refresh = true)
        assertTrue(result.fromCache)
        assertTrue(result.refreshError is AiException.CloudBlocked)
        assertEquals(1, server.requestCount)
        // With no cache it is a plain refusal and still no request.
        try {
            listFor(FakeConfig(onDeviceOnly = true), { 1L }, server.url("/api").toString(), File(tmp.root, "other")).load(ModelKind.TEXT)
            fail("expected CloudBlocked")
        } catch (_: AiException.CloudBlocked) {
        }
        assertEquals(1, server.requestCount)
        server.close()
    }

    @Test
    fun list_listIsNotBlockedByStepModes() = runTest {
        val server = newServer(json(fixture))
        val config = FakeConfig(modes = Capability.entries.associateWith { ProcessingMode.ON_DEVICE }.toMutableMap())
        assertFalse(listFor(config, { 1L }, server.url("/api").toString()).load(ModelKind.TEXT).fromCache)
        server.close()
    }

    @Test
    fun list_corruptOrUnreadableDataIsNotCached() = runTest {
        val server = newServer(json("not json"), json(fixture))
        val dir = File(tmp.root, "cache")
        val list = listFor(FakeConfig(), { 1L }, server.url("/api").toString(), dir)
        try {
            list.load(ModelKind.TEXT)
            fail("expected InvalidOutput")
        } catch (_: AiException.InvalidOutput) {
        }
        assertNull(list.cached(ModelKind.TEXT))
        File(dir, ModelKind.TEXT.fileName).apply { dir.mkdirs() }.writeText("{broken")
        assertNull(list.cached(ModelKind.TEXT))
        assertNotNull(list.load(ModelKind.TEXT, refresh = true))
        server.close()
    }
}
