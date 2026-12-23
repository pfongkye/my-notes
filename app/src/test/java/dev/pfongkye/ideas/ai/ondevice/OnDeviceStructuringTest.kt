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
import dev.pfongkye.ideas.ai.PromptNames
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
import dev.pfongkye.ideas.draw.StrokeRecordCodec
import dev.pfongkye.ideas.draw.TextBox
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
        override fun load(name: String) = Prompt(
            name,
            when (name) {
                PromptNames.READ_DIAGRAM_ON_DEVICE -> "PROMPT $name\nLABELS:\n{{labels}}\nFEEDBACK:{{feedback}}"
                PromptNames.READ_DIAGRAM_RETRY_ON_DEVICE -> "RETRY error={{error}} previous={{previous}}"
                else -> "PROMPT $name lang={{language}}\nINPUT:\n{{input}}"
            },
        )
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
            if (reply == "BUSY") throw AiException.OnDeviceBusy()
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
        val notes: MutableList<String>,
    )

    private fun env(
        replies: List<String>,
        installed: Boolean = true,
        available: Long = 16L * dev.pfongkye.ideas.ai.ondevice.DeviceInfo.GIB,
        lowMemory: Boolean = false,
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
        val runtime = onDeviceRuntime(FakeDeviceProbe(availableRamBytes = available, lowMemory = lowMemory)) { _, _ ->
            log.loads++
            FakeEngine(queue, log)
        }
        val prepared = mutableListOf<Pair<String, String>>()
        val notes = mutableListOf<String>()
        val preparer = ImagePreparer { file, mime, _ ->
            prepared += file.name to mime
            PreparedImages(List(pages) { byteArrayOf(it.toByte()) }, PagePlan(pages, totalPages))
        }
        return Env(
            log, runtime, store,
            OnDeviceStructurer(catalogue, store, runtime, Prompts()),
            OnDeviceImageReader(catalogue, store, runtime, Prompts(), preparer = preparer, diagnostics = { notes += it }),
            prepared,
            notes,
        )
    }

    // Structurer

    @Test
    fun structurerBuildsOneCardFromTheModelReply() = runTest {
        val e = env(listOf("Here is the card:\n```json\n$DRAFT_JSON\n```"))
        val draft = e.structurer.structure(CaptureContent("une idée de banc", "fr"))
        assertEquals("Solar bench", draft.title)
        assertEquals(listOf("solar", "urban"), draft.tags)
        assertEquals("structure-ondevice.v2", draft.promptVersion)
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
            e.structurer.structure(CaptureContent("x".repeat(TokenBudget.HARD_MAX_CHARS + 1), null))
            fail("expected OnDeviceInputTooLong")
        } catch (_: AiException.OnDeviceInputTooLong) {
        }
        assertEquals(0, e.log.loads)
    }

    @Test
    fun lowMemoryIsRetryableAndEngineErrorsBecomeAiExceptions() = runTest {
        try {
            env(emptyList(), lowMemory = true).structurer.structure(CaptureContent("x", null))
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

    // Image reader: pass A reads text, pass B asks for Mermaid

    private val flow = "flowchart LR\n  A[Request] --> B[Gateway]\n  B --> C[Provider]"

    @Test
    fun readerReadsTextOnlyWhenTheDiagramPassAnswersNone() = runTest {
        val e = env(listOf("Hello board", "NONE"))
        val result = e.reader.read(File("board.png"), "image/png", "en")
        assertEquals(ImageContent("Hello board", null, ON_DEVICE_PROVIDER, model.id), result)
        assertEquals(listOf("board.png" to "image/png"), e.prepared)
        assertEquals(2, e.log.prompts.size)
        assertTrue(e.log.prompts.first().contains("lang=en"))
    }

    @Test
    fun readerAsksForMermaidWhenTextHasTwoLabelLines() = runTest {
        val e = env(listOf("Request\nGateway\nProvider", flow))
        val result = e.reader.read(File("board.png"), "image/png", null)
        assertEquals("Request\nGateway\nProvider", result.text)
        assertEquals(flow, result.mermaid)
        assertFalse(result.diagramFailed)
        assertEquals(listOf("readImage", "readImage"), e.log.calls)
        assertEquals(1, e.log.loads)
        val prompt = e.log.prompts[1]
        assertTrue(prompt.contains("- Request\n- Gateway\n- Provider"))
        assertTrue(prompt.contains("FEEDBACK:\n") || prompt.endsWith("FEEDBACK:"))
        assertTrue(e.log.images[0].contentEquals(e.log.images[1]))
    }

    @Test
    fun readerAcceptsFencedMermaidAndQuotesLabelsWithParentheses() = runTest {
        val e = env(listOf("Gateway\nProvider", "```mermaid\nflowchart TD\n  A[Gateway (v2)] --> B[Fournisseur d'IA]\n```"))
        val result = e.reader.read(File("board.png"), "image/png", null)
        assertEquals("flowchart TD\n  A[\"Gateway (v2)\"] --> B[Fournisseur d'IA]", result.mermaid)
    }

    @Test
    fun readerRetriesOnceWithTheValidationErrorAndAcceptsTheSecondAnswer() = runTest {
        val e = env(listOf("Gateway\nProvider", "A --> B", flow))
        val result = e.reader.read(File("board.png"), "image/png", null)
        assertEquals(flow, result.mermaid)
        assertFalse(result.diagramFailed)
        assertEquals(3, e.log.calls.size)
        assertTrue(e.log.prompts[2].contains("RETRY error=No diagram header found"))
        assertTrue(e.log.prompts[2].contains("previous=A --> B"))
    }

    @Test
    fun readerStoresNoDiagramAndFlagsItWhenBothAnswersAreInvalid() = runTest {
        val e = env(listOf("Gateway\nProvider", "A --> B", "flowchart TD\n  A[Gateway]"))
        val result = e.reader.read(File("board.png"), "image/png", null)
        assertNull(result.mermaid)
        assertTrue(result.diagramFailed)
        assertEquals("Gateway\nProvider", result.text)
        assertEquals(3, e.log.calls.size)
    }

    @Test
    fun readerTreatsNoneAsNoDiagramWithoutRetryOrFlagForAPhoto() = runTest {
        val e = env(listOf("Gateway\nProvider", " none. "))
        val result = e.reader.read(File("photo.jpg"), "image/jpeg", null)
        assertNull(result.mermaid)
        assertFalse(result.diagramFailed)
        assertEquals(2, e.log.calls.size)
    }

    @Test
    fun readerLogsHowTheDiagramReplyWentWithoutContent() = runTest {
        val none = env(listOf("Gateway\nProvider", "NONE"))
        none.reader.read(File("a.png"), "image/png", null)
        assertTrue(none.notes.last(), none.notes.last() == "Diagram reply: NONE")

        val once = env(listOf("Gateway\nProvider", flow))
        once.reader.read(File("a.png"), "image/png", null)
        assertEquals("Diagram reply: valid after 1 attempt", once.notes.last())

        val twice = env(listOf("Gateway\nProvider", "A --> B", flow))
        twice.reader.read(File("a.png"), "image/png", null)
        assertEquals("Diagram reply: valid after 2 attempts", twice.notes.last())

        val failed = env(listOf("Gateway\nProvider", "A --> B", "still not a diagram"))
        failed.reader.read(File("a.png"), "image/png", null)
        assertEquals("Diagram reply: failed after retry", failed.notes.last())
        assertTrue(failed.notes.none { it.contains("Gateway") || it.contains("still not") })
    }

    @Test
    fun aNearEmptyPhotoWhoseDiagramPassFailsIsNotReportedAsAFailedDiagram() = runTest {
        val e = env(listOf("", "garbage", "more garbage"))
        val result = e.reader.read(File("photo.jpg"), "image/jpeg", null)
        assertNull(result.mermaid)
        assertFalse(result.diagramFailed)
        assertEquals("Diagram reply: failed after retry", e.notes.last())
    }

    @Test
    fun aPdfKeepsThePagesThatWereReadAndNamesTheOnesThatFailed() = runTest {
        val e = env(listOf("first page", "THROW: boom", "third page", "NONE"), pages = 3)
        val result = e.reader.read(File("a.pdf"), "application/pdf", "en")
        assertEquals("first page\n\nthird page\n\n[Page 2 could not be read.]", result.text)
        val fr = env(listOf("THROW: boom", "page deux", "NONE"), pages = 2).reader.read(File("a.pdf"), "application/pdf", "fr")
        assertEquals("page deux\n\n[La page 1 n'a pas pu être lue.]", fr.text)
        assertTrue(e.notes.any { it.startsWith("Page 2 could not be read") && !it.contains("boom") })
    }

    @Test
    fun aRetryableFailureOnOnePageFailsTheReadSoRetryReadsAgain() = runTest {
        val e = env(listOf("first page", "BUSY", "third page"), pages = 3)
        try {
            e.reader.read(File("a.pdf"), "application/pdf", "en")
            fail("expected the retryable failure")
        } catch (ex: AiException.OnDeviceBusy) {
            assertTrue(ex.retryable)
        }
    }

    @Test
    fun aPdfFailsWhenNoPageCouldBeRead() = runTest {
        val e = env(listOf("THROW: a", "THROW: b"), pages = 2)
        try {
            e.reader.read(File("a.pdf"), "application/pdf", null)
            fail("expected a failure")
        } catch (_: AiException) {
        }
    }

    @Test
    fun aPageThatCouldNotBeRenderedIsNamedToo() = runTest {
        val store = ModelStore(tempDir())
        store.modelDir(model).mkdirs()
        store.installedFile(model).writeBytes(ByteArray(10))
        val queue = ArrayDeque(listOf("one", "three", "NONE"))
        val log = Log()
        val runtime = onDeviceRuntime { _, _ -> FakeEngine(queue, log) }
        val preparer = ImagePreparer { _, _, _ -> PreparedImages(listOf(byteArrayOf(1), byteArrayOf(3)), PagePlan(3, 3), listOf(1, 3)) }
        val result = OnDeviceImageReader(catalogue, store, runtime, Prompts(), preparer = preparer).read(File("a.pdf"), "application/pdf", "en")
        assertEquals("one\n\nthree\n\n[Page 2 could not be read.]", result.text)
    }

    @Test
    fun readerTriesTheDiagramPassWhenTheTextPassFindsLittleText() = runTest {
        for (reply in listOf("", "Only one line", "This line is much longer than forty characters so it is not a label")) {
            val e = env(listOf(reply, flow))
            val result = e.reader.read(File("a.png"), "image/png", null)
            assertEquals(flow, result.mermaid)
            assertEquals(2, e.log.calls.size)
            assertTrue(e.notes.first().startsWith("Diagram pass runs (little text)"))
        }
    }

    @Test
    fun readerSkipsTheDiagramPassForATextHeavyPageAndSaysWhy() = runTest {
        val prose = (1..6).joinToString("\n") { "This sentence number $it is a long line of ordinary prose, not a box label." }
        val e = env(listOf(prose))
        val result = e.reader.read(File("page.png"), "image/png", null)
        assertNull(result.mermaid)
        assertFalse(result.diagramFailed)
        assertEquals(1, e.log.calls.size)
        assertTrue(e.notes.single().startsWith("Diagram pass skipped"))
    }

    @Test
    fun readerDoesNotSubstitutePlaceholdersInsideLabelsRead() = runTest {
        val e = env(listOf("{{feedback}}\nProvider", flow))
        e.reader.read(File("a.png"), "image/png", null)
        assertTrue(e.log.prompts[1].contains("- {{feedback}}\n- Provider"))
    }

    @Test
    fun readerReadsTextFromTheOldJsonShapeToo() = runTest {
        val e = env(listOf("""{"text":"Hello board","mermaid":null}""", "NONE"))
        assertEquals("Hello board", e.reader.read(File("a.png"), "image/png", null).text)
    }

    private fun drawing(texts: List<String>): File {
        val dir = tempDir()
        val png = File(dir, "d1.png").apply { writeBytes(ByteArray(1)) }
        val boxes = texts.mapIndexed { i, t -> TextBox(i, t, 0f, 0f, 18f, 0xFF000000.toInt()) }
        File(dir, "d1.ink").writeBytes(StrokeRecordCodec.toBytes(emptyList(), boxes))
        return png
    }

    @Test
    fun readerGivesTypedTextBoxesOfADrawingAsLabelsEvenWhenTextPassFindsNothing() = runTest {
        val e = env(listOf("", flow))
        val result = e.reader.read(drawing(listOf("AI Gateway", "AI provider\nv2")), "image/png", null)
        assertEquals(flow, result.mermaid)
        val prompt = e.log.prompts[1]
        assertTrue(prompt.contains("- AI Gateway\n- AI provider\n- v2"))
    }

    @Test
    fun readerRunsTheDiagramPassForADrawingWithoutTextBoxesAndFlagsNone() = runTest {
        val e = env(listOf("", "NONE"))
        val result = e.reader.read(drawing(emptyList()), "image/png", null)
        assertNull(result.mermaid)
        assertTrue(result.diagramFailed)
        assertTrue(e.log.prompts[1].contains("LABELS:\n(none)"))
    }

    @Test
    fun readerReadsEachPdfPageButAsksForMermaidOnTheFirstPageOnly() = runTest {
        val e = env(
            listOf("Request\nGateway", "page two\nline b", flow),
            pages = 2,
            totalPages = 9,
        )
        val result = e.reader.read(File("doc.pdf"), "application/pdf", null)
        // two text passes, then one diagram pass
        assertEquals(3, e.log.images.size)
        assertEquals(
            "Request\nGateway\n\npage two\nline b\n\n[Pages 3 to 9 of 9 were not read: the on-device reader reads the first 2 pages only.]",
            result.text,
        )
        assertEquals(flow, result.mermaid)
        assertTrue(e.log.prompts[2].contains("- Request\n- Gateway"))
    }

    @Test
    fun readerDoesNotAddANoteWhenAllPagesWereRead() = runTest {
        val e = env(listOf("only", "NONE"))
        assertEquals("only", e.reader.read(File("a.png"), "image/png", null).text)
    }

    @Test
    fun readerReportsEngineErrorsAndNotInstalledWithoutAModel() = runTest {
        try {
            env(listOf("THROW:boom")).reader.read(File("a.png"), "image/png", null)
            fail("expected Unexpected")
        } catch (_: AiException.Unexpected) {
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
        val failing = OnDeviceImageReader(catalogue, e.store, e.runtime, Prompts()) { _, mime, _ -> throw AiException.UnsupportedFile(mime) }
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
        val e = env(listOf("notes", "NONE", DRAFT_JSON, DRAFT_JSON))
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
            (content.mermaid ?: "".takeIf { content.diagramFailed })?.let { extractions += StoredExtraction(mediaId, ExtractionKind.DIAGRAM, it, language) }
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
            override fun formFiller() = error("not used")
            override fun embeddingClient() = error("not used")
            override fun answerer() = error("not used")
        },
        { "fr" },
    )

    private fun imageMedia() = listOf(StoredMedia("i1", MediaKind.IMAGE, File.createTempFile("img", ".png"), "image/png"))

    @Test
    fun pipelineRetriesInvalidStructuringOnceAndThenSucceeds() = runTest {
        val e = env(listOf("idée", "NONE", "oops", DRAFT_JSON))
        val store = Store(imageMedia())
        assertEquals(PipelineOutcome.Done, pipelineFor(e, store).run("c1"))
        assertEquals(listOf("readImage", "readImage", "generate", "generate"), e.log.calls)
        assertEquals(1, e.log.loads)
        assertNotNull(store.card)
        assertEquals(CaptureStatus.DONE, store.status)
    }

    @Test
    fun pipelineFailsAfterOneRetryOfInvalidStructuring() = runTest {
        val e = env(listOf("idée", "NONE", "oops", "still not json", DRAFT_JSON))
        val store = Store(imageMedia())
        assertTrue(pipelineFor(e, store).run("c1") is PipelineOutcome.Failed)
        assertEquals(listOf("readImage", "readImage", "generate", "generate"), e.log.calls)
        assertNull(store.card)
        assertEquals(CaptureStatus.FAILED, store.status)
    }

    @Test
    fun pipelineStoresTheDiagramAndNothingGoesToTheCloud() = runTest {
        val e = env(listOf("Request\nGateway", flow, DRAFT_JSON))
        val store = Store(imageMedia())
        assertEquals(PipelineOutcome.Done, pipelineFor(e, store).run("c1"))
        assertEquals(listOf("readImage", "readImage", "generate"), e.log.calls)
        assertEquals(flow, store.extractions.single { it.kind == ExtractionKind.DIAGRAM }.text)
        assertTrue(e.log.prompts.last().contains(flow))
    }

    @Test
    fun pipelineMarksAFailedDiagramWithABlankExtractionAndKeepsTheCard() = runTest {
        val e = env(listOf("Request\nGateway", "nope", "still nope", DRAFT_JSON))
        val store = Store(imageMedia())
        assertEquals(PipelineOutcome.Done, pipelineFor(e, store).run("c1"))
        assertEquals("", store.extractions.single { it.kind == ExtractionKind.DIAGRAM }.text)
        assertNotNull(store.card)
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
