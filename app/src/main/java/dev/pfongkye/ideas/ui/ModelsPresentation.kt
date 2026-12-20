package dev.pfongkye.ideas.ui

import dev.pfongkye.ideas.ai.ondevice.BenchmarkBackend
import dev.pfongkye.ideas.ai.ondevice.BenchmarkMath
import dev.pfongkye.ideas.ai.ondevice.BenchmarkResult
import dev.pfongkye.ideas.ai.ondevice.DeviceInfo
import dev.pfongkye.ideas.ai.ondevice.DownloadStatus
import dev.pfongkye.ideas.ai.ondevice.ModelBenchmark
import dev.pfongkye.ideas.ai.ondevice.ModelFileState
import dev.pfongkye.ideas.ai.ondevice.ThermalLevel
import dev.pfongkye.ideas.ai.ondevice.Verdict

/* Pure state mapping for the AI models screen, kept apart from Compose so it is unit tested. */

val ModelRow.installedBytes: Long? get() = (file as? ModelFileState.Installed)?.bytes

val ModelRow.partialBytes: Long? get() = (file as? ModelFileState.Partial)?.bytes

val ModelRow.isDownloading: Boolean get() = download is DownloadStatus.Running || download is DownloadStatus.Waiting

/** What deleting this model frees: the installed file and any partial download. Shown in the confirmation. */
val ModelRow.freedBytes: Long get() = (installedBytes ?: 0L) + (partialBytes ?: 0L)

/** The licence box must be ticked first for gated models, and a token saved for models that need one. */
fun ModelRow.canDownload(tokenSaved: Boolean): Boolean =
    installedBytes == null && !isDownloading &&
        (!model.hfTokenRequired || tokenSaved) &&
        (!model.licenseGated || licenseAccepted)

/** Fraction from 0 to 1, or null when the size is unknown (an indeterminate bar). */
fun DownloadStatus.progressFraction(): Float? = when (this) {
    is DownloadStatus.Running -> if (total > 0) (bytes.toFloat() / total).coerceIn(0f, 1f) else null
    else -> null
}

/** Whole percent for the label next to the progress bar. */
fun DownloadStatus.progressPercent(): Int? = progressFraction()?.let { (it * 100).toInt() }

/** A benchmark result turned into the numbers the screen shows. */
data class BenchmarkReport(
    val verdict: Verdict,
    val backend: BenchmarkBackend?,
    /** True when the GPU failed and the CPU ran instead. */
    val gpuFellBack: Boolean,
    val loadSeconds: Double,
    val firstTokenSeconds: Double,
    val tokensPerSecond: Double,
    /** Estimated seconds to process a 2 minute note, or null when unknown. */
    val noteSeconds: Double?,
    val peakMemoryBytes: Long,
    val thermalBefore: ThermalLevel,
    val thermalAfter: ThermalLevel,
    val failure: String?,
)

fun benchmarkReport(result: BenchmarkResult): BenchmarkReport = BenchmarkReport(
    verdict = BenchmarkMath.verdict(result, ModelBenchmark.PROMPT_CHARS),
    backend = result.backend,
    gpuFellBack = result.gpuFailure != null && result.backend == BenchmarkBackend.CPU,
    loadSeconds = result.loadTimeMs / 1000.0,
    firstTokenSeconds = result.prompts.map { it.timeToFirstTokenMs }.average().takeIf { !it.isNaN() }?.div(1000.0) ?: 0.0,
    tokensPerSecond = BenchmarkMath.averageDecodeTokensPerSecond(result),
    noteSeconds = BenchmarkMath.estimateNoteSeconds(result, ModelBenchmark.PROMPT_CHARS),
    peakMemoryBytes = maxOf(result.peakPssBytes, result.peakNativeHeapBytes),
    thermalBefore = DeviceInfo.thermalLevel(result.thermalBefore),
    thermalAfter = DeviceInfo.thermalLevel(result.thermalAfter),
    failure = result.failure,
)

/** "Date · mm:ss" for a voice capture in the test picker. The duration is missing for recordings that did not finish. */
fun testCaptureLabel(date: String, durationMs: Long?): String =
    if (durationMs == null) date else "$date · ${formatDuration(durationMs)}"

/** "0:05.0 - 0:32.5" for the time range of one clip. */
fun chunkRangeLabel(startMs: Long, endMs: Long): String = "${clock(startMs)} - ${clock(endMs)}"

private fun clock(ms: Long): String {
    val tenths = ms.coerceAtLeast(0) / 100
    return "%d:%02d.%d".format(java.util.Locale.ROOT, tenths / 600, tenths / 10 % 60, tenths % 10)
}
