package dev.pfongkye.ideas.ai.ondevice

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.LowMemoryReason
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class OnDeviceMemoryPolicyTest {
    private val gib = DeviceInfo.GIB

    private fun gb(value: Double) = (value * gib).toLong()

    private fun bench(peak: Long, ok: Boolean = true) = BenchmarkResult(
        modelId = "m",
        finishedAtEpochMs = 1,
        backend = if (ok) BenchmarkBackend.CPU else null,
        peakNativeHeapBytes = peak / 2,
        peakPssBytes = peak,
        failure = if (ok) null else "boom",
    )

    private val e2b = ModelMemoryProfile("/m/e2b", "Gemma 4 E2B", gb(2.4), 8, null, readsImages = true)
    private val e4b = ModelMemoryProfile("/m/e4b", "Gemma 4 E4B", gb(3.4), 12, null, readsImages = true)

    /** The Galaxy S23 of the bug report: 7.5 GB in total, 3.2 GB available when idle. */
    private fun s23(available: Double = 3.2, low: Boolean = false) = MemorySnapshot(gb(7.5), gb(available), low)

    private fun check(p: ModelMemoryProfile, m: MemorySnapshot, interrupted: Boolean = false) =
        OnDeviceMemoryPolicy.check(p, m, interrupted)

    private fun refusedReason(d: MemoryDecision) = (d as MemoryDecision.Refused).reason

    @Test
    fun s23LoadsE2bWithAndWithoutBenchmark() {
        assertEquals(MemoryDecision.Fits, check(e2b, s23()))
        assertEquals(MemoryDecision.Fits, check(e2b.copy(benchmark = bench(gb(2.2))), s23()))
    }

    @Test
    fun s23LoadsE4bThatBenchmarkedAt3_9GbEvenWithOnly3_2GbAvailable() {
        val measured = e4b.copy(benchmark = bench(gb(3.9)))
        assertEquals(MemoryDecision.Fits, check(measured, s23(available = 3.2)))
        assertEquals(MemoryDecision.Fits, check(measured, s23(available = 2.0)))
    }

    @Test
    fun e4bWithoutBenchmarkIsRefusedOnA7_5GbPhoneBecauseItNeeds12Gb() {
        val d = check(e4b, s23()) as MemoryDecision.Refused
        assertEquals(LowMemoryReason.DEVICE_TOO_SMALL, d.reason)
        assertEquals(gb(7.5), d.availableBytes)
        assertEquals(12 * gib, d.neededBytes)
    }

    @Test
    fun e4bWithoutHintOrBenchmarkUsesFileSizeAgainstFreeMemory() {
        val noHint = e4b.copy(minRamGb = null)
        assertEquals(MemoryDecision.Fits, check(noHint, s23(available = 3.2)))
        assertEquals(LowMemoryReason.LOW_FREE_MEMORY, refusedReason(check(noHint, s23(available = 1.5))))
    }

    @Test
    fun aFailedBenchmarkDoesNotBuyTrust() {
        val failed = e4b.copy(benchmark = bench(gb(3.9), ok = false))
        assertEquals(LowMemoryReason.DEVICE_TOO_SMALL, refusedReason(check(failed, s23())))
        assertEquals(gb(3.4), OnDeviceMemoryPolicy.neededBytes(failed))
    }

    @Test
    fun theSystemLowMemoryFlagRefusesEvenABenchmarkedModel() {
        val measured = e2b.copy(benchmark = bench(gb(2.2)))
        val d = check(measured, s23(available = 3.2, low = true)) as MemoryDecision.Refused
        assertEquals(LowMemoryReason.LOW_FREE_MEMORY, d.reason)
        assertEquals(gb(2.2), d.neededBytes)
    }

    @Test
    fun freeMemoryFarBelowTheNeedRefuses() {
        val measured = e2b.copy(benchmark = bench(gb(2.2)))
        assertEquals(MemoryDecision.Fits, check(measured, s23(available = 1.2)))
        assertEquals(LowMemoryReason.LOW_FREE_MEMORY, refusedReason(check(measured, s23(available = 1.0))))
    }

    @Test
    fun sixGbPhone() {
        val phone = MemorySnapshot(gb(5.6), gb(2.5), lowMemory = false)
        assertEquals(MemoryDecision.Fits, check(e2b.copy(minRamGb = 6), phone))
        assertEquals(LowMemoryReason.DEVICE_TOO_SMALL, refusedReason(check(e2b, phone)))
        assertEquals(MemoryDecision.Fits, check(e2b.copy(benchmark = bench(gb(2.2))), phone))
    }

    @Test
    fun aKilledLoadIsRefusedUntilMemoryReachesTheNeed() {
        val measured = e4b.copy(benchmark = bench(gb(3.9)))
        val d = check(measured, s23(available = 3.2), interrupted = true) as MemoryDecision.Refused
        assertEquals(LowMemoryReason.LOAD_INTERRUPTED, d.reason)
        assertEquals(gb(3.9), d.neededBytes)
        assertEquals(MemoryDecision.Fits, check(measured, s23(available = 4.0), interrupted = true))
    }

    @Test
    fun alternativeIsTheSmallestInstalledImageModelThatFits() {
        val installed = listOf(e2b, e4b, e2b.copy(path = "/m/n", name = "Gemma 3n", fileBytes = gb(3.0), readsImages = true))
        assertEquals("Gemma 4 E2B", OnDeviceMemoryPolicy.fittingAlternative(e4b, installed, s23(), null)?.name)
        // Not for the smallest model, for a model that cannot read images, or when the small one was killed.
        assertNull(OnDeviceMemoryPolicy.fittingAlternative(e2b, installed, s23(), null))
        assertNull(OnDeviceMemoryPolicy.fittingAlternative(e4b, listOf(e2b.copy(readsImages = false)), s23(), null))
        assertNull(OnDeviceMemoryPolicy.fittingAlternative(e4b, listOf(e2b), s23(available = 2.0), e2b.path))
    }

    // The runtime applies the policy and the marker.

    private fun runtime(
        probe: FakeDeviceProbe,
        marker: LoadMarker,
        profiles: List<ModelMemoryProfile>,
        loads: MutableList<String> = mutableListOf(),
        fail: Boolean = false,
    ) = OnDeviceRuntime(
        factory = { path, _ ->
            loads += path
            if (fail) error("native failure")
            FakeEngine()
        },
        cacheDir = tempDir(),
        probe = probe,
        installedModels = { profiles },
        loadMarker = marker,
    )

    private class FakeEngine : OnDeviceEngine {
        override suspend fun transcribe(wav: ByteArray, prompt: String) = ""
        override suspend fun generate(prompt: String) = ""
        override suspend fun readImage(image: ByteArray, prompt: String) = ""
        override fun close() {}
    }

    private fun probe(available: Double = 3.2, low: Boolean = false) =
        FakeDeviceProbe(totalRamBytes = gb(7.5), availableRamBytes = gb(available), lowMemory = low)

    @Test
    fun runtimeLoadsABenchmarkedModelAndClearsTheMarker() = runTest {
        val marker = FakeLoadMarker()
        val loads = mutableListOf<String>()
        val rt = runtime(probe(), marker, listOf(e4b.copy(benchmark = bench(gb(3.9)))), loads)
        rt.withEngine(File(e4b.path)) { }
        assertEquals(listOf(e4b.path), loads)
        assertNull(marker.loadingPath)
    }

    @Test
    fun runtimeSetsTheMarkerDuringTheLoadAndClearsItWhenTheLoadThrows() = runTest {
        val marker = FakeLoadMarker()
        var during: String? = "unset"
        val rt = OnDeviceRuntime(
            factory = { _, _ -> during = marker.loadingPath; error("native failure") },
            cacheDir = tempDir(), probe = probe(), installedModels = { listOf(e2b) }, loadMarker = marker,
        )
        try {
            rt.withEngine(File(e2b.path)) { }
            fail("expected the load error")
        } catch (_: IllegalStateException) {
        }
        assertEquals(e2b.path, during)
        assertNull(marker.loadingPath)
    }

    @Test
    fun runtimeRefusesAfterAKilledLoadWithNumbersAndAnAlternative() = runTest {
        val marker = FakeLoadMarker(loadingPath = e4b.path)
        val loads = mutableListOf<String>()
        val rt = runtime(probe(available = 3.2), marker, listOf(e2b, e4b.copy(benchmark = bench(gb(3.9)))), loads)
        try {
            rt.withEngine(File(e4b.path)) { }
            fail("expected OnDeviceLowMemory")
        } catch (e: AiException.OnDeviceLowMemory) {
            assertTrue(e.retryable)
            assertEquals(LowMemoryReason.LOAD_INTERRUPTED, e.reason)
            assertEquals("Gemma 4 E4B", e.modelName)
            assertEquals(gb(3.2), e.availableBytes)
            assertEquals(gb(3.9), e.neededBytes)
            assertEquals("Gemma 4 E2B", e.alternativeName)
        }
        assertTrue(loads.isEmpty())
        assertEquals(e4b.path, marker.loadingPath)
    }

    @Test
    fun runtimeLoadsAgainOnceMemoryHasGrownAfterAKilledLoad() = runTest {
        val marker = FakeLoadMarker(loadingPath = e4b.path)
        val loads = mutableListOf<String>()
        val rt = runtime(probe(available = 4.5), marker, listOf(e4b.copy(benchmark = bench(gb(3.9)))), loads)
        rt.withEngine(File(e4b.path)) { }
        assertEquals(1, loads.size)
        assertNull(marker.loadingPath)
    }

    @Test
    fun runtimeRefusesUnderLowMemoryAndAFileUnknownToTheCatalogueIsJudgedBySize() = runTest {
        val rt = runtime(probe(low = true), FakeLoadMarker(), emptyList())
        try {
            rt.withEngine(File(tempDir(), "x.bin").apply { writeBytes(ByteArray(10)) }) { }
            fail("expected OnDeviceLowMemory")
        } catch (e: AiException.OnDeviceLowMemory) {
            assertEquals(LowMemoryReason.LOW_FREE_MEMORY, e.reason)
            assertNull(e.alternativeName)
        }
    }

    @Test
    fun deviceTooSmallIsNotRetryableOthersAre() {
        assertFalse(AiException.OnDeviceLowMemory("m", 1, 2, LowMemoryReason.DEVICE_TOO_SMALL).retryable)
        assertTrue(AiException.OnDeviceLowMemory("m", 1, 2, LowMemoryReason.LOW_FREE_MEMORY).retryable)
        assertTrue(AiException.OnDeviceLowMemory("m", 1, 2, LowMemoryReason.LOAD_INTERRUPTED).retryable)
    }
}
