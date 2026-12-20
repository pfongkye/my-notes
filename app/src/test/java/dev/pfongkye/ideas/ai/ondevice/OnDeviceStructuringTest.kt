package dev.pfongkye.ideas.ai.ondevice

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.CaptureContent
import dev.pfongkye.ideas.ai.DRAFT_JSON
import dev.pfongkye.ideas.ai.IdeaDraft
import dev.pfongkye.ideas.ai.ImageContent
import dev.pfongkye.ideas.ai.ImageReader
import dev.pfongkye.ideas.ai.ON_DEVICE_PROVIDER
import dev.pfongkye.ideas.ai.Prompt
import dev.pfongkye.ideas.ai.PromptLoader
import dev.pfongkye.ideas.ai.ProviderRegistry
import dev.pfongkye.ideas.ai.SpeechToText
import dev.pfongkye.ideas.ai.Structurer
import dev.pfongkye.ideas.ai.Transcript
import dev.pfongkye.ideas.ai.pipeline.PipelineOutcome
import dev.pfongkye.ideas.ai.pipeline.PipelineStore
import dev.pfongkye.ideas.ai.pipeline.ProcessingPipeline
import dev.pfongkye.ideas.ai.pipeline.StoredExtraction
import dev.pfongkye.ideas.ai.pipeline.StoredMedia
import dev.pfongkye.ideas.data.CaptureStatus
import dev.pfongkye.ideas.data.ExtractionKind
import dev.pfongkye.ideas.data.MediaKind
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/** Structuring and image reading with fake engines: LiteRT-LM does not load under Robolectric. */
class OnDeviceStructuringTest {
    private val model = testModel(id = "gemma-4-e2b-it").copy(supportsAudio = true)
    private val catalogue = ModelCatalogue(listOf(model))

    private class Prompts : PromptLoader {
        override fun load(name: String) = Prompt(name, "PROMPT $name lang={{language}}\nINPUT:\n{{input}}")
    }

    /** Replies in order. Records what it was sent and when it was closed. */
    private class FakeEngine(val replies: ArrayDeque<String>, val log: Log) : OnDeviceEngine {
        override suspend fun transcribe(wav: ByteArray, prompt: String): String = take("transcribe")

        override suspend fun generate(prompt: String): String {
            log.prompts += prompt
            return take("generate")
        }

        override suspend fun readImage(image: ByteArray, prompt: String): String {
            log.images += image
            log.prompts += prompt
            return take("readImage")
        }

        private fun take(call: String): String {
            log.calls += call
            val reply = replies.removeFirstOrNull() ?: error("no reply left for $call")
            if (reply.startsWith("THROW:")) throw IllegalStateException(reply)
            return reply
        }

        override fun close() {
            log.closes++
        }
    }

    private class Log {
        var loads = 0
        var closes = 0
        val calls = mutableListOf<String>()
        val prompts = mutableListOf<String>()
        val images = mutableListOf<ByteArray>()
    }

    private class Env(
        val log: Log,
        val runtime: OnDeviceRuntime,
        val store: ModelStore,
        val structurer: OnDeviceStructurer,
        val reader: OnDeviceImageReader,
        val prepared: MutableList<Pair<String, String>>,
    )

    private fun env(
        replies: List<String>,
        installed: Boolean = true,
        available: Long = 16L * dev.pfongkye.ideas.ai.ondevice.DeviceInfo.GIB,
        pages: Int = 1,
        totalPages: Int = pages,
    ): Env {
        val store = ModelStore(tempDir())
        if (installed) {
            store.modelDir(model).mkdirs()
            store.installedFile(model).writeBytes(ByteArray(10))
        }
        val log = Log()
        val queue = ArrayDeque(replies)
        val runtime = onDeviceRuntime(FakeDeviceProbe(availableRamBytes = available)) { _, _ ->
            log.loads++
            FakeEngine(queue, log)
        }
        val prepared = mutableListOf<Pair<String, String>>()
        val preparer = ImagePreparer { file, mime ->
            prepared += file.name to mime
            PreparedImages(List(pages) { byteArrayOf(it.toByte()) }, PagePlan(pages, totalPages))
        }
        return Env(
            log, runtime, store,
            OnDeviceStructurer(catalogue, store, runtime, Prompts()),
            OnDeviceImageReader(catalogue, store, runtime, Prompts(), preparer),
            prepared,
        )
    }

    // Structurer

    @Test
    fun structurerBuildsOneCardFromTheModelReply() = runTest {
        val e = env(listOf("Here is the card:\n```json\n$DRAFT_JSON\n```"))
        val draft = e.structurer.structure(CaptureContent("une idée de banc", "fr"))
        assertEquals("Solar bench", draft.title)
        assertEquals(listOf("solar", "urban"), draft.tags)
        assertEquals("structure-ondevice.v1", draft.promptVersion)
        val prompt = e.log.prompts.single()
        assertTrue(prompt.contains("lang=fr"))
        assertTrue(prompt.endsWith("INPUT:\nune idée de banc"))
    }

    @Test
    fun structurerSendsEverySectionAndKeepsPlaceholdersInTheInputAsText() = runTest {
        val e = env(listOf(DRAFT_JSON))
        e.structurer.structure(CaptureContent("voice {{language}}", null, listOf("page text"), listOf("flowchart TD\n A-->B")))
        val prompt = e.log.prompts.single()
        assertTrue(prompt.contains("lang=auto"))
        assertTrue(prompt.contains("## Voice transcript\nvoice {{language}}"))
        assertTrue(prompt.contains("## Text from image or document 1\npage text"))
        assertTrue(prompt.contains("```mermaid\nflowchart TD\n A-->B\n```"))
    }

    @Test
    fun structurerThrowsInvalidOutputOnBadJson() = runTest {
        val e = env(listOf("I think the idea is great."))
        try {
            e.structurer.structure(CaptureContent("x", null))
            fail("expected InvalidOutput")
        } catch (_: AiException.InvalidOutput) {
        }
    }

    @Test
    fun structurerNeedsAnInstalledModelAndNeverLoadsWithoutOne() = runTest {
        val e = env(emptyList(), installed = false)
        try {
            e.structurer.structure(CaptureContent("x", null))
            fail("expected ModelNotInstalled")
        } catch (ex: AiException.ModelNotInstalled) {
            assertEquals(Capability.STRUCTURING, ex.capability)
        }
        assertEquals(0, e.log.loads)
    }

    @Test
    fun structurerRefusesInputBeyondTheContextWithoutLoading() = runTest {
        val e = env(emptyList())
        try {
            e.structurer.structure(CaptureContent("x".repeat(OnDeviceStructurer.MAX_INPUT_CHARS + 1), null))
            fail("expected OnDeviceInputTooLong")
        } catch (_: AiException.OnDeviceInputTooLong) {
        }
        assertEquals(0, e.log.loads)
    }

    @Test
    fun lowMemoryIsRetryableAndEngineErrorsBecomeAiExceptions() = runTest {
        try {
            env(emptyList(), available = 100).structurer.structure(CaptureContent("x", null))
            fail("expected OnDeviceLowMemory")
        } catch (e: AiException.OnDeviceLowMemory) {
            assertTrue(e.retryable)
        }
        try {
            env(listOf("THROW:boom")).structurer.structure(CaptureContent("x", null))
            fail("expected Unexpected")
        } catch (_: AiException.Unexpected) {
        }
    }

    // Image reader

    @Test
    fun readerReadsOneImage() = runTest {
        val e = env(listOf("""{"text":"Hello board","mermaid":"flowchart TD\n  A --> B"}"""))
        val result = e.reader.read(File("board.png"), "image/png", "en")
        assertEquals(ImageContent("Hello board", "flowchart TD\n  A --> B", ON_DEVICE_PROVIDER, model.id), result)
        assertEquals(listOf("board.png" to "image/png"), e.prepared)
        assertTrue(e.log.prompts.single().contains("lang=en"))
    }

    @Test
    fun readerReadsEachPdfPageAndNotesSkippedPages() = runTest {
        val e = env(
            listOf("""{"text":"page one","mermaid":null}""", """{"text":"page two","mermaid":"mindmap\n  root"}"""),
            pages = 2,
            totalPages = 9,
        )
        val result = e.reader.read(File("doc.pdf"), "application/pdf", null)
        assertEquals(2, e.log.images.size)
        assertEquals(
            "page one\n\npage two\n\n[Pages 3 to 9 of 9 were not read: the on-device reader reads the first 2 pages only.]",
            result.text,
        )
        assertEquals("mindmap\n  root", result.mermaid)
    }

    @Test
    fun readerDoesNotAddANoteWhenAllPagesWereRead() = runTest {
        val e = env(listOf("""{"text":"only","mermaid":null}"""))
        assertEquals("only", e.reader.read(File("a.png"), "image/png", null).text)
    }

    @Test
    fun readerThrowsInvalidOutputOnBadJsonAndNotInstalledWithoutAModel() = runTest {
        try {
            env(listOf("not json")).reader.read(File("a.png"), "image/png", null)
            fail("expected InvalidOutput")
        } catch (_: AiException.InvalidOutput) {
        }
        val none = env(emptyList(), installed = false)
        try {
            none.reader.read(File("a.png"), "image/png", null)
            fail("expected ModelNotInstalled")
        } catch (ex: AiException.ModelNotInstalled) {
            assertEquals(Capability.IMAGE_READING, ex.capability)
        }
        assertTrue(none.prepared.isEmpty())
        assertEquals(0, none.log.loads)
    }

    @Test
    fun unreadableFilesAreReportedByThePreparer() = runTest {
        val e = env(emptyList())
        val failing = OnDeviceImageReader(catalogue, e.store, e.runtime, Prompts()) { _, mime -> throw AiException.UnsupportedFile(mime) }
        try {
            failing.read(File("a.bin"), "image/x-weird", null)
            fail("expected UnsupportedFile")
        } catch (_: AiException.UnsupportedFile) {
        }
        assertEquals(0, e.log.loads)
    }

    // One engine for a whole capture

    @Test
    fun oneEngineServesReadingAndStructuringAndIsReleasedAtTheEnd() = runTest {
        val e = env(listOf("""{"text":"notes","mermaid":null}""", DRAFT_JSON, DRAFT_JSON))
        e.reader.read(File("a.png"), "image/png", null)
        e.structurer.structure(CaptureContent("", null, listOf("notes")))
        assertEquals(1, e.log.loads)
        assertEquals(0, e.log.closes)
        e.runtime.release()
        assertEquals(1, e.log.closes)
        e.structurer.structure(CaptureContent("again", null))
        assertEquals(2, e.log.loads)
    }

    @Test
    fun theModelForOtherStepsIsTheOneUsedForSpeech() {
        val plain = testModel(id = "plain")
        val audio = testModel(id = "audio").copy(supportsAudio = true)
        val cat = ModelCatalogue(listOf(plain, audio))
        assertEquals("audio", OnDeviceModelPolicy.pickModel(cat) { true }?.id)
        assertEquals("audio", OnDeviceSpeechPolicy.pickModel(cat) { true }?.id)
        assertEquals("plain", OnDeviceModelPolicy.pickModel(cat) { it.id == "plain" }?.id)
        assertNull(OnDeviceModelPolicy.pickModel(cat) { false })
    }

    // Retry once, then fail, through the real pipeline

    private class Store(val media: List<StoredMedia>) : PipelineStore {
        val extractions = mutableListOf<StoredExtraction>()
        var card: IdeaDraft? = null
        var status: CaptureStatus? = null
        var error: String? = null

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
            this.status = status
            this.error = error
        }
    }

    private fun pipelineFor(e: Env, store: PipelineStore) = ProcessingPipeline(
        store,
        object : ProviderRegistry {
            override fun speechToText() = object : SpeechToText {
                override suspend fun transcribe(audio: File, lang: String?): Transcript = error("not used")
            }

            override fun structurer(): Structurer = e.structurer
            override fun imageReader(): ImageReader = e.reader
        },
        { "fr" },
    )

    private fun imageMedia() = listOf(StoredMedia("i1", MediaKind.IMAGE, File.createTempFile("img", ".png"), "image/png"))

    @Test
    fun pipelineRetriesInvalidStructuringOnceAndThenSucceeds() = runTest {
        val e = env(listOf("""{"text":"idée","mermaid":null}""", "oops", DRAFT_JSON))
        val store = Store(imageMedia())
        assertEquals(PipelineOutcome.Done, pipelineFor(e, store).run("c1"))
        assertEquals(listOf("readImage", "generate", "generate"), e.log.calls)
        assertEquals(1, e.log.loads)
        assertNotNull(store.card)
        assertEquals(CaptureStatus.DONE, store.status)
    }

    @Test
    fun pipelineFailsAfterOneRetryOfInvalidStructuring() = runTest {
        val e = env(listOf("""{"text":"idée","mermaid":null}""", "oops", "still not json", DRAFT_JSON))
        val store = Store(imageMedia())
        assertTrue(pipelineFor(e, store).run("c1") is PipelineOutcome.Failed)
        assertEquals(listOf("readImage", "generate", "generate"), e.log.calls)
        assertNull(store.card)
        assertEquals(CaptureStatus.FAILED, store.status)
    }

    @Test
    fun pipelineRetriesInvalidImageReadingOnceThenFails() = runTest {
        val e = env(listOf("nope", "nope again", DRAFT_JSON))
        val store = Store(imageMedia())
        assertTrue(pipelineFor(e, store).run("c1") is PipelineOutcome.Failed)
        assertEquals(listOf("readImage", "readImage"), e.log.calls)
        assertFalse(store.extractions.any { it.kind == ExtractionKind.OCR })
    }

    @Test
    fun pipelineWaitsWhenNoModelIsInstalledAndNeverUsesTheCloud() = runTest {
        val e = env(emptyList(), installed = false)
        val store = Store(imageMedia())
        assertEquals(PipelineOutcome.Waiting, pipelineFor(e, store).run("c1"))
        assertEquals(CaptureStatus.QUEUED, store.status)
        assertEquals(0, e.log.loads)
    }

    @Test
    fun sharedTextSkipsImageReading() = runTest {
        val e = env(listOf(DRAFT_JSON))
        val text = File.createTempFile("share", ".txt").apply { writeText("a shared note") }
        val store = Store(listOf(StoredMedia("t1", MediaKind.TEXT, text, "text/plain")))
        assertEquals(PipelineOutcome.Done, pipelineFor(e, store).run("c1"))
        assertEquals(listOf("generate"), e.log.calls)
        assertTrue(e.prepared.isEmpty())
    }
}
