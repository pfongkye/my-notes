package dev.pfongkye.ideas.ai.ondevice

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.FakePromptLoader
import dev.pfongkye.ideas.ai.ON_DEVICE_PROVIDER
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/** The LiteRT-LM natives do not load under Robolectric, so these tests use fake engines and a fake decoder. */
class OnDeviceSpeechTest {
    private val rate = 16_000
    private val audioModel = testModel(id = "gemma-4-e2b-it").copy(supportsAudio = true)
    private val textModel = testModel(id = "text-only")
    private val catalogue = ModelCatalogue(listOf(textModel, audioModel))

    private class FakeDecoder(val seconds: Double, val fail: Boolean = false) : AudioDecoder {
        override fun decode(file: File): PcmAudio {
            if (fail) throw AiException.AudioDecode()
            return PcmAudio(ShortArray((seconds * 16_000).toInt()) { if (it % 2 == 0) 3000 else -3000 }, 16_000)
        }
    }

    private class FakeSpeechEngine(val replies: ArrayDeque<String>, val prompts: MutableList<String>, val onClose: () -> Unit) : OnDeviceEngine {
        val wavs = mutableListOf<ByteArray>()
        override suspend fun transcribe(wav: ByteArray, prompt: String): String {
            wavs += wav
            prompts += prompt
            return replies.removeFirstOrNull() ?: "x"
        }

        override suspend fun generate(prompt: String): String = error("not used")

        override suspend fun readImage(image: ByteArray, prompt: String): String = error("not used")

        override fun close() = onClose()
    }

    private class Harness(val speech: OnDeviceSpeechToText, val store: ModelStore, val loads: () -> Int, val closes: () -> Int, val engines: List<FakeSpeechEngine>, val runtime: OnDeviceRuntime)

    private fun harness(
        seconds: Double = 10.0,
        replies: List<String> = listOf("hello there"),
        installed: Boolean = true,
        available: Long = 16L * DeviceInfo.GIB,
        decodeFails: Boolean = false,
    ): Harness {
        val store = ModelStore(tempDir())
        if (installed) {
            store.modelDir(audioModel).mkdirs()
            store.installedFile(audioModel).writeBytes(ByteArray(10))
        }
        var loads = 0
        var closes = 0
        val engines = mutableListOf<FakeSpeechEngine>()
        val prompts = mutableListOf<String>()
        val runtime = onDeviceRuntime(FakeDeviceProbe(availableRamBytes = available)) { _, _ ->
            loads++
            FakeSpeechEngine(ArrayDeque(replies), prompts) { closes++ }.also { engines += it }
        }
        val speech = OnDeviceSpeechToText(catalogue, store, runtime, FakeDecoder(seconds, decodeFails), FakePromptLoader())
        return Harness(speech, store, { loads }, { closes }, engines, runtime)
    }

    @Test
    fun pickModelNeedsAnInstalledAudioModel() {
        assertEquals("gemma-4-e2b-it", OnDeviceSpeechPolicy.pickModel(catalogue) { true }?.id)
        assertNull(OnDeviceSpeechPolicy.pickModel(catalogue) { it.id == "text-only" })
    }

    @Test
    fun memoryCheckNeedsTheFileSizePlusHeadroom() {
        val file = 2_500_000_000L
        assertFalse(OnDeviceSpeechPolicy.hasMemoryToLoad(file, file))
        assertTrue(OnDeviceSpeechPolicy.hasMemoryToLoad(file + OnDeviceSpeechPolicy.LOAD_HEADROOM_BYTES, file))
    }

    @Test
    fun promptLanguageUsesTheLanguageChoice() {
        assertEquals("auto", OnDeviceSpeechPolicy.promptLanguage(null))
        assertEquals("English (en)", OnDeviceSpeechPolicy.promptLanguage("en-GB"))
        assertEquals("French (fr)", OnDeviceSpeechPolicy.promptLanguage("fr"))
        assertEquals("auto", OnDeviceSpeechPolicy.promptLanguage("de"))
    }

    @Test
    fun cleanReplyTrimsAndRemovesWrappingQuotes() {
        assertEquals("bonjour", OnDeviceSpeechPolicy.cleanReply("  \"bonjour\" \n"))
        assertEquals("bonjour", OnDeviceSpeechPolicy.cleanReply("“bonjour”"))
        assertEquals("a \"b\" c", OnDeviceSpeechPolicy.cleanReply("a \"b\" c"))
        assertEquals("", OnDeviceSpeechPolicy.cleanReply("[no speech]"))
        assertEquals("hello", OnDeviceSpeechPolicy.cleanReply("(silence)\nhello"))
    }

    @Test
    fun transcribesShortAudioInOneClipWithTheLanguagePrompt() = runTest {
        val h = harness()
        val result = h.speech.transcribe(File("a.m4a"), "fr")
        assertEquals("hello there", result.text)
        assertEquals(ON_DEVICE_PROVIDER, result.provider)
        assertEquals("gemma-4-e2b-it", result.model)
        assertEquals(1, h.engines.single().wavs.size)
        assertTrue(h.engines.single().prompts.single().contains("lang=French (fr)"))
        assertTrue(h.engines.single().prompts.single().contains("transcribe-ondevice.v1"))
    }

    @Test
    fun longAudioIsSplitIntoClipsUnderTheLimitAndJoinedWithoutRepeats() = runTest {
        val h = harness(seconds = 70.0, replies = listOf("we build a solar bench", "a solar bench in the park", "and then we paint it"))
        val result = h.speech.transcribe(File("a.m4a"), null)
        val wavs = h.engines.single().wavs
        assertEquals(3, wavs.size)
        wavs.forEach { assertTrue(it.size <= 44 + AudioChunker.MODEL_MAX_CLIP_SECONDS * rate * 2) }
        assertEquals("we build a solar bench in the park and then we paint it", result.text)
        assertEquals(1, h.loads())
    }

    @Test
    fun silentAudioGivesAnEmptyTranscriptWithoutLoadingTheModel() = runTest {
        val store = ModelStore(tempDir()).also {
            it.modelDir(audioModel).mkdirs()
            it.installedFile(audioModel).writeBytes(ByteArray(1))
        }
        var loads = 0
        val runtime = onDeviceRuntime { _, _ -> loads++; error("must not load") }
        val silent = object : AudioDecoder {
            override fun decode(file: File) = PcmAudio(ShortArray(5 * rate), rate)
        }
        val result = OnDeviceSpeechToText(catalogue, store, runtime, silent, FakePromptLoader()).transcribe(File("a"), null)
        assertEquals("", result.text)
        assertEquals(0, loads)
    }

    @Test
    fun missingModelThrowsModelNotInstalledAndNeverLoads() = runTest {
        val h = harness(installed = false)
        try {
            h.speech.transcribe(File("a.m4a"), null)
            fail("expected ModelNotInstalled")
        } catch (_: AiException.ModelNotInstalled) {
        }
        assertEquals(0, h.loads())
    }

    @Test
    fun lowMemoryIsARetryableErrorBeforeLoading() = runTest {
        val h = harness(available = 100)
        try {
            h.speech.transcribe(File("a.m4a"), null)
            fail("expected OnDeviceLowMemory")
        } catch (e: AiException.OnDeviceLowMemory) {
            assertTrue(e.retryable)
        }
        assertEquals(0, h.loads())
    }

    @Test
    fun decodeFailureIsNotRetryable() = runTest {
        val h = harness(decodeFails = true)
        try {
            h.speech.transcribe(File("a.m4a"), null)
            fail("expected AudioDecode")
        } catch (e: AiException.AudioDecode) {
            assertFalse(e.retryable)
        }
    }

    @Test
    fun engineStaysLoadedBetweenCapturesAndReleaseClosesIt() = runTest {
        val h = harness(replies = listOf("one two", "three four"))
        h.speech.transcribe(File("a"), null)
        h.speech.transcribe(File("b"), null)
        assertEquals(1, h.loads())
        assertEquals(0, h.closes())
        h.runtime.release()
        assertEquals(1, h.closes())
        h.runtime.release()
        assertEquals(1, h.closes())
        h.speech.transcribe(File("c"), null)
        assertEquals(2, h.loads())
    }

    @Test
    fun engineFailureSurfacesAsAnAiException() = runTest {
        val store = ModelStore(tempDir()).also {
            it.modelDir(audioModel).mkdirs()
            it.installedFile(audioModel).writeBytes(ByteArray(1))
        }
        val runtime = onDeviceRuntime { _, _ ->
            object : OnDeviceEngine {
                override suspend fun transcribe(wav: ByteArray, prompt: String): String = throw IllegalStateException("boom")
                override suspend fun generate(prompt: String): String = error("not used")
                override suspend fun readImage(image: ByteArray, prompt: String): String = error("not used")
                override fun close() {}
            }
        }
        try {
            OnDeviceSpeechToText(catalogue, store, runtime, FakeDecoder(5.0), FakePromptLoader()).transcribe(File("a"), null)
            fail("expected Unexpected")
        } catch (_: AiException.Unexpected) {
        }
    }

    @Test
    fun benchmarkAndTranscriptionDoNotRunTogether() = runTest {
        val h = harness()
        assertTrue(h.runtime.tryLockForBenchmark())
        assertFalse(h.runtime.tryLockForBenchmark())
        h.runtime.release() // does nothing while a benchmark holds the lock
        h.runtime.unlockForBenchmark()
        assertTrue(h.runtime.tryLockForBenchmark())
        h.runtime.unlockForBenchmark()
    }

    @Test
    fun benchmarkFreesTheLoadedSpeechEngine() = runTest {
        val h = harness()
        h.speech.transcribe(File("a"), null)
        assertEquals(0, h.closes())
        assertTrue(h.runtime.tryLockForBenchmark())
        assertEquals(1, h.closes())
        h.runtime.unlockForBenchmark()
    }

    @Test
    fun runnerReturnsNullWhileATranscriptionHoldsTheLock() = runTest {
        val h = harness()
        val bench = testModel()
        val store = ModelStore(tempDir()).also {
            it.modelDir(bench).mkdirs()
            it.installedFile(bench).writeBytes(ByteArray(1))
        }
        val runner = ModelBenchmarkRunner(
            ModelCatalogue(listOf(bench)),
            store,
            FakeModelPrefs(),
            ModelBenchmark({ _, _, _ -> error("not loaded") }, FakeDeviceProbe(), tempDir()),
            h.runtime,
        )
        h.runtime.withEngine(File("x")) { assertNull(runner.run(bench.id)) }
        assertNull(runner.running.value)
    }

    @Test
    fun reportsProgressForEachClipAndTheAudioLength() = runTest {
        val h = harness(seconds = 70.0, replies = listOf("we build a solar bench", "a solar bench in the park", "and then we paint it"))
        val seen = mutableListOf<Pair<Int, Int>>()
        val result = h.speech.transcribeMeasured(File("a.m4a"), null) { done, total -> seen += done to total }
        assertEquals(listOf(0 to 3, 1 to 3, 2 to 3, 3 to 3), seen)
        assertEquals(70.0, result.audioSeconds, 1e-6)
    }

    @Test
    fun exclusiveTranscriptionRefusesWhileTheModelLockIsHeld() = runTest {
        val h = harness()
        assertTrue(h.runtime.tryLockForBenchmark())
        try {
            h.speech.transcribeMeasured(File("a.m4a"), null, exclusive = true)
            fail("expected OnDeviceBusy")
        } catch (_: AiException.OnDeviceBusy) {
        } finally {
            h.runtime.unlockForBenchmark()
        }
        assertEquals(0, h.loads())
        assertEquals("hello there", h.speech.transcribeMeasured(File("a.m4a"), null, exclusive = true).transcript.text)
    }

    @Test
    fun installedAudioModelsListsOnlyInstalledAudioModelsInCatalogueOrder() {
        val e4b = audioModel.copy(id = "gemma-4-e4b-it")
        val all = ModelCatalogue(listOf(textModel, audioModel, e4b))
        assertEquals(listOf("gemma-4-e2b-it", "gemma-4-e4b-it"), OnDeviceSpeechPolicy.installedAudioModels(all) { true }.map { it.id })
        assertEquals(listOf("gemma-4-e4b-it"), OnDeviceSpeechPolicy.installedAudioModels(all) { it.id == "gemma-4-e4b-it" }.map { it.id })
        assertTrue(OnDeviceSpeechPolicy.installedAudioModels(all) { false }.isEmpty())
    }

    @Test
    fun aRequestedModelThatIsNotInstalledIsRefused() = runTest {
        val h = harness()
        try {
            h.speech.transcribeMeasured(File("a.m4a"), null, modelId = "gemma-4-e4b-it")
            fail("expected ModelNotInstalled")
        } catch (_: AiException.ModelNotInstalled) {
        }
        try {
            h.speech.transcribeMeasured(File("a.m4a"), null, modelId = "text-only")
            fail("expected ModelNotInstalled")
        } catch (_: AiException.ModelNotInstalled) {
        }
        assertEquals(0, h.loads())
    }

    @Test
    fun aRequestedInstalledModelIsUsed() = runTest {
        val h = harness()
        val measured = h.speech.transcribeMeasured(File("a.m4a"), null, modelId = "gemma-4-e2b-it")
        assertEquals("gemma-4-e2b-it", measured.transcript.model)
    }

    @Test
    fun reportsEachClipWithItsTimeRangeAndJoinPosition() = runTest {
        val h = harness(seconds = 70.0, replies = listOf("we build a solar bench", "a solar bench in the park", "and then we paint it"))
        val measured = h.speech.transcribeMeasured(File("a.m4a"), null)
        val chunks = measured.chunks
        assertEquals(listOf(0, 1, 2), chunks.map { it.index })
        assertEquals(0L, chunks[0].startMs)
        assertEquals(70_000L, chunks[2].endMs)
        // Each clip starts 1 s before the previous one ended.
        assertEquals(1_000L, chunks[0].endMs - chunks[1].startMs)
        assertEquals(1_000L, chunks[1].endMs - chunks[2].startMs)
        assertEquals("we build a solar bench", chunks[0].text)
        assertEquals("a solar bench in the park", chunks[1].text)
        assertEquals(listOf(0, 3, 0), chunks.map { it.droppedWords })
        val text = measured.transcript.text
        assertEquals(0, chunks[0].joinOffset)
        assertEquals(text.indexOf("in the park"), chunks[1].joinOffset)
        assertEquals(text.indexOf("and then"), chunks[2].joinOffset)
    }

    @Test
    fun silentAudioHasNoChunks() = runTest {
        val h = harness(seconds = 0.0)
        assertTrue(h.speech.transcribeMeasured(File("a.m4a"), null).chunks.isEmpty())
    }
}
