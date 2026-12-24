package dev.pfongkye.ideas.ai.pipeline

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.CaptureContent
import dev.pfongkye.ideas.ai.IdeaDraft
import dev.pfongkye.ideas.ai.ImageContent
import dev.pfongkye.ideas.ai.ImageReader
import dev.pfongkye.ideas.ai.ProviderRegistry
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.SpeechToText
import dev.pfongkye.ideas.ai.Structurer
import dev.pfongkye.ideas.ai.Transcript
import dev.pfongkye.ideas.ai.TaskDraft
import dev.pfongkye.ideas.data.CaptureStatus
import dev.pfongkye.ideas.data.CardKind
import dev.pfongkye.ideas.data.ExtractionKind
import dev.pfongkye.ideas.data.MediaKind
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

private class FakeStore(var media: List<StoredMedia>) : PipelineStore {
    constructor(audio: File?) : this(listOfNotNull(audio?.let { StoredMedia("a1", MediaKind.AUDIO, it, "audio/mp4") }))

    val audio: File? get() = media.firstOrNull { it.kind == MediaKind.AUDIO }?.file
    var transcript: StoredTranscript? = null
        set(value) {
            field = value
            extractions.removeAll { it.kind == ExtractionKind.TRANSCRIPT }
            if (value != null) extractions += StoredExtraction("a1", ExtractionKind.TRANSCRIPT, value.text, value.language)
        }
    val extractions = mutableListOf<StoredExtraction>()
    var card: IdeaDraft? = null
    var status: CaptureStatus? = null
    var error: String? = null
    val statuses = mutableListOf<CaptureStatus>()

    override suspend fun media(captureId: String) = media
    override suspend fun extractions(captureId: String) = extractions.toList()
    override suspend fun saveTranscript(captureId: String, mediaId: String, transcript: Transcript, language: String?) {
        this.transcript = StoredTranscript(transcript.text, language)
    }
    override suspend fun saveImageContent(captureId: String, mediaId: String, content: ImageContent, language: String?) {
        content.mermaid?.let { extractions += StoredExtraction(mediaId, ExtractionKind.DIAGRAM, it, language) }
        extractions += StoredExtraction(mediaId, ExtractionKind.OCR, content.text, language)
    }
    override suspend fun hasCard(captureId: String) = card != null
    var meta = CaptureMeta()
    override suspend fun captureMeta(captureId: String) = meta
    override suspend fun createCard(captureId: String, draft: IdeaDraft): Boolean {
        if (card != null) return false
        card = draft
        return true
    }
    var refreshed: IdeaDraft? = null
    override suspend fun refreshCard(captureId: String, draft: IdeaDraft): Boolean {
        if (card == null) return false
        refreshed = draft
        return true
    }
    override suspend fun setStatus(captureId: String, status: CaptureStatus, error: String?) {
        this.status = status
        this.error = error
        statuses += status
    }
}

/** A stored transcript for tests. */
private data class StoredTranscript(val text: String, val language: String?)

private class FakeProviders(
    val sttFn: (File, String?) -> Transcript = { _, _ -> Transcript("hello world idea", Provider.GEMINI.name, "m") },
    val structureFn: (CaptureContent) -> IdeaDraft = { DRAFT },
    val readFn: (File, String) -> ImageContent = { f, _ -> ImageContent("text of ${f.name}", null, Provider.GEMINI.name, "m") },
    val onDevice: Boolean = false,
    val imageOnDevice: Boolean = false,
) : ProviderRegistry {
    var sttCalls = 0
    var structureCalls = 0
    var retryCalls = 0
    val readFiles = mutableListOf<String>()
    var lastLang: String? = "unset"
    var lastContent: CaptureContent? = null

    override fun speechToText(): SpeechToText {
        if (onDevice) throw AiException.ModelNotInstalled(Capability.SPEECH_TO_TEXT)
        return object : SpeechToText {
            override suspend fun transcribe(audio: File, lang: String?): Transcript {
                sttCalls++
                lastLang = lang
                return sttFn(audio, lang)
            }
        }
    }

    override fun structurer(): Structurer = object : Structurer {
        override suspend fun structure(input: CaptureContent): IdeaDraft {
            structureCalls++
            lastContent = input
            return structureFn(input)
        }

        override suspend fun structureRetry(input: CaptureContent): IdeaDraft {
            retryCalls++
            return structure(input)
        }
    }

    override fun formFiller(): dev.pfongkye.ideas.ai.FormFiller = error("not used")
    override fun embeddingClient(): dev.pfongkye.ideas.ai.EmbeddingClient = error("not used")
    override fun answerer(): dev.pfongkye.ideas.ai.Answerer = error("not used")

    override fun imageReader(): ImageReader {
        if (imageOnDevice) throw AiException.ModelNotInstalled(Capability.IMAGE_READING)
        return object : ImageReader {
            override suspend fun read(file: File, mimeType: String, lang: String?): ImageContent {
                readFiles += file.name
                return readFn(file, mimeType)
            }
        }
    }
}

class ProcessingPipelineTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun audio() = tmp.newFile("audio.m4a").apply { writeBytes(byteArrayOf(9)) }

    private fun pipeline(store: PipelineStore, providers: ProviderRegistry, lang: String? = null) =
        ProcessingPipeline(store, providers, { lang })

    @Test
    fun success_transcribesStructuresAndMarksDone() = runTest {
        val store = FakeStore(audio())
        val providers = FakeProviders()
        val outcome = pipeline(store, providers, lang = "fr").run("c1")
        assertEquals(PipelineOutcome.Done, outcome)
        assertEquals("hello world idea", store.transcript?.text)
        assertEquals("fr", providers.lastLang)
        assertEquals("fr", providers.lastContent?.languageHint)
        assertEquals(DRAFT, store.card)
        assertEquals(listOf(CaptureStatus.PROCESSING, CaptureStatus.DONE), store.statuses)
        assertTrue(store.audio!!.exists())
    }

    @Test
    fun aTodoCaptureCarriesItsKindCaptureTimeAndZoneToTheStructurer() = runTest {
        val store = FakeStore(audio()).apply { meta = CaptureMeta(CardKind.TODO, 1_750_000_000_000L) }
        val withTasks = DRAFT.copy(tasks = listOf(TaskDraft("Buy milk", 5_000L, true), TaskDraft("Call", null, false)))
        val providers = FakeProviders(structureFn = { withTasks })
        val pipeline = ProcessingPipeline(store, providers, { null }, zone = { java.time.ZoneId.of("Asia/Tokyo") })
        assertEquals(PipelineOutcome.Done, pipeline.run("c1"))
        val content = providers.lastContent!!
        assertEquals(CardKind.TODO, content.kind)
        assertEquals(1_750_000_000_000L, content.capturedAt)
        assertEquals("Asia/Tokyo", content.zone)
        assertEquals(withTasks, store.card)
    }

    @Test
    fun aTodoWithNoTasksStillMakesACard() = runTest {
        val store = FakeStore(audio()).apply { meta = CaptureMeta(CardKind.TODO) }
        assertEquals(PipelineOutcome.Done, pipeline(store, FakeProviders()).run("c1"))
        assertEquals(DRAFT, store.card)
        assertTrue(store.card!!.tasks.isEmpty())
        assertEquals(CaptureStatus.DONE, store.status)
    }

    @Test
    fun anIdeaCaptureIsStructuredWithoutTodoContext() = runTest {
        val store = FakeStore(audio())
        val providers = FakeProviders()
        pipeline(store, providers).run("c1")
        assertEquals(CardKind.IDEA, providers.lastContent!!.kind)
        assertEquals("", providers.lastContent!!.contextHeader())
    }

    @Test
    fun missingSpeechModelLeavesTheCaptureQueued() = runTest {
        val store = FakeStore(audio())
        val providers = FakeProviders(sttFn = { _, _ -> throw AiException.ModelNotInstalled(Capability.SPEECH_TO_TEXT) })
        assertEquals(PipelineOutcome.Waiting, pipeline(store, providers).run("c1"))
        assertEquals(CaptureStatus.QUEUED, store.status)
    }

    @Test
    fun cloudBlockedStructuringKeepsTheTranscriptAndLeavesTheCaptureQueued() = runTest {
        val store = FakeStore(audio())
        val providers = FakeProviders(structureFn = { throw AiException.CloudBlocked("privacy") })
        assertEquals(PipelineOutcome.Waiting, pipeline(store, providers).run("c1"))
        assertEquals("hello world idea", store.transcript?.text)
        assertEquals(CaptureStatus.QUEUED, store.status)
        assertEquals(null, store.error)
        assertEquals(null, store.card)
        // The next run resumes at structuring: speech-to-text is not run again.
        val resumed = FakeProviders()
        assertEquals(PipelineOutcome.Done, pipeline(store, resumed).run("c1"))
        assertEquals(0, resumed.sttCalls)
        assertEquals(DRAFT, store.card)
    }

    @Test
    fun resumesAtStructuringWhenTranscriptExists() = runTest {
        val store = FakeStore(audio()).apply { transcript = StoredTranscript("saved text", "en") }
        val providers = FakeProviders()
        assertEquals(PipelineOutcome.Done, pipeline(store, providers).run("c1"))
        assertEquals(0, providers.sttCalls)
        assertEquals("saved text", providers.lastContent?.transcript)
        assertEquals(DRAFT, store.card)
    }

    @Test
    fun failedStructuringKeepsTranscriptSoRetryResumesThere() = runTest {
        val store = FakeStore(audio())
        var failing = true
        val providers = FakeProviders(structureFn = {
            if (failing) throw AiException.Http(503, true) else DRAFT
        })
        val first = pipeline(store, providers).run("c1")
        assertTrue(first is PipelineOutcome.Retry)
        assertEquals("hello world idea", store.transcript?.text)
        assertEquals(CaptureStatus.PROCESSING, store.status)
        failing = false
        assertEquals(PipelineOutcome.Done, pipeline(store, providers).run("c1"))
        assertEquals(1, providers.sttCalls)
    }

    @Test
    fun invalidJsonIsRetriedOnceThenSucceeds() = runTest {
        var calls = 0
        val providers = FakeProviders(structureFn = {
            if (calls++ == 0) throw AiException.InvalidOutput("bad") else DRAFT
        })
        val store = FakeStore(audio())
        assertEquals(PipelineOutcome.Done, pipeline(store, providers).run("c1"))
        assertEquals(2, providers.structureCalls)
        assertEquals(DRAFT, store.card)
    }

    @Test
    fun theSecondStructuringTryIsTheRetryCall() = runTest {
        var calls = 0
        val providers = FakeProviders(structureFn = { if (calls++ == 0) throw AiException.InvalidOutput("bad") else DRAFT })
        assertEquals(PipelineOutcome.Done, pipeline(FakeStore(audio()), providers).run("c1"))
        assertEquals(1, providers.retryCalls)
    }

    @Test
    fun aTruncatedDraftGetsALocalisedNoteInTheCard() = runTest {
        val providers = FakeProviders(structureFn = { DRAFT.copy(truncated = true) })
        val store = FakeStore(audio())
        pipeline(store, providers, lang = "fr").run("c1")
        assertTrue(store.card!!.bodyMd.endsWith(TruncationNote.forLanguage("fr")))
        assertEquals(0, providers.retryCalls)
    }

    @Test
    fun invalidJsonTwiceFailsTheCapture() = runTest {
        val providers = FakeProviders(structureFn = { throw AiException.InvalidOutput("bad") })
        val store = FakeStore(audio())
        val outcome = pipeline(store, providers).run("c1")
        assertTrue(outcome is PipelineOutcome.Failed)
        assertEquals(2, providers.structureCalls)
        assertEquals(CaptureStatus.FAILED, store.status)
        assertEquals("bad", store.error)
        assertNull(store.card)
        assertEquals("hello world idea", store.transcript?.text)
    }

    @Test
    fun onDeviceModeWithoutModelWaitsInTheQueue() = runTest {
        val store = FakeStore(audio())
        val outcome = pipeline(store, FakeProviders(onDevice = true)).run("c1")
        assertEquals(PipelineOutcome.Waiting, outcome)
        assertEquals(CaptureStatus.QUEUED, store.status)
    }

    @Test
    fun neverOverwritesExistingCard() = runTest {
        val existing = DRAFT.copy(title = "User edited")
        val store = FakeStore(audio()).apply {
            transcript = StoredTranscript("saved", null)
            card = existing
        }
        val providers = FakeProviders()
        assertEquals(PipelineOutcome.Done, pipeline(store, providers).run("c1"))
        assertEquals(0, providers.structureCalls)
        assertEquals(existing, store.card)
    }

    @Test
    fun emptyOrTinyTranscriptFailsWithoutStructuring() = runTest {
        val providers = FakeProviders(sttFn = { _, _ -> Transcript(" ", Provider.GEMINI.name, "m") })
        val store = FakeStore(audio())
        val outcome = pipeline(store, providers).run("c1")
        assertTrue(outcome is PipelineOutcome.Failed)
        assertEquals(0, providers.structureCalls)
        assertNull(store.transcript)
        assertEquals(CaptureStatus.FAILED, store.status)
    }

    @Test
    fun retryableErrorOnLastAttemptFails() = runTest {
        val providers = FakeProviders(sttFn = { _, _ -> throw AiException.Http(500, true) })
        val store = FakeStore(audio())
        assertTrue(pipeline(store, providers).run("c1") is PipelineOutcome.Retry)
        assertTrue(pipeline(store, providers).run("c1", isLastAttempt = true) is PipelineOutcome.Failed)
        assertEquals(CaptureStatus.FAILED, store.status)
        assertFalse(store.error.isNullOrBlank())
    }

    @Test
    fun lowMemoryStaysProcessingWhileRetriesRemainThenFailsWithAKeyAndNoPromiseOfARetry() = runTest {
        val gib = 1024L * 1024 * 1024
        val low = AiException.OnDeviceLowMemory("Gemma 4 E4B", 3 * gib, 4 * gib, dev.pfongkye.ideas.ai.LowMemoryReason.LOW_FREE_MEMORY, "Gemma 4 E2B")
        val providers = FakeProviders(sttFn = { _, _ -> throw low })
        val store = FakeStore(audio())

        val first = pipeline(store, providers).run("c1")
        assertTrue(first is PipelineOutcome.Retry)
        assertEquals(CaptureStatus.PROCESSING, store.status)
        assertNull(store.error)

        val last = pipeline(store, providers).run("c1", isLastAttempt = true)
        assertEquals(CaptureStatus.FAILED, store.status)
        assertEquals("ERR:low_memory|Gemma 4 E4B|${3 * gib}|${4 * gib}|Gemma 4 E2B", store.error)
        assertEquals(store.error, (last as PipelineOutcome.Failed).error)
        assertFalse(store.error!!.contains("will retry"))
    }

    @Test
    fun aPhoneTooSmallForTheModelFailsAtOnceWithoutRetries() = runTest {
        val low = AiException.OnDeviceLowMemory("Gemma 4 E4B", 7 * 1024L * 1024 * 1024, 12 * 1024L * 1024 * 1024, dev.pfongkye.ideas.ai.LowMemoryReason.DEVICE_TOO_SMALL)
        val store = FakeStore(audio())
        assertTrue(pipeline(store, FakeProviders(sttFn = { _, _ -> throw low })).run("c1") is PipelineOutcome.Failed)
        assertEquals(CaptureStatus.FAILED, store.status)
        assertTrue(store.error!!.startsWith("ERR:low_memory_device|"))
    }

    @Test
    fun onDeviceErrorsAreStoredAsKeys() = runTest {
        val store = FakeStore(audio())
        pipeline(store, FakeProviders(structureFn = { throw AiException.OnDeviceInputTooLong() })).run("c1")
        assertEquals("ERR:input_too_long", store.error)
    }

    @Test
    fun unexpectedExceptionFailsTheCaptureWithAFixedMessage() = runTest {
        val providers = FakeProviders(sttFn = { _, _ -> throw java.io.IOException("secret-key-123") })
        val store = FakeStore(audio())
        val outcome = pipeline(store, providers).run("c1")
        assertTrue(outcome is PipelineOutcome.Failed)
        assertEquals(CaptureStatus.FAILED, store.status)
        assertFalse(store.error.orEmpty().contains("secret"))
    }

    @Test
    fun missingAudioIsPermanent() = runTest {
        val store = FakeStore(null)
        assertTrue(pipeline(store, FakeProviders()).run("c1") is PipelineOutcome.Failed)
        assertEquals(CaptureStatus.FAILED, store.status)
    }

    private fun media(name: String, kind: MediaKind, mime: String, content: String = "x") =
        StoredMedia(name, kind, tmp.newFile(name).apply { writeText(content) }, mime)

    @Test
    fun imageOnlyCapture_readsImageAndStructuresWithoutTranscription() = runTest {
        val store = FakeStore(listOf(media("i1.jpg", MediaKind.IMAGE, "image/jpeg")))
        val providers = FakeProviders()
        assertEquals(PipelineOutcome.Done, pipeline(store, providers, lang = "fr").run("c1"))
        assertEquals(0, providers.sttCalls)
        assertEquals(listOf("i1.jpg"), providers.readFiles)
        assertEquals("", providers.lastContent?.transcript)
        assertEquals(listOf("text of i1.jpg"), providers.lastContent?.documents)
        assertEquals(DRAFT, store.card)
        assertEquals(listOf(ExtractionKind.OCR), store.extractions.map { it.kind })
    }

    @Test
    fun pdfCapture_passesPdfMimeType() = runTest {
        val mimes = mutableListOf<String>()
        val store = FakeStore(listOf(media("d1.pdf", MediaKind.PDF, "application/pdf")))
        val providers = FakeProviders(readFn = { _, mime -> mimes += mime; ImageContent("page text", null, Provider.OPENAI.name, "m") })
        assertEquals(PipelineOutcome.Done, pipeline(store, providers).run("c1"))
        assertEquals(listOf("application/pdf"), mimes)
        assertEquals(listOf("page text"), providers.lastContent?.documents)
    }

    @Test
    fun sharedTextCapture_skipsReadingAndGoesStraightToStructuring() = runTest {
        val store = FakeStore(listOf(media("t1.txt", MediaKind.TEXT, "text/plain", "  A shared idea about bees  ")))
        val providers = FakeProviders()
        assertEquals(PipelineOutcome.Done, pipeline(store, providers).run("c1"))
        assertEquals(0, providers.sttCalls)
        assertTrue(providers.readFiles.isEmpty())
        assertEquals(listOf("A shared idea about bees"), providers.lastContent?.documents)
        assertTrue(store.extractions.isEmpty())
        assertEquals(DRAFT, store.card)
    }

    @Test
    fun mixedVoiceAndTwoImages_structuringInputHasTranscriptBothTextsAndMermaid() = runTest {
        val store = FakeStore(
            listOf(
                media("audio.m4a", MediaKind.AUDIO, "audio/mp4").copy(id = "a1"),
                media("i1.jpg", MediaKind.IMAGE, "image/jpeg"),
                media("i2.png", MediaKind.IMAGE, "image/png"),
            ),
        )
        val providers = FakeProviders(readFn = { f, _ ->
            if (f.name == "i2.png") ImageContent("Boxes: A to B", "flowchart TD\n  A --> B", Provider.GEMINI.name, "m")
            else ImageContent("Whiteboard notes", null, Provider.GEMINI.name, "m")
        })
        assertEquals(PipelineOutcome.Done, pipeline(store, providers).run("c1"))
        val content = providers.lastContent!!
        assertEquals("hello world idea", content.transcript)
        assertEquals(listOf("Whiteboard notes", "Boxes: A to B"), content.documents)
        assertEquals(listOf("flowchart TD\n  A --> B"), content.diagrams)
        val prompt = content.toPromptText()
        assertTrue(prompt.contains("hello world idea"))
        assertTrue(prompt.contains("Whiteboard notes"))
        assertTrue(prompt.contains("Boxes: A to B"))
        assertTrue(prompt.contains("```mermaid\nflowchart TD\n  A --> B\n```"))
        assertEquals(1, providers.structureCalls)
        assertEquals(
            listOf(ExtractionKind.TRANSCRIPT, ExtractionKind.OCR, ExtractionKind.DIAGRAM, ExtractionKind.OCR),
            store.extractions.map { it.kind },
        )
    }

    @Test
    fun resumeAfterImageReadingFailure_skipsFinishedStepsAndKeepsDiagram() = runTest {
        val store = FakeStore(
            listOf(
                media("audio.m4a", MediaKind.AUDIO, "audio/mp4").copy(id = "a1"),
                media("i1.jpg", MediaKind.IMAGE, "image/jpeg"),
                media("i2.jpg", MediaKind.IMAGE, "image/jpeg"),
            ),
        )
        var failSecond = true
        val providers = FakeProviders(readFn = { f, _ ->
            if (f.name == "i2.jpg" && failSecond) throw AiException.Http(503, true)
            ImageContent("text ${f.name}", if (f.name == "i1.jpg") "graph LR\n A-->B" else null, Provider.GEMINI.name, "m")
        })
        assertTrue(pipeline(store, providers).run("c1") is PipelineOutcome.Retry)
        assertEquals(0, providers.structureCalls)
        assertEquals(CaptureStatus.PROCESSING, store.status)
        failSecond = false
        assertEquals(PipelineOutcome.Done, pipeline(store, providers).run("c1"))
        assertEquals(1, providers.sttCalls)
        assertEquals(listOf("i1.jpg", "i2.jpg", "i2.jpg"), providers.readFiles)
        assertEquals(listOf("text i1.jpg", "text i2.jpg"), providers.lastContent?.documents)
        assertEquals(listOf("graph LR\n A-->B"), providers.lastContent?.diagrams)
    }

    @Test
    fun emptyExtraction_failsWithoutStructuring() = runTest {
        val store = FakeStore(listOf(media("i1.jpg", MediaKind.IMAGE, "image/jpeg")))
        val providers = FakeProviders(readFn = { _, _ -> ImageContent("  ", null, Provider.GEMINI.name, "m") })
        val outcome = pipeline(store, providers).run("c1")
        assertTrue(outcome is PipelineOutcome.Failed)
        assertEquals(0, providers.structureCalls)
        assertEquals(CaptureStatus.FAILED, store.status)
        // The empty result is kept, so a retry does not pay for the same image twice.
        assertEquals(1, store.extractions.size)
    }

    @Test
    fun silentRecordingNextToAnImageStillProducesACard() = runTest {
        val store = FakeStore(
            listOf(
                media("audio.m4a", MediaKind.AUDIO, "audio/mp4").copy(id = "a1"),
                media("i1.jpg", MediaKind.IMAGE, "image/jpeg"),
            ),
        )
        val providers = FakeProviders(sttFn = { _, _ -> Transcript("", Provider.GEMINI.name, "m") })
        assertEquals(PipelineOutcome.Done, pipeline(store, providers).run("c1"))
        assertEquals("", providers.lastContent?.transcript)
        assertEquals(1, providers.lastContent?.documents?.size)
    }

    @Test
    fun silentRecordingIsSavedSoRetryDoesNotTranscribeAgain() = runTest {
        val store = FakeStore(
            listOf(
                media("audio.m4a", MediaKind.AUDIO, "audio/mp4").copy(id = "a1"),
                media("i1.jpg", MediaKind.IMAGE, "image/jpeg"),
            ),
        )
        var failing = true
        val providers = FakeProviders(
            sttFn = { _, _ -> Transcript("", Provider.GEMINI.name, "m") },
            structureFn = { if (failing) throw AiException.Http(503, true) else DRAFT },
        )
        assertTrue(pipeline(store, providers).run("c1") is PipelineOutcome.Retry)
        failing = false
        assertEquals(PipelineOutcome.Done, pipeline(store, providers).run("c1"))
        assertEquals(1, providers.sttCalls)
    }

    @Test
    fun imageReadingOnDeviceWithoutAModel_waitsWithoutFallbackOrStructuring() = runTest {
        val store = FakeStore(listOf(media("i1.jpg", MediaKind.IMAGE, "image/jpeg")))
        val providers = FakeProviders(imageOnDevice = true)
        assertEquals(PipelineOutcome.Waiting, pipeline(store, providers).run("c1"))
        assertEquals(CaptureStatus.QUEUED, store.status)
        assertEquals(0, providers.structureCalls)
    }

    @Test
    fun missingImageFileIsPermanent() = runTest {
        val gone = StoredMedia("i1", MediaKind.IMAGE, File(tmp.root, "gone.jpg"), "image/jpeg")
        val store = FakeStore(listOf(gone))
        assertTrue(pipeline(store, FakeProviders()).run("c1") is PipelineOutcome.Failed)
        assertEquals(CaptureStatus.FAILED, store.status)
    }

    @Test
    fun editedImageIsReadAgainAndRefreshesTheExistingCard() = runTest {
        val png = tmp.newFile("d1.png").apply { writeBytes(byteArrayOf(1)) }
        val store = FakeStore(listOf(StoredMedia("d1", MediaKind.IMAGE, png, "image/png")))
        val providers = FakeProviders()
        assertEquals(PipelineOutcome.Done, pipeline(store, providers).run("c1"))
        assertEquals(1, providers.readFiles.size)
        assertEquals(DRAFT, store.card)

        // Editing the drawing drops its reading: the next run reads it again and refreshes the card.
        store.extractions.removeAll { it.mediaId == "d1" }
        val newDraft = DRAFT.copy(title = "New title")
        val refreshing = FakeProviders(structureFn = { newDraft })
        assertEquals(PipelineOutcome.Done, pipeline(store, refreshing).run("c1"))
        assertEquals(listOf("d1.png"), refreshing.readFiles)
        assertEquals(newDraft, store.refreshed)
        assertEquals(DRAFT, store.card)
    }

    @Test
    fun finishedCaptureWithAllImagesReadIsLeftAlone() = runTest {
        val png = tmp.newFile("d2.png").apply { writeBytes(byteArrayOf(1)) }
        val store = FakeStore(listOf(StoredMedia("d2", MediaKind.IMAGE, png, "image/png")))
        val providers = FakeProviders()
        pipeline(store, providers).run("c1")
        val reads = providers.readFiles.size
        pipeline(store, providers).run("c1")
        assertEquals(reads, providers.readFiles.size)
        assertEquals(1, providers.structureCalls)
        assertNull(store.refreshed)
    }
}
