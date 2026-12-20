package dev.pfongkye.ideas.ui

import dev.pfongkye.ideas.ai.ondevice.BenchmarkBackend
import dev.pfongkye.ideas.ai.ondevice.BenchmarkResult
import dev.pfongkye.ideas.ai.ondevice.DownloadStatus
import dev.pfongkye.ideas.ai.ondevice.ModelFileState
import dev.pfongkye.ideas.ai.ondevice.ModelBenchmark
import dev.pfongkye.ideas.ai.ondevice.PromptTiming
import dev.pfongkye.ideas.ai.ondevice.ThermalLevel
import dev.pfongkye.ideas.ai.ondevice.Verdict
import dev.pfongkye.ideas.ai.ondevice.testModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelsPresentationTest {
    private fun row(
        file: ModelFileState = ModelFileState.NotInstalled,
        download: DownloadStatus = DownloadStatus.Idle,
        gated: Boolean = false,
        token: Boolean = false,
        accepted: Boolean = false,
    ) = ModelRow(
        model = testModel().copy(licenseGated = gated, hfTokenRequired = token),
        file = file,
        download = download,
        licenseAccepted = accepted,
        benchmark = null,
        lacksRam = false,
    )

    @Test
    fun deleteConfirmationFreesInstalledPlusPartialBytes() {
        assertEquals(2_000L, row(ModelFileState.Installed(2_000)).freedBytes)
        assertEquals(500L, row(ModelFileState.Partial(500)).freedBytes)
        assertEquals(0L, row().freedBytes)
    }

    @Test
    fun gatedModelNeedsTheLicenceTickedBeforeDownload() {
        assertFalse(row(gated = true).canDownload(tokenSaved = true))
        assertTrue(row(gated = true, accepted = true).canDownload(tokenSaved = true))
        assertTrue(row().canDownload(tokenSaved = false))
    }

    @Test
    fun modelThatNeedsATokenWaitsForOne() {
        assertFalse(row(token = true).canDownload(tokenSaved = false))
        assertTrue(row(token = true).canDownload(tokenSaved = true))
    }

    @Test
    fun noDownloadWhenInstalledOrAlreadyDownloading() {
        assertFalse(row(ModelFileState.Installed(1)).canDownload(true))
        assertFalse(row(download = DownloadStatus.Running(1, 10)).canDownload(true))
        assertFalse(row(download = DownloadStatus.Waiting).canDownload(true))
        assertTrue(row(ModelFileState.Partial(5), DownloadStatus.Failed("network")).canDownload(true))
    }

    @Test
    fun progressMapsBytesToFractionAndPercent() {
        val status = DownloadStatus.Running(250, 1000)
        assertEquals(0.25f, status.progressFraction()!!, 0.0001f)
        assertEquals(25, status.progressPercent())
        assertEquals(1f, DownloadStatus.Running(2000, 1000).progressFraction()!!, 0f)
        assertNull(DownloadStatus.Running(10, 0).progressFraction())
        assertNull(DownloadStatus.Waiting.progressPercent())
    }

    private fun result(loadMs: Long, ttftMs: Long, tps: Double, failure: String? = null, gpuFailure: String? = null) = BenchmarkResult(
        modelId = "m",
        finishedAtEpochMs = 1,
        backend = if (failure == null) (if (gpuFailure != null) BenchmarkBackend.CPU else BenchmarkBackend.GPU) else null,
        gpuFailure = gpuFailure,
        loadTimeMs = loadMs,
        prompts = listOf("fr", "en").map { PromptTiming(it, ttftMs, 50, tps) },
        peakNativeHeapBytes = 1_000,
        peakPssBytes = 3_000,
        thermalBefore = 0,
        thermalAfter = 3,
        failure = failure,
    )

    @Test
    fun verdictFollowsTheSixtySecondTarget() {
        assertEquals(Verdict.GOOD, benchmarkReport(result(2_000, 500, 30.0)).verdict)
        assertEquals(Verdict.SLOW, benchmarkReport(result(5_000, 2_000, 5.0)).verdict)
        assertEquals(Verdict.TOO_SLOW, benchmarkReport(result(10_000, 5_000, 1.0)).verdict)
        assertEquals(Verdict.FAILED, benchmarkReport(result(0, 0, 0.0, failure = "OutOfMemoryError")).verdict)
    }

    @Test
    fun reportCarriesTheMeasuredFigures() {
        val report = benchmarkReport(result(2_500, 800, 12.0, gpuFailure = "Boom"))
        assertEquals(BenchmarkBackend.CPU, report.backend)
        assertTrue(report.gpuFellBack)
        assertEquals(2.5, report.loadSeconds, 0.001)
        assertEquals(0.8, report.firstTokenSeconds, 0.001)
        assertEquals(12.0, report.tokensPerSecond, 0.001)
        assertEquals(3_000L, report.peakMemoryBytes)
        assertEquals(ThermalLevel.NONE, report.thermalBefore)
        assertEquals(ThermalLevel.SEVERE, report.thermalAfter)
        assertFalse(benchmarkReport(result(1, 1, 1.0)).gpuFellBack)
        assertEquals(2, ModelBenchmark.PROMPT_CHARS.size)
    }

    @Test
    fun chunkRangeShowsMinutesSecondsAndTenths() {
        assertEquals("0:00.0 - 0:27.5", chunkRangeLabel(0, 27_500))
        assertEquals("0:26.5 - 1:05.0", chunkRangeLabel(26_500, 65_000))
        assertEquals("10:00.9 - 10:01.0", chunkRangeLabel(600_950, 601_000))
    }
}
