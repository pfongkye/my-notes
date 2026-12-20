package dev.pfongkye.ideas.ai.ondevice

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.ON_DEVICE_PROVIDER
import dev.pfongkye.ideas.ai.PromptLoader
import dev.pfongkye.ideas.ai.PromptNames
import dev.pfongkye.ideas.ai.SpeechToText
import dev.pfongkye.ideas.ai.Transcript
import dev.pfongkye.ideas.data.LanguageChoice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** A loaded audio-capable model. Closing it releases the native memory. */
interface SpeechEngine : AutoCloseable {
    /** Transcribes one short clip given as a WAV file in memory. Returns the raw model reply. */
    suspend fun transcribe(wav: ByteArray, prompt: String): String
}

/** The seam to LiteRT-LM for transcription, like [LlmEngineFactory] for the benchmark. Tests use a fake. */
fun interface SpeechEngineFactory {
    /** Loads the model with audio input. Blocking and slow (seconds). */
    fun load(modelPath: String, cacheDir: String): SpeechEngine
}

/** Pure choices for on-device transcription. */
object OnDeviceSpeechPolicy {
    /**
     * Memory kept free on top of the model file when loading. Not measured: it needs a device,
     * so a failed check is a retryable error, never a cloud fallback.
     */
    const val LOAD_HEADROOM_BYTES = 256L * 1024 * 1024

    fun hasMemoryToLoad(availableRamBytes: Long, modelFileBytes: Long): Boolean =
        availableRamBytes >= modelFileBytes + LOAD_HEADROOM_BYTES

    /** The first catalogue model that takes audio and is installed. The catalogue order is the preference order. */
    fun pickModel(catalogue: ModelCatalogue, isInstalled: (CatalogueModel) -> Boolean): CatalogueModel? =
        catalogue.models.firstOrNull { it.supportsAudio && it.runtime == ModelRuntime.LITERT_LM && isInstalled(it) }

    /** Installed models that can transcribe, in catalogue order. These are the choices of the test screen. */
    fun installedAudioModels(catalogue: ModelCatalogue, isInstalled: (CatalogueModel) -> Boolean): List<CatalogueModel> =
        catalogue.models.filter { it.supportsAudio && it.runtime == ModelRuntime.LITERT_LM && isInstalled(it) }

    /** The language named in the prompt: "auto" lets the model detect it. */
    fun promptLanguage(tag: String?): String = when (LanguageChoice.fromTag(tag)) {
        LanguageChoice.AUTO -> "auto"
        LanguageChoice.EN -> "English (en)"
        LanguageChoice.FR -> "French (fr)"
    }

    /** Models sometimes wrap the reply in quotes or a marker line despite the prompt. */
    fun cleanReply(reply: String): String = reply.lines()
        .filterNot { NO_SPEECH_MARKER.matches(it.trim()) }
        .joinToString("\n")
        .trim().removeSurrounding("\"").removeSurrounding("“", "”").trim()

    /** A whole line such as "[no speech]" or "(silence)". */
    private val NO_SPEECH_MARKER = Regex("""[\[(<*_]+\s*(no speech|silence|inaudible|no audio|empty)[^\])>*_]*[\])>*_]+\.?""", RegexOption.IGNORE_CASE)
}

/**
 * Owns the one loaded speech engine and the lock that keeps a benchmark and a transcription from
 * running together (two copies of a multi-GB model would not fit). The engine stays loaded between
 * captures and is closed by [release] when the queue is empty.
 */
class OnDeviceSpeechRuntime(
    private val factory: SpeechEngineFactory,
    private val cacheDir: File,
    private val probe: DeviceProbe,
) {
    private val mutex = Mutex()
    private var engine: SpeechEngine? = null
    private var loadedPath: String? = null

    /** Runs [block] with the engine for [modelFile], loading it first when needed. Waits for other users of the lock. */
    suspend fun <T> withEngine(modelFile: File, block: suspend (SpeechEngine) -> T): T = mutex.withLock {
        block(loaded(modelFile))
    }

    /** Like [withEngine] but returns null at once when a benchmark or another transcription holds the lock. */
    suspend fun <T> tryWithEngine(modelFile: File, block: suspend (SpeechEngine) -> T): T? {
        if (!mutex.tryLock()) return null
        try {
            return block(loaded(modelFile))
        } finally {
            mutex.unlock()
        }
    }

    /**
     * Takes the lock for a benchmark and frees the speech engine's memory. Returns false when a
     * transcription holds the lock. Pair with [unlockForBenchmark].
     */
    fun tryLockForBenchmark(): Boolean {
        if (!mutex.tryLock()) return false
        closeEngine()
        return true
    }

    fun unlockForBenchmark() = mutex.unlock()

    /** Closes the engine unless a transcription or benchmark is using it. That user releases it later. */
    fun release() {
        if (!mutex.tryLock()) return
        try {
            closeEngine()
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun loaded(modelFile: File): SpeechEngine {
        engine?.let { if (loadedPath == modelFile.path) return it }
        closeEngine()
        if (!OnDeviceSpeechPolicy.hasMemoryToLoad(probe.availableRamBytes, modelFile.length())) {
            throw AiException.OnDeviceLowMemory()
        }
        val fresh = withContext(Dispatchers.Default) { factory.load(modelFile.path, cacheDir.path) }
        engine = fresh
        loadedPath = modelFile.path
        return fresh
    }

    private fun closeEngine() {
        val old = engine ?: return
        engine = null
        loadedPath = null
        try {
            old.close()
        } catch (_: Exception) {
        }
    }
}

/**
 * What one clip contributed. [startMs] and [endMs] locate the clip in the recording (consecutive clips
 * overlap by about a second). [text] is the cleaned reply before the join. [droppedWords] repeated words
 * were removed from its start when joining, and [joinOffset] is where its first kept word starts in the
 * final text (null when it added nothing).
 */
data class ChunkTranscript(
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val droppedWords: Int,
    val joinOffset: Int?,
)

/** A transcript with the length of the audio it came from, for the real-time factor of the test screen. */
class MeasuredTranscript(
    val transcript: Transcript,
    val audioSeconds: Double,
    /** One entry per clip sent to the model. Silent clips are not sent and not listed. */
    val chunks: List<ChunkTranscript> = emptyList(),
)

/**
 * Speech-to-text with an installed Gemma model through LiteRT-LM. The recording is decoded to 16 kHz
 * mono, cut into clips below the model's audio limit, each clip is transcribed, and the texts are
 * joined. Nothing leaves the device and there is no fallback to a cloud provider: when no model is
 * installed it throws [AiException.ModelNotInstalled].
 */
class OnDeviceSpeechToText(
    private val catalogue: ModelCatalogue,
    private val store: ModelStore,
    private val runtime: OnDeviceSpeechRuntime,
    private val decoder: AudioDecoder,
    private val prompts: PromptLoader,
) : SpeechToText {
    override suspend fun transcribe(audio: File, lang: String?): Transcript = transcribeMeasured(audio, lang).transcript

    /**
     * Transcribes and reports progress as (clips done, clips total) once before the first clip and after each one.
     * With [modelId] that model is used, and [AiException.ModelNotInstalled] is thrown when it is unknown,
     * cannot take audio or is not installed. Otherwise the first installed model is used.
     * With [exclusive] it throws [AiException.OnDeviceBusy] instead of waiting when the model is in use.
     */
    suspend fun transcribeMeasured(
        audio: File,
        lang: String?,
        exclusive: Boolean = false,
        modelId: String? = null,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): MeasuredTranscript {
        val model = (
            if (modelId == null) OnDeviceSpeechPolicy.pickModel(catalogue, store::isInstalled)
            else OnDeviceSpeechPolicy.installedAudioModels(catalogue, store::isInstalled).firstOrNull { it.id == modelId }
            )
            ?: throw AiException.ModelNotInstalled(Capability.SPEECH_TO_TEXT)
        val prompt = prompts.load(PromptNames.TRANSCRIBE_ON_DEVICE)
            .render(mapOf("language" to OnDeviceSpeechPolicy.promptLanguage(lang)))
        val pcm = withContext(Dispatchers.IO) { decoder.decode(audio) }
        val chunks = AudioChunker.plan(pcm.samples, pcm.sampleRate)
            .filterNot { AudioChunker.isSilent(pcm.samples, it) }
        if (chunks.isEmpty()) return MeasuredTranscript(Transcript("", ON_DEVICE_PROVIDER, model.id), pcm.durationSeconds)
        onProgress(0, chunks.size)
        val run: suspend (SpeechEngine) -> List<String> = { engine ->
            chunks.mapIndexed { index, chunk ->
                currentCoroutineContext().ensureActive()
                val wav = Wav.encode(pcm.samples, chunk.start, chunk.end, pcm.sampleRate)
                val text = try {
                    OnDeviceSpeechPolicy.cleanReply(engine.transcribe(wav, prompt))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: AiException) {
                    throw e
                } catch (e: Exception) {
                    throw AiException.Unexpected(e)
                }
                onProgress(index + 1, chunks.size)
                text
            }
        }
        val file = store.installedFile(model)
        val texts = if (exclusive) runtime.tryWithEngine(file, run) ?: throw AiException.OnDeviceBusy() else runtime.withEngine(file, run)
        val joined = TranscriptMerge.joinDetailed(texts)
        val details = chunks.mapIndexed { i, chunk ->
            ChunkTranscript(
                index = i,
                startMs = chunk.start * 1000L / pcm.sampleRate,
                endMs = chunk.end * 1000L / pcm.sampleRate,
                text = texts[i],
                droppedWords = joined.parts[i].droppedWords,
                joinOffset = joined.parts[i].offset,
            )
        }
        return MeasuredTranscript(Transcript(joined.text, ON_DEVICE_PROVIDER, model.id), pcm.durationSeconds, details)
    }
}
