package dev.pfongkye.ideas.ai.ondevice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

enum class BenchmarkBackend { GPU, CPU }

/** A loaded model. Closing it releases the native memory. */
interface LlmEngine : AutoCloseable {
    /**
     * Generates a reply to [prompt] and calls [onChunk] for each streamed piece of text (about one token).
     * Stops after [maxChunks] pieces. Suspends until done and stops quickly when the coroutine is cancelled.
     */
    suspend fun generate(prompt: String, maxChunks: Int, onChunk: (String) -> Unit)
}

/**
 * The only seam to LiteRT-LM. The real implementation is [LiteRtLmEngineFactory]; tests use a fake,
 * because the LiteRT-LM native libraries cannot load under Robolectric and the real engine is
 * therefore not covered by JVM tests.
 */
fun interface LlmEngineFactory {
    /** Loads the model. Blocking and slow (seconds). Throws when the backend is not available. */
    fun load(modelPath: String, backend: BenchmarkBackend, cacheDir: String): LlmEngine
}

@Serializable
data class PromptTiming(
    val language: String,
    val timeToFirstTokenMs: Long,
    val tokens: Int,
    val decodeTokensPerSecond: Double,
)

@Serializable
data class BenchmarkResult(
    val modelId: String,
    val finishedAtEpochMs: Long,
    /** The backend that actually ran, or null when none could load the model. */
    val backend: BenchmarkBackend?,
    /** Set when the GPU failed and the CPU ran instead. */
    val gpuFailure: String? = null,
    val loadTimeMs: Long = 0,
    val prompts: List<PromptTiming> = emptyList(),
    val peakNativeHeapBytes: Long = 0,
    val peakPssBytes: Long = 0,
    val thermalBefore: Int = 0,
    val thermalAfter: Int = 0,
    val failure: String? = null,
) {
    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun fromJson(text: String?): BenchmarkResult? =
            text?.let { runCatching { json.decodeFromString(serializer(), it) }.getOrNull() }
    }
}

/** True when the benchmark loaded the model and measured speed, so the model runs on this device. */
val BenchmarkResult?.succeeded: Boolean get() = this != null && failure == null && backend != null

enum class Verdict { GOOD, SLOW, TOO_SLOW, FAILED }

/** Pure arithmetic on a [BenchmarkResult], kept apart from the engine so it is unit tested. */
object BenchmarkMath {
    /** Target N3: a 1 to 2 minute voice note is processed in about this many seconds. */
    const val TARGET_SECONDS = 60.0

    /** Above this the user is likely to find it too slow. */
    const val LIMIT_SECONDS = 120.0

    /** A 2 minute note is about 300 spoken words, about 500 input tokens with the prompt, and a card of about 300 tokens. */
    const val NOTE_INPUT_TOKENS = 500
    const val NOTE_OUTPUT_TOKENS = 300

    /** Roughly four characters per token. Only used to turn the benchmark prompt length into a token count. */
    const val CHARS_PER_TOKEN = 4.0

    fun averageDecodeTokensPerSecond(result: BenchmarkResult): Double =
        result.prompts.map { it.decodeTokensPerSecond }.filter { it > 0 }.average().takeIf { !it.isNaN() } ?: 0.0

    /** Prefill speed from the time to first token of a prompt of [promptChars] characters. */
    fun prefillTokensPerSecond(timing: PromptTiming, promptChars: Int): Double {
        if (timing.timeToFirstTokenMs <= 0) return 0.0
        return (promptChars / CHARS_PER_TOKEN) / (timing.timeToFirstTokenMs / 1000.0)
    }

    /**
     * Seconds to process one 2 minute note: load, read the input, write the card. Returns null when
     * the speeds are unknown. [promptChars] are the lengths of the benchmark prompts, in the same order.
     */
    fun estimateNoteSeconds(result: BenchmarkResult, promptChars: List<Int>): Double? {
        if (result.failure != null || result.backend == null || result.prompts.isEmpty()) return null
        val decode = averageDecodeTokensPerSecond(result)
        val prefill = result.prompts.zip(promptChars).map { (t, chars) -> prefillTokensPerSecond(t, chars) }
            .filter { it > 0 }.average().takeIf { !it.isNaN() } ?: 0.0
        if (decode <= 0 || prefill <= 0) return null
        return result.loadTimeMs / 1000.0 + NOTE_INPUT_TOKENS / prefill + NOTE_OUTPUT_TOKENS / decode
    }

    fun verdict(result: BenchmarkResult, promptChars: List<Int>): Verdict {
        val seconds = estimateNoteSeconds(result, promptChars) ?: return Verdict.FAILED
        return when {
            seconds <= TARGET_SECONDS -> Verdict.GOOD
            seconds <= LIMIT_SECONDS -> Verdict.SLOW
            else -> Verdict.TOO_SLOW
        }
    }

    /** Tokens per second of the decode phase: chunks after the first, over the time after the first. */
    fun decodeRate(chunks: Int, firstChunkAtMs: Long, endMs: Long): Double {
        val span = endMs - firstChunkAtMs
        return if (chunks > 1 && span > 0) (chunks - 1) * 1000.0 / span else 0.0
    }
}

/**
 * Loads a model with the GPU then, if that fails, the CPU, runs a short French and a short English
 * prompt, and measures: load time, time to first token, tokens per second, peak memory (sampled after
 * load and after each prompt) and the thermal status before and after. Memory figures are samples of
 * this process, so they include the app itself. Runs on [Dispatchers.Default], honours cancellation and
 * always closes the engine.
 */
class ModelBenchmark(
    private val factory: LlmEngineFactory,
    private val probe: DeviceProbe,
    private val cacheDir: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun run(model: CatalogueModel, modelFile: File, onStage: (String) -> Unit = {}): BenchmarkResult =
        withContext(Dispatchers.Default) {
            val thermalBefore = probe.thermalStatus
            var peakHeap = probe.nativeHeapBytes
            var peakPss = probe.processPssBytes
            fun sample() {
                peakHeap = maxOf(peakHeap, probe.nativeHeapBytes)
                peakPss = maxOf(peakPss, probe.processPssBytes)
            }

            var gpuFailure: String? = null
            var engine: LlmEngine? = null
            var backend: BenchmarkBackend? = null
            var loadMs = 0L
            for (candidate in BenchmarkBackend.entries) {
                ensureActive()
                onStage(candidate.name)
                val start = clock()
                try {
                    engine = factory.load(modelFile.path, candidate, cacheDir.path)
                    loadMs = clock() - start
                    backend = candidate
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    // Native failures can be Errors (UnsatisfiedLinkError), so Throwable on purpose.
                    if (candidate == BenchmarkBackend.GPU) gpuFailure = e.javaClass.simpleName
                    else return@withContext failed(model, gpuFailure, e.javaClass.simpleName, thermalBefore)
                }
            }
            val loaded = engine ?: return@withContext failed(model, gpuFailure, "NoBackend", thermalBefore)
            try {
                sample()
                val timings = mutableListOf<PromptTiming>()
                for ((language, prompt) in PROMPTS) {
                    ensureActive()
                    onStage(language)
                    val start = clock()
                    var first = 0L
                    var chunks = 0
                    loaded.generate(prompt, MAX_CHUNKS) { chunk ->
                        if (chunk.isNotEmpty()) {
                            if (chunks == 0) first = clock()
                            chunks++
                        }
                    }
                    val end = clock()
                    sample()
                    timings += PromptTiming(
                        language = language,
                        timeToFirstTokenMs = if (chunks > 0) first - start else end - start,
                        tokens = chunks,
                        decodeTokensPerSecond = BenchmarkMath.decodeRate(chunks, first, end),
                    )
                }
                BenchmarkResult(
                    modelId = model.id,
                    finishedAtEpochMs = clock(),
                    backend = backend,
                    gpuFailure = gpuFailure,
                    loadTimeMs = loadMs,
                    prompts = timings,
                    peakNativeHeapBytes = peakHeap,
                    peakPssBytes = peakPss,
                    thermalBefore = thermalBefore,
                    thermalAfter = probe.thermalStatus,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                failed(model, gpuFailure, e.javaClass.simpleName, thermalBefore)
            } finally {
                loaded.close()
            }
        }

    private fun failed(model: CatalogueModel, gpuFailure: String?, reason: String, thermalBefore: Int) = BenchmarkResult(
        modelId = model.id,
        finishedAtEpochMs = clock(),
        backend = null,
        gpuFailure = gpuFailure,
        thermalBefore = thermalBefore,
        thermalAfter = probe.thermalStatus,
        failure = reason,
    )

    companion object {
        const val MAX_CHUNKS = 96

        /** Fixed prompts so results compare across devices and models. */
        val PROMPTS: List<Pair<String, String>> = listOf(
            "fr" to "Résume en trois phrases l'idée suivante : une application qui transforme mes notes vocales en fiches claires, " +
                "classées par projet, que je peux relire le soir sans rien retaper.",
            "en" to "Summarize the following idea in three sentences: an app that turns my voice notes into clear cards, " +
                "sorted by project, that I can review in the evening without retyping anything.",
        )

        val PROMPT_CHARS: List<Int> = PROMPTS.map { it.second.length }
    }
}
