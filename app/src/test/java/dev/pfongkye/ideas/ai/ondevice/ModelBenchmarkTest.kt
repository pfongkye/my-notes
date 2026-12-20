package dev.pfongkye.ideas.ai.ondevice

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The LiteRT-LM native libraries do not load under Robolectric, so the real engine
 * ([LiteRtLmEngineFactory]) is not tested on the JVM. These tests use a fake engine.
 */
class ModelBenchmarkTest {
    private val model = testModel()

    private class FakeEngine(val chunks: Int, val onClose: () -> Unit, val failGenerate: Boolean = false) : LlmEngine {
        override suspend fun generate(prompt: String, maxChunks: Int, onChunk: (String) -> Unit) {
            if (failGenerate) throw IllegalStateException("boom")
            repeat(minOf(chunks, maxChunks)) { onChunk("t") }
        }

        override fun close() = onClose()
    }

    private fun benchmark(probe: FakeDeviceProbe = FakeDeviceProbe(), factory: LlmEngineFactory) =
        ModelBenchmark(factory, probe, tempDir())

    @Test
    fun usesGpuWhenItLoadsAndClosesTheEngine() = runTest {
        var closed = 0
        val tried = mutableListOf<BenchmarkBackend>()
        val result = benchmark { _, backend, _ ->
            tried += backend
            FakeEngine(10, { closed++ })
        }.run(model, tempDir().resolve("m.bin"))
        assertEquals(listOf(BenchmarkBackend.GPU), tried)
        assertEquals(BenchmarkBackend.GPU, result.backend)
        assertNull(result.gpuFailure)
        assertNull(result.failure)
        assertEquals(listOf("fr", "en"), result.prompts.map { it.language })
        assertEquals(1, closed)
    }

    @Test
    fun fallsBackToCpuWhenGpuFails() = runTest {
        val result = benchmark { _, backend, _ ->
            if (backend == BenchmarkBackend.GPU) throw UnsatisfiedLinkError("no gpu")
            FakeEngine(5, {})
        }.run(model, tempDir().resolve("m.bin"))
        assertEquals(BenchmarkBackend.CPU, result.backend)
        assertEquals("UnsatisfiedLinkError", result.gpuFailure)
        assertNull(result.failure)
    }

    @Test
    fun reportsFailureWhenNoBackendLoads() = runTest {
        val result = benchmark { _, _, _ -> throw IllegalStateException("bad model") }.run(model, tempDir().resolve("m.bin"))
        assertNull(result.backend)
        assertEquals("IllegalStateException", result.failure)
        assertEquals(Verdict.FAILED, BenchmarkMath.verdict(result, ModelBenchmark.PROMPT_CHARS))
    }

    @Test
    fun closesEngineWhenGenerationFails() = runTest {
        var closed = 0
        val result = benchmark { _, _, _ -> FakeEngine(1, { closed++ }, failGenerate = true) }.run(model, tempDir().resolve("m.bin"))
        assertEquals("IllegalStateException", result.failure)
        assertEquals(1, closed)
    }

    @Test
    fun recordsPeakMemoryAndThermal() = runTest {
        val probe = FakeDeviceProbe(thermalStatus = 1, nativeHeapBytes = 500, processPssBytes = 900)
        val result = benchmark(probe) { _, _, _ ->
            probe.nativeHeapBytes = 4000
            probe.thermalStatus = 3
            FakeEngine(3, { probe.nativeHeapBytes = 10 })
        }.run(model, tempDir().resolve("m.bin"))
        assertEquals(4000L, result.peakNativeHeapBytes)
        assertEquals(900L, result.peakPssBytes)
        assertEquals(1, result.thermalBefore)
        assertEquals(3, result.thermalAfter)
    }

    @Test
    fun resultSurvivesJsonRoundTrip() {
        val r = BenchmarkResult("m", 5, BenchmarkBackend.CPU, null, 1200, listOf(PromptTiming("en", 300, 40, 12.5)))
        assertEquals(r, BenchmarkResult.fromJson(r.toJson()))
        assertNull(BenchmarkResult.fromJson("garbage"))
        assertNull(BenchmarkResult.fromJson(null))
    }

    private val chars = listOf(400, 400)

    private fun result(loadMs: Long, ttftMs: Long, decode: Double) = BenchmarkResult(
        "m", 0, BenchmarkBackend.GPU, null, loadMs,
        listOf(PromptTiming("fr", ttftMs, 50, decode), PromptTiming("en", ttftMs, 50, decode)),
    )

    @Test
    fun decodeRateMath() {
        assertEquals(10.0, BenchmarkMath.decodeRate(11, 1000, 2000), 1e-9)
        assertEquals(0.0, BenchmarkMath.decodeRate(1, 1000, 2000), 0.0)
        assertEquals(0.0, BenchmarkMath.decodeRate(5, 1000, 1000), 0.0)
    }

    @Test
    fun estimateAddsLoadPrefillAndDecode() {
        // 400 chars = 100 tokens in 1 s -> 100 tok/s prefill. 500/100 = 5 s. 300 tokens at 10 tok/s = 30 s. Load 5 s.
        val seconds = BenchmarkMath.estimateNoteSeconds(result(5000, 1000, 10.0), chars)!!
        assertEquals(40.0, seconds, 1e-6)
        assertEquals(Verdict.GOOD, BenchmarkMath.verdict(result(5000, 1000, 10.0), chars))
    }

    @Test
    fun verdictThresholds() {
        assertEquals(Verdict.SLOW, BenchmarkMath.verdict(result(5000, 1000, 5.0), chars)) // 5 + 5 + 60 = 70 s
        assertEquals(Verdict.TOO_SLOW, BenchmarkMath.verdict(result(5000, 1000, 2.0), chars)) // 5 + 5 + 150 s
    }

    @Test
    fun unknownSpeedGivesNoEstimate() {
        assertNull(BenchmarkMath.estimateNoteSeconds(result(1000, 1000, 0.0), chars))
        assertEquals(Verdict.FAILED, BenchmarkMath.verdict(result(1000, 1000, 0.0), chars))
        assertNull(BenchmarkMath.estimateNoteSeconds(BenchmarkResult("m", 0, null, failure = "x"), chars))
    }

    @Test
    fun runnerStoresResultAndRefusesNotInstalledModels() = runTest {
        val catalogue = ModelCatalogue(listOf(model))
        val store = ModelStore(tempDir())
        val prefs = FakeModelPrefs()
        val runner = ModelBenchmarkRunner(catalogue, store, prefs, benchmark { _, _, _ -> FakeEngine(4, {}) }, onDeviceRuntime())
        assertNull(runner.run(model.id))
        assertNull(runner.run("unknown"))
        store.modelDir(model).mkdirs()
        store.installedFile(model).writeBytes(ByteArray(3))
        assertNotNull(runner.run(model.id))
        assertNotNull(runner.lastResult(model.id))
        assertNull(runner.running.value)
        assertTrue(prefs.lastBenchmarkJson(model.id) != null)
        assertFalse(prefs.lastBenchmarkJson(model.id)!!.isEmpty())
    }
}
