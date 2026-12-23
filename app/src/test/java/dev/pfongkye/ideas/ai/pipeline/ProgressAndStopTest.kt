package dev.pfongkye.ideas.ai.pipeline

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.CaptureContent
import dev.pfongkye.ideas.ai.IdeaDraft
import dev.pfongkye.ideas.ai.ImageContent
import dev.pfongkye.ideas.ai.ImageReader
import dev.pfongkye.ideas.ai.ProviderRegistry
import dev.pfongkye.ideas.ai.SpeechToText
import dev.pfongkye.ideas.ai.Structurer
import dev.pfongkye.ideas.ai.Transcript
import dev.pfongkye.ideas.ai.ondevice.OnDeviceEngine
import dev.pfongkye.ideas.ai.ondevice.onDeviceRuntime
import dev.pfongkye.ideas.data.CaptureStatus
import dev.pfongkye.ideas.data.ExtractionKind
import dev.pfongkye.ideas.data.MediaKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

private val DRAFT = IdeaDraft("Title", "Sum", "Body", listOf("a"), listOf("q?"), "structure.v1")

private class MemoryStore(val media: List<StoredMedia>) : PipelineStore {
    val extractions = mutableListOf<StoredExtraction>()
    var card: IdeaDraft? = null
    val statuses = mutableListOf<CaptureStatus>()

    override suspend fun media(captureId: String) = media
    override suspend fun extractions(captureId: String) = extractions.toList()
    override suspend fun saveTranscript(captureId: String, mediaId: String, transcript: Transcript, language: String?) {
        extractions += StoredExtraction(mediaId, ExtractionKind.TRANSCRIPT, transcript.text, language)
    }
    override suspend fun saveImageContent(captureId: String, mediaId: String, content: ImageContent, language: String?) {
        extractions += StoredExtraction(mediaId, ExtractionKind.OCR, content.text, language)
    }
    override suspend fun hasCard(captureId: String) = card != null
    override suspend fun createCard(captureId: String, draft: IdeaDraft): Boolean {
        card = draft
        return true
    }
    override suspend fun refreshCard(captureId: String, draft: IdeaDraft) = false
    override suspend fun setStatus(captureId: String, status: CaptureStatus, error: String?) {
        statuses += status
    }
}

private class ScriptedProviders(
    val stt: suspend () -> Transcript = { Transcript("hello world idea", "p", "m") },
    val structure: suspend () -> IdeaDraft = { DRAFT },
) : ProviderRegistry {
    override fun speechToText() = object : SpeechToText {
        override suspend fun transcribe(audio: File, lang: String?) = stt()
    }

    override fun structurer() = object : Structurer {
        override suspend fun structure(input: CaptureContent) = structure()
        override suspend fun structureRetry(input: CaptureContent) = structure()
    }

    override fun formFiller(): dev.pfongkye.ideas.ai.FormFiller = error("not used")
    override fun embeddingClient(): dev.pfongkye.ideas.ai.EmbeddingClient = error("not used")
    override fun answerer(): dev.pfongkye.ideas.ai.Answerer = error("not used")

    override fun imageReader() = object : ImageReader {
        override suspend fun read(file: File, mimeType: String, lang: String?) = ImageContent("text", null, "p", "m")
    }
}

class ProcessingProgressTest {
    @Test
    fun setReplacesAndClearRemovesOnlyThatCapture() {
        val progress = ProcessingProgress()
        progress.set("a", Progress(ProgressStep.Diagram, Where.DEVICE))
        progress.set("b", Progress(ProgressStep.CreatingCard, Where.CLOUD))
        progress.set("a", Progress(ProgressStep.ReadingPage(2, 6), Where.DEVICE))
        assertEquals(ProgressStep.ReadingPage(2, 6), progress.steps.value["a"]?.step)
        progress.clear("a")
        assertNull(progress.steps.value["a"])
        assertEquals(Where.CLOUD, progress.steps.value["b"]?.where)
        progress.clear("missing")
        assertEquals(setOf("b"), progress.steps.value.keys)
    }

    @Test
    fun aRunClearsOnlyItsOwnEntry() {
        val progress = ProcessingProgress()
        val a = Any()
        val b = Any()
        progress.set("c", Progress(ProgressStep.Diagram, Where.DEVICE), a)
        // Retry started run b and it reported before run a unwound.
        progress.set("c", Progress(ProgressStep.CreatingCard, Where.DEVICE), b)
        progress.clear("c", a)
        assertEquals(ProgressStep.CreatingCard, progress.steps.value["c"]?.step)
        progress.clear("c", b)
        assertNull(progress.steps.value["c"])
    }

    @Test
    fun reportingOutsideARunDoesNothing() = runTest {
        reportProgress(ProgressStep.Diagram)
    }
}

class ProgressAndStopTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val progress = ProcessingProgress()

    private fun audio() = tmp.newFile("audio.m4a").apply { writeBytes(byteArrayOf(9)) }

    private fun store(file: File) = MemoryStore(listOf(StoredMedia("a1", MediaKind.AUDIO, file, "audio/mp4")))

    private fun pipeline(store: PipelineStore, providers: ProviderRegistry, onDevice: Boolean = false) =
        ProcessingPipeline(store, providers, { null }, progress) { onDevice }

    @Test
    fun stepsAreReportedWhileRunningWithWhereAndClearedOnDone() = runTest {
        val seen = mutableListOf<Progress?>()
        val providers = ScriptedProviders(
            stt = { seen += progress.steps.value["c1"]; Transcript("hello world idea", "p", "m") },
            structure = { seen += progress.steps.value["c1"]; DRAFT },
        )
        val outcome = pipeline(store(audio()), providers, onDevice = false).run("c1")
        assertEquals(PipelineOutcome.Done, outcome)
        assertEquals(
            listOf(Progress(ProgressStep.Transcribing(), Where.CLOUD), Progress(ProgressStep.CreatingCard, Where.CLOUD)),
            seen,
        )
        assertTrue(progress.steps.value.isEmpty())
    }

    @Test
    fun whereIsDeviceWhenTheStepRunsOnThePhone() = runTest {
        var seen: Progress? = null
        val providers = ScriptedProviders(structure = { seen = progress.steps.value["c1"]; DRAFT })
        pipeline(store(audio()), providers, onDevice = true).run("c1")
        assertEquals(Progress(ProgressStep.CreatingCard, Where.DEVICE), seen)
    }

    @Test
    fun progressIsClearedOnFailureAndWhenWaiting() = runTest {
        val failing = ScriptedProviders(structure = { throw AiException.EmptyContent() })
        val file = audio()
        assertTrue(pipeline(store(file), failing).run("c1") is PipelineOutcome.Failed)
        assertTrue(progress.steps.value.isEmpty())
        val blocked = ScriptedProviders(structure = { throw AiException.ModelNotInstalled(Capability.STRUCTURING) })
        assertEquals(PipelineOutcome.Waiting, pipeline(store(file), blocked).run("c1"))
        assertTrue(progress.steps.value.isEmpty())
    }

    @Test
    fun stoppingMidRunWritesNoCardKeepsFilesAndClearsProgress() = runTest {
        val file = audio()
        val store = store(file)
        val started = CompletableDeferred<Unit>()
        val providers = ScriptedProviders(structure = {
            started.complete(Unit)
            CompletableDeferred<IdeaDraft>().await()
        })
        val job = launch { pipeline(store, providers).run("c1") }
        runCurrent()
        assertTrue(started.isCompleted)
        assertEquals(ProgressStep.CreatingCard, progress.steps.value["c1"]?.step)
        job.cancel()
        runCurrent()
        assertTrue(job.isCancelled)
        assertNull(store.card)
        // The pipeline leaves the status to the stop action: it never reports DONE or FAILED for a cancelled run.
        assertEquals(listOf(CaptureStatus.PROCESSING), store.statuses)
        assertTrue(file.exists())
        assertEquals(1, file.length())
        assertTrue(progress.steps.value.isEmpty())
        // What was saved before the stop is kept, so Retry resumes at structuring.
        assertEquals("hello world idea", store.extractions.single { it.kind == ExtractionKind.TRANSCRIPT }.text)
        val again = pipeline(store, ScriptedProviders()).run("c1")
        assertEquals(PipelineOutcome.Done, again)
        assertEquals(DRAFT, store.card)
    }

    @Test
    fun theRuntimeKeepsTheEngineWhileAJobHoldsItAndReleasesItAfterACancel() = runTest {
        var closed = 0
        val runtime = onDeviceRuntime { _, _ ->
            object : OnDeviceEngine {
                override suspend fun transcribe(wav: ByteArray, prompt: String) = ""
                override suspend fun generate(prompt: String) = ""
                override suspend fun readImage(image: ByteArray, prompt: String) = ""
                override fun close() { closed++ }
            }
        }
        val model = tmp.newFile("m.bin")
        val inside = CompletableDeferred<Unit>()
        val job = launch { runtime.withEngine(model) { inside.complete(Unit); CompletableDeferred<Unit>().await() } }
        // The engine loads on a real thread, so wait for it instead of stepping the test scheduler.
        inside.await()
        // While the job runs the lock is held and release() leaves the engine alone.
        runtime.release()
        assertEquals(0, closed)
        job.cancel()
        job.join()
        // The runtime only. That the worker calls release() in its finally block is not tested here.
        runtime.release()
        assertEquals(1, closed)
        assertFalse(job.isActive)
    }
}

class StopThenRetryProgressTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun aStoppedRunThatUnwindsLateDoesNotEraseTheStepOfTheRetry() = runTest {
        val progress = ProcessingProgress()
        val file = tmp.newFile("audio.m4a").apply { writeBytes(byteArrayOf(9)) }
        val media = listOf(StoredMedia("a1", MediaKind.AUDIO, file, "audio/mp4"))
        val release = CompletableDeferred<Unit>()
        val retryInside = CompletableDeferred<Unit>()
        val stuck = ScriptedProviders(structure = {
            try {
                CompletableDeferred<IdeaDraft>().await()
            } finally {
                // The first run unwinds slowly, after the retry has started.
                withContext(NonCancellable) { release.await() }
            }
        })
        val first = launch { ProcessingPipeline(MemoryStore(media), stuck, { null }, progress).run("c1") }
        runCurrent()
        first.cancel()
        runCurrent()
        val second = launch {
            ProcessingPipeline(MemoryStore(media), ScriptedProviders(structure = { retryInside.await(); DRAFT }), { null }, progress).run("c1")
        }
        runCurrent()
        release.complete(Unit)
        runCurrent()
        assertEquals(ProgressStep.CreatingCard, progress.steps.value["c1"]?.step)
        retryInside.complete(Unit)
        runCurrent()
        assertTrue(second.isCompleted)
        assertTrue(progress.steps.value.isEmpty())
    }

    @Test
    fun aStoppedRunThatFailsLateWritesNoStatusAndAsksForNoRetry() = runTest {
        val file = tmp.newFile("audio2.m4a").apply { writeBytes(byteArrayOf(9)) }
        val media = listOf(StoredMedia("a1", MediaKind.AUDIO, file, "audio/mp4"))
        val release = CompletableDeferred<Unit>()
        val failing = ScriptedProviders(structure = {
            try {
                CompletableDeferred<IdeaDraft>().await()
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                // The native call ends with its own error, not with a cancellation.
                withContext(NonCancellable) { release.await() }
                throw AiException.Unexpected(RuntimeException("native failure"))
            }
        })
        val store = MemoryStore(media)
        var outcome: PipelineOutcome? = null
        val first = launch { outcome = ProcessingPipeline(store, failing, { null }).run("c1") }
        runCurrent()
        first.cancel()
        runCurrent()
        // Retry has started by now and owns the status.
        store.statuses.clear()
        release.complete(Unit)
        runCurrent()
        assertTrue(first.isCancelled)
        assertNull(outcome)
        assertTrue(store.statuses.isEmpty())
    }
}
