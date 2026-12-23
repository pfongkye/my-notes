package dev.pfongkye.ideas.pdf.voice

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.CloudGateway
import dev.pfongkye.ideas.ai.FakeConfig
import dev.pfongkye.ideas.ai.FakePromptLoader
import dev.pfongkye.ideas.ai.ImageContent
import dev.pfongkye.ideas.ai.ImageReader
import dev.pfongkye.ideas.ai.InMemorySecretStore
import dev.pfongkye.ideas.ai.IdeaDraft
import dev.pfongkye.ideas.ai.CaptureContent
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.ai.SettingsProviderRegistry
import dev.pfongkye.ideas.ai.SpeechToText
import dev.pfongkye.ideas.ai.Structurer
import dev.pfongkye.ideas.ai.TEST_KEY
import dev.pfongkye.ideas.ai.Transcript
import dev.pfongkye.ideas.ai.ondevice.AudioDecoder
import dev.pfongkye.ideas.ai.ondevice.PcmAudio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/** A microphone that writes a few bytes, so the runner has a file to transcribe and delete. */
private class FakeRecorder(var durationMs: Long? = 2_000, var failToStart: Boolean = false) : DictationRecorder {
    var started = 0
    var stopped = 0
    var file: File? = null
    var level = 0.5f

    override fun start(file: File) {
        if (failToStart) throw IllegalStateException("mic busy")
        started++
        this.file = file
        file.writeText("audio")
    }

    override fun stop(): Long? {
        stopped++
        return durationMs
    }

    override fun level() = level
}

/** Returns [text] or throws [error]. Records the file it was given and whether it existed at that moment. */
private class FakeSpeech(var text: String = "", var error: Exception? = null, val gate: Boolean = false) : SpeechToText {
    var calls = 0
    var seen: File? = null
    var existedDuringCall = false
    var languageSeen: String? = "unset"

    override suspend fun transcribe(audio: File, lang: String?): Transcript {
        calls++
        seen = audio
        existedDuringCall = audio.exists()
        languageSeen = lang
        if (gate) kotlinx.coroutines.awaitCancellation()
        error?.let { throw it }
        return Transcript(text, "ON_DEVICE", "fake")
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class DictationRunnerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun TestScope.runner(
        recorder: DictationRecorder,
        speech: SpeechToText,
        language: String? = "fr",
        limitMs: Long = 30_000,
    ): Pair<DictationRunner, File> {
        val dir = File(tmp.root, "dictation")
        val dispatcher = StandardTestDispatcher(testScheduler)
        return DictationRunner(
            recorder, { speech }, dir, { language }, this, io = dispatcher, limitMs = limitMs,
        ) to dir
    }

    private fun File.leftovers() = listFiles()?.toList().orEmpty()

    @Test
    fun recordsThenTranscribesAndCleansTheText() = runTest {
        val speech = FakeSpeech("euh trois mars deux mille quinze.")
        val (runner, dir) = runner(FakeRecorder(), speech)
        runner.start()
        assertTrue(runner.state.value is DictationState.Recording)
        advanceTimeBy(1_000)
        runner.stop()
        assertEquals(DictationState.Transcribing, runner.state.value)
        runCurrent()
        assertEquals(DictationState.Done("03/03/2015"), runner.state.value)
        assertEquals("fr", speech.languageSeen)
        assertTrue(speech.existedDuringCall)
        assertTrue("temp audio deleted after success", dir.leftovers().isEmpty())
    }

    @Test
    fun aRunnerWithItsOwnFolderLeavesTheAudioOfAnotherAlone() = runTest {
        val (first, firstDir) = runner(FakeRecorder(), FakeSpeech("x"))
        val otherDir = File(tmp.root, "dictation-voicefill").apply { mkdirs() }
        val inFlight = File(otherDir, "dictation-busy.m4a").apply { writeText("audio") }
        first.start()
        assertTrue("another folder is not swept", inFlight.exists())
        first.cancel()
        assertTrue(firstDir.leftovers().isEmpty())
    }

    @Test
    fun timerAndLevelAreReportedWhileRecording() = runTest {
        val recorder = FakeRecorder().apply { level = 0.8f }
        val (runner, _) = runner(recorder, FakeSpeech("x"))
        runner.start()
        advanceTimeBy(1_050)
        val state = runner.state.value as DictationState.Recording
        assertEquals(1_000L, state.elapsedMs)
        assertEquals(0.8f, state.level, 0.001f)
        assertEquals(30_000L, state.limitMs)
        runner.cancel()
    }

    @Test
    fun stopsByItselfAtTheLimit() = runTest {
        val speech = FakeSpeech("Dupont")
        val recorder = FakeRecorder(durationMs = 30_000)
        val (runner, dir) = runner(recorder, speech, limitMs = 30_000)
        runner.start()
        advanceTimeBy(29_800)
        assertTrue(runner.state.value is DictationState.Recording)
        advanceTimeBy(300)
        runCurrent()
        assertEquals(1, recorder.stopped)
        assertEquals(DictationState.Done("Dupont"), runner.state.value)
        assertTrue(dir.leftovers().isEmpty())
    }

    @Test
    fun audioIsDeletedWhenTranscriptionFails() = runTest {
        val speech = FakeSpeech(error = AiException.Network(IOException("x")))
        val (runner, dir) = runner(FakeRecorder(), speech)
        runner.start()
        runner.stop()
        runCurrent()
        assertEquals(DictationState.Failed(DictationFailure.PROVIDER), runner.state.value)
        assertTrue("temp audio deleted after failure", dir.leftovers().isEmpty())
    }

    @Test
    fun audioIsDeletedWhenTranscriptionThrowsSomethingUnexpected() = runTest {
        val (runner, dir) = runner(FakeRecorder(), FakeSpeech(error = IllegalStateException("boom")))
        runner.start()
        runner.stop()
        runCurrent()
        assertEquals(DictationState.Failed(DictationFailure.FAILED), runner.state.value)
        assertTrue(dir.leftovers().isEmpty())
    }

    @Test
    fun audioIsDeletedWhenARecordingIsCancelled() = runTest {
        val recorder = FakeRecorder()
        val (runner, dir) = runner(recorder, FakeSpeech("x"))
        runner.start()
        assertEquals(1, dir.leftovers().size)
        runner.cancel()
        assertEquals(DictationState.Idle, runner.state.value)
        assertEquals(1, recorder.stopped)
        assertTrue("temp audio deleted after cancel", dir.leftovers().isEmpty())
        advanceTimeBy(60_000)
        assertEquals(DictationState.Idle, runner.state.value)
    }

    @Test
    fun audioIsDeletedWhenATranscriptionIsCancelled() = runTest {
        val speech = FakeSpeech(gate = true)
        val (runner, dir) = runner(FakeRecorder(), speech)
        runner.start()
        runner.stop()
        runCurrent()
        assertEquals(1, speech.calls)
        runner.cancel()
        runCurrent()
        assertEquals(DictationState.Idle, runner.state.value)
        assertTrue("temp audio deleted after cancelled transcription", dir.leftovers().isEmpty())
    }

    @Test
    fun aTranscriptionCancelledBeforeItStartedStillLeavesNoFile() = runTest {
        val speech = FakeSpeech("x")
        val (runner, dir) = runner(FakeRecorder(), speech)
        runner.start()
        runner.stop()
        runner.cancel()
        runCurrent()
        assertEquals(0, speech.calls)
        assertTrue(dir.leftovers().isEmpty())
        assertEquals(DictationState.Idle, runner.state.value)
    }

    @Test
    fun aTooShortRecordingFailsAndLeavesNoFile() = runTest {
        val speech = FakeSpeech("x")
        val (runner, dir) = runner(FakeRecorder(durationMs = 100), speech)
        runner.start()
        runner.stop()
        assertEquals(DictationState.Failed(DictationFailure.TOO_SHORT), runner.state.value)
        assertEquals(0, speech.calls)
        assertTrue(dir.leftovers().isEmpty())
    }

    @Test
    fun aRecorderThatProducedNothingFailsAndLeavesNoFile() = runTest {
        val (runner, dir) = runner(FakeRecorder(durationMs = null), FakeSpeech("x"))
        runner.start()
        runner.stop()
        assertEquals(DictationState.Failed(DictationFailure.TOO_SHORT), runner.state.value)
        assertTrue(dir.leftovers().isEmpty())
    }

    @Test
    fun aMicrophoneThatCannotStartFails() = runTest {
        val (runner, dir) = runner(FakeRecorder(failToStart = true), FakeSpeech("x"))
        runner.start()
        assertEquals(DictationState.Failed(DictationFailure.MIC_UNAVAILABLE), runner.state.value)
        assertTrue(dir.leftovers().isEmpty())
    }

    @Test
    fun aTranscriptThatIsOnlyFillersIsNothingHeard() = runTest {
        val (runner, dir) = runner(FakeRecorder(), FakeSpeech("euh... hum"))
        runner.start()
        runner.stop()
        runCurrent()
        assertEquals(DictationState.Failed(DictationFailure.NOTHING_HEARD), runner.state.value)
        assertTrue(dir.leftovers().isEmpty())
    }

    @Test
    fun errorsMapToTheirFailure() {
        val cases = mapOf<AiException, DictationFailure>(
            AiException.CloudBlocked("x") to DictationFailure.CLOUD_BLOCKED,
            AiException.MissingApiKey(Provider.OPENAI) to DictationFailure.MISSING_KEY,
            AiException.ModelNotInstalled(Capability.SPEECH_TO_TEXT) to DictationFailure.MODEL_MISSING,
            AiException.EmptyTranscript() to DictationFailure.NOTHING_HEARD,
            AiException.Http(500, true) to DictationFailure.PROVIDER,
            AiException.OnDeviceBusy() to DictationFailure.DEVICE_BUSY,
            AiException.AudioDecode() to DictationFailure.FAILED,
        )
        for ((error, failure) in cases) assertEquals(error.message, failure, DictationRunner.failureOf(error))
    }

    @Test
    fun resetAndStartAgainWorkForSeveralStatements() = runTest {
        val speech = FakeSpeech("un")
        val (runner, dir) = runner(FakeRecorder(), speech)
        val results = mutableListOf<String>()
        for (said in listOf("Dupont", "Jean", "12 rue des Lilas")) {
            speech.text = said
            runner.start()
            runner.stop()
            runCurrent()
            results += (runner.state.value as DictationState.Done).text
            runner.reset()
            assertEquals(DictationState.Idle, runner.state.value)
        }
        assertEquals(listOf("Dupont", "Jean", "12 rue des Lilas"), results)
        assertTrue(dir.leftovers().isEmpty())
    }

    @Test
    fun startIsIgnoredWhileBusy() = runTest {
        val recorder = FakeRecorder()
        val (runner, _) = runner(recorder, FakeSpeech("x"))
        runner.start()
        runner.start()
        assertEquals(1, recorder.started)
        runner.cancel()
    }

    @Test
    fun leftoversOfAKilledRunAreSweptAtTheNextStart() = runTest {
        val (runner, dir) = runner(FakeRecorder(), FakeSpeech("x"))
        dir.mkdirs()
        File(dir, "dictation-old.m4a").writeText("stale")
        runner.start()
        assertEquals(1, dir.leftovers().size)
        assertFalse(File(dir, "dictation-old.m4a").exists())
        runner.cancel()
    }

    // N4: what leaves the device. The registry is the real one, over a gateway whose network is a counter.

    private class Stub {
        val requests = AtomicInteger()
        val client: OkHttpClient = OkHttpClient.Builder().addInterceptor { _ ->
            requests.incrementAndGet()
            throw IOException("network is off in tests")
        }.build()
    }

    private val unusedStructurer = object : Structurer {
        override suspend fun structure(input: CaptureContent): IdeaDraft = error("not used")
    }
    private val unusedReader = object : ImageReader {
        override suspend fun read(file: File, mimeType: String, lang: String?): ImageContent = error("not used")
    }
    private val unusedDecoder = object : AudioDecoder {
        override fun decode(file: File): PcmAudio = PcmAudio(ShortArray(16_000) { 8_000 }, 16_000)
    }

    private fun registry(config: FakeConfig, secrets: InMemorySecretStore, stub: Stub, onDevice: SpeechToText) = SettingsProviderRegistry(
        config, CloudGateway(stub.client, config, secrets), FakePromptLoader(), onDevice, unusedStructurer, unusedReader, unusedDecoder,
    )

    private suspend fun TestScope.dictate(registry: SettingsProviderRegistry): Pair<DictationState, File> {
        val (runner, dir) = runner(FakeRecorder(), SpeechToTextOf(registry))
        runner.start()
        runner.stop()
        // The cloud classes switch to real threads, so wait in real time until the runner is done.
        withContext(Dispatchers.Default) { withTimeout(10_000) { runner.state.first { it !is DictationState.Transcribing } } }
        return runner.state.value to dir
    }

    /** Asks the registry at call time, like the app does, so the settings of that moment apply. */
    private class SpeechToTextOf(private val registry: SettingsProviderRegistry) : SpeechToText {
        override suspend fun transcribe(audio: File, lang: String?) = registry.speechToText().transcribe(audio, lang)
    }

    @Test
    fun onDeviceModeSendsNothingAndKeepsTheKeyUnused() = runTest {
        val stub = Stub()
        val config = FakeConfig(modes = mutableMapOf(Capability.SPEECH_TO_TEXT to ProcessingMode.ON_DEVICE))
        val onDevice = FakeSpeech("Dupont")
        val registry = registry(config, InMemorySecretStore(Provider.entries.associateWith { TEST_KEY }), stub, onDevice)
        val (state, dir) = dictate(registry)
        assertEquals(DictationState.Done("Dupont"), state)
        assertEquals(1, onDevice.calls)
        assertEquals(0, stub.requests.get())
        assertTrue(dir.leftovers().isEmpty())
    }

    @Test
    fun onDeviceModeWithoutAModelFailsWithoutAnyRequest() = runTest {
        val stub = Stub()
        val config = FakeConfig(modes = mutableMapOf(Capability.SPEECH_TO_TEXT to ProcessingMode.ON_DEVICE))
        val onDevice = FakeSpeech(error = AiException.ModelNotInstalled(Capability.SPEECH_TO_TEXT))
        val (state, dir) = dictate(registry(config, InMemorySecretStore(Provider.entries.associateWith { TEST_KEY }), stub, onDevice))
        assertEquals(DictationState.Failed(DictationFailure.MODEL_MISSING), state)
        assertEquals(0, stub.requests.get())
        assertTrue(dir.leftovers().isEmpty())
    }

    @Test
    fun privacySwitchBlocksTheCloudBeforeAnyRequest() = runTest {
        for (provider in Provider.entries) {
            val stub = Stub()
            val config = FakeConfig(onDeviceOnly = true, providers = mutableMapOf(Capability.SPEECH_TO_TEXT to provider))
            val onDevice = FakeSpeech("never")
            val (state, dir) = dictate(registry(config, InMemorySecretStore(Provider.entries.associateWith { TEST_KEY }), stub, onDevice))
            assertEquals(provider.name, DictationState.Failed(DictationFailure.CLOUD_BLOCKED), state)
            assertEquals(provider.name, 0, stub.requests.get())
            assertEquals(0, onDevice.calls)
            assertTrue(dir.leftovers().isEmpty())
        }
    }

    @Test
    fun missingKeyStopsBeforeAnyRequest() = runTest {
        for (provider in Provider.entries) {
            val stub = Stub()
            val config = FakeConfig(providers = mutableMapOf(Capability.SPEECH_TO_TEXT to provider))
            val (state, dir) = dictate(registry(config, InMemorySecretStore(), stub, FakeSpeech("never")))
            assertEquals(provider.name, DictationState.Failed(DictationFailure.MISSING_KEY), state)
            assertEquals(provider.name, 0, stub.requests.get())
            assertTrue(dir.leftovers().isEmpty())
        }
    }

    @Test
    fun cloudWithAKeyReachesTheNetworkAndAFailureIsReported() = runTest {
        val stub = Stub()
        val config = FakeConfig(providers = mutableMapOf(Capability.SPEECH_TO_TEXT to Provider.OPENAI))
        val (state, dir) = dictate(registry(config, InMemorySecretStore(mapOf(Provider.OPENAI to TEST_KEY)), stub, FakeSpeech("never")))
        assertEquals(DictationState.Failed(DictationFailure.PROVIDER), state)
        assertEquals(1, stub.requests.get())
        assertTrue(dir.leftovers().isEmpty())
    }
}
