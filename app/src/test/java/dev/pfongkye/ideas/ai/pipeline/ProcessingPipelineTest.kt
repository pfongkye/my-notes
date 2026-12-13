package dev.pfongkye.ideas.ai.pipeline

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.CaptureContent
import dev.pfongkye.ideas.ai.IdeaDraft
import dev.pfongkye.ideas.ai.ProviderRegistry
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.SpeechToText
import dev.pfongkye.ideas.ai.Structurer
import dev.pfongkye.ideas.ai.Transcript
import dev.pfongkye.ideas.data.CaptureStatus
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

private class FakeStore(var audio: File?) : PipelineStore {
    var transcript: StoredTranscript? = null
    var card: IdeaDraft? = null
    var status: CaptureStatus? = null
    var error: String? = null
    val statuses = mutableListOf<CaptureStatus>()

    override suspend fun audioFile(captureId: String) = audio
    override suspend fun transcript(captureId: String) = transcript
    override suspend fun saveTranscript(captureId: String, transcript: Transcript, language: String?) {
        this.transcript = StoredTranscript(transcript.text, language)
    }
    override suspend fun hasCard(captureId: String) = card != null
    override suspend fun createCard(captureId: String, draft: IdeaDraft): Boolean {
        if (card != null) return false
        card = draft
        return true
    }
    override suspend fun setStatus(captureId: String, status: CaptureStatus, error: String?) {
        this.status = status
        this.error = error
        statuses += status
    }
}

private class FakeProviders(
    val sttFn: (File, String?) -> Transcript = { _, _ -> Transcript("hello world idea", Provider.GEMINI, "m") },
    val structureFn: (CaptureContent) -> IdeaDraft = { DRAFT },
    val onDevice: Boolean = false,
) : ProviderRegistry {
    var sttCalls = 0
    var structureCalls = 0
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
    fun onDeviceModeFailsWithoutRetry() = runTest {
        val store = FakeStore(audio())
        val outcome = pipeline(store, FakeProviders(onDevice = true)).run("c1")
        assertTrue(outcome is PipelineOutcome.Failed)
        assertEquals(CaptureStatus.FAILED, store.status)
        assertTrue(store.error!!.contains("not available"))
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
        val providers = FakeProviders(sttFn = { _, _ -> Transcript(" ", Provider.GEMINI, "m") })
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
}
