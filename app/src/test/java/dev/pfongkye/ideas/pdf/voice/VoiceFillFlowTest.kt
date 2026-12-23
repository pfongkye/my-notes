package dev.pfongkye.ideas.pdf.voice

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.FormFillingReadiness
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.RawFill
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceFillFlowTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val targets = listOf(textTarget("p1t1", "Nom"), groupTarget("p1t2", "Sexe", listOf("Garçon", "Fille")))
    private val said = "nom martin fille"

    private class Fixture(
        val flow: VoiceFillFlow,
        val filler: VfFiller,
        val speech: VfSpeech,
        val disclosure: VfDisclosure,
        val dir: File,
        val extractCalls: IntArray,
        val applied: MutableList<Pair<List<ReviewItem>, List<FillTarget>>>,
    ) {
        val state get() = flow.state.value
        fun leftovers() = dir.listFiles()?.toList().orEmpty()
    }

    private fun TestScope.fixture(
        readiness: FormFillingReadiness = FormFillingReadiness.ReadyOnDevice,
        extraction: ExtractionResult = ExtractionResult.Found(targets, positioned = true),
        texts: List<String> = listOf(said),
        hangSpeech: Boolean = false,
        disclosure: VfDisclosure = VfDisclosure(),
        filler: VfFiller = VfFiller(),
        applyError: Exception? = null,
    ): Fixture {
        val dir = File(tmp.root, "dictation")
        val speech = VfSpeech(texts.toMutableList(), hangSpeech)
        val scope: CoroutineScope = backgroundScope
        val dispatcher = StandardTestDispatcher(testScheduler)
        val runner = DictationRunner(VfRecorder(), { speech }, dir, { "fr" }, scope, io = dispatcher)
        val extractCalls = IntArray(1)
        val applied = mutableListOf<Pair<List<ReviewItem>, List<FillTarget>>>()
        val flow = VoiceFillFlow(
            scope = scope,
            dictation = runner,
            readiness = { readiness },
            disclosure = disclosure,
            extract = { extractCalls[0]++; extraction },
            filler = { filler },
            apply = { items, all ->
                applyError?.let { throw it }
                applied += items to all
                ApplyReport(applied = items.size)
            },
            language = { "fr" },
        )
        return Fixture(flow, filler, speech, disclosure, dir, extractCalls, applied)
    }

    private fun TestScope.say(f: Fixture) {
        f.flow.startRecording()
        advanceTimeBy(500)
        f.flow.stopRecording()
        runCurrent()
    }

    private fun answerAll(targets: List<FillTarget>) = targets.mapNotNull {
        when (it.id) {
            "p1t1" -> RawFill("p1t1", "Martin", "nom martin")
            "p1t2" -> RawFill("p1t2", "Fille", "fille")
            else -> null
        }
    }

    @Test
    fun theWholeFlowWorksWithFakes() = runTest {
        val f = fixture(filler = VfFiller(answer = ::answerAll))
        f.flow.begin()
        runCurrent()
        assertEquals(VoiceFillState.Listening(emptyList()), f.state)
        say(f)
        val heard = f.state as VoiceFillState.Heard
        assertEquals(1, heard.statements.size)
        f.flow.fill()
        runCurrent()
        val review = (f.state as VoiceFillState.Review).review
        assertEquals(listOf("Martin", "Fille"), review.items.map { it.value })
        assertEquals(listOf(true, true), review.items.map { it.accepted })
        assertEquals(1, f.filler.chunks.size)
        f.flow.applyReview()
        runCurrent()
        assertEquals(VoiceFillState.Done(ApplyReport(applied = 2)), f.state)
        assertEquals(2, f.applied.single().first.size)
        assertEquals(targets, f.applied.single().second)
        assertTrue("temp audio gone", f.leftovers().isEmpty())
        f.flow.dismiss()
        assertEquals(VoiceFillState.Idle, f.state)
    }

    @Test
    fun severalStatementsAreSentTogetherInOrder() = runTest {
        val f = fixture(texts = listOf("nom martin", "fille"), filler = VfFiller(answer = ::answerAll))
        f.flow.begin()
        runCurrent()
        say(f)
        f.flow.addStatement()
        assertEquals(1, (f.state as VoiceFillState.Listening).statements.size)
        say(f)
        val statements = (f.state as VoiceFillState.Heard).statements
        assertEquals(2, statements.size)
        f.flow.fill()
        runCurrent()
        assertEquals(statements.joinToString("\n"), f.filler.transcripts.single())
        assertTrue(f.state is VoiceFillState.Review)
    }

    @Test
    fun noModelAsksTheUserToChooseAndNothingIsRead() = runTest {
        for (
            (readiness, prompt) in listOf(
                FormFillingReadiness.NeedsChoice to FillPrompt.NeedsChoice,
                FormFillingReadiness.ModelMissing to FillPrompt.ModelMissing,
                FormFillingReadiness.PrivacyBlocked to FillPrompt.PrivacyBlocked,
                FormFillingReadiness.MissingKey(Provider.OPENAI) to FillPrompt.MissingKey(Provider.OPENAI),
            )
        ) {
            val f = fixture(readiness = readiness)
            f.flow.begin()
            runCurrent()
            assertEquals(VoiceFillState.Choose(prompt), f.state)
            assertEquals("the form is not read", 0, f.extractCalls[0])
            assertEquals(0, f.filler.chunks.size)
            f.flow.cancel()
            assertEquals(VoiceFillState.Idle, f.state)
        }
    }

    @Test
    fun theFirstCloudRunShowsTheNoticeBeforeAnythingElse() = runTest {
        val f = fixture(readiness = FormFillingReadiness.ReadyCloud(Provider.GEMINI), filler = VfFiller(answer = ::answerAll))
        f.flow.begin()
        runCurrent()
        assertEquals(VoiceFillState.Disclosure(Provider.GEMINI), f.state)
        assertEquals(0, f.extractCalls[0])
        assertEquals(0, f.disclosure.marked)
        f.flow.acceptDisclosure()
        runCurrent()
        assertEquals(1, f.disclosure.marked)
        assertTrue(f.state is VoiceFillState.Listening)
    }

    @Test
    fun cancellingTheNoticeSendsNothingAndKeepsItDue() = runTest {
        val f = fixture(readiness = FormFillingReadiness.ReadyCloud(Provider.GEMINI))
        f.flow.begin()
        f.flow.cancel()
        assertEquals(VoiceFillState.Idle, f.state)
        assertFalse(f.disclosure.seen)
        assertEquals(0, f.filler.chunks.size)
    }

    @Test
    fun theNoticeIsNotShownAgainOnceSeen() = runTest {
        val f = fixture(readiness = FormFillingReadiness.ReadyCloud(Provider.GEMINI), disclosure = VfDisclosure(seen = true))
        f.flow.begin()
        runCurrent()
        assertTrue(f.state is VoiceFillState.Listening)
    }

    @Test
    fun aNoticeSeenForOneProviderIsDueAgainForAnother() = runTest {
        val f = fixture(readiness = FormFillingReadiness.ReadyCloud(Provider.OPENROUTER), disclosure = VfDisclosure(initial = setOf(Provider.GEMINI)))
        f.flow.begin()
        runCurrent()
        assertEquals(VoiceFillState.Disclosure(Provider.OPENROUTER), f.state)
        assertEquals(0, f.extractCalls[0])
        f.flow.acceptDisclosure()
        assertEquals(setOf(Provider.GEMINI, Provider.OPENROUTER), f.disclosure.providers)
    }

    @Test
    fun theCloudBlockedAtTheStepIsAFailureAndNothingIsRetried() = runTest {
        val f = fixture(filler = VfFiller(error = AiException.CloudBlocked("on-device only")))
        f.flow.begin()
        runCurrent()
        say(f)
        f.flow.fill()
        runCurrent()
        assertEquals(VoiceFillState.Failed(FillFailure.CLOUD_BLOCKED, retry = false), f.state)
        assertEquals(1, f.filler.chunks.size)
    }

    @Test
    fun aScannedPdfOffersDictationOnly() = runTest {
        val f = fixture(extraction = ExtractionResult.NoTextLayer)
        f.flow.begin()
        runCurrent()
        assertEquals(VoiceFillState.DictationOnly(DictationOnlyReason.SCANNED), f.state)
        assertEquals(0, f.filler.chunks.size)
        assertEquals(0, f.speech.calls)
    }

    @Test
    fun aTextWithoutFieldsOffersDictationToo() = runTest {
        val f = fixture(extraction = ExtractionResult.NoTargets)
        f.flow.begin()
        runCurrent()
        assertEquals(VoiceFillState.DictationOnly(DictationOnlyReason.NO_FIELDS), f.state)
    }

    @Test
    fun progressIsReportedPerChunkOfFields() = runTest {
        val two = listOf(textTarget("p1t1", "Nom"), textTarget("p2t1", "Prénom", page = 1))
        val seen = mutableListOf<VoiceFillState>()
        lateinit var f: Fixture
        val filler = VfFiller(answer = { emptyList() })
        filler.onCall = { seen += f.state }
        f = fixture(extraction = ExtractionResult.Found(two, true), filler = filler)
        f.flow.begin()
        runCurrent()
        say(f)
        f.flow.fill()
        runCurrent()
        assertEquals(listOf(VoiceFillState.Filling(0, 2), VoiceFillState.Filling(1, 2)), seen)
        assertEquals(VoiceFillState.Failed(FillFailure.NOTHING_TO_FILL, retry = true), f.state)
    }

    @Test
    fun cancelDuringFillingStopsTheCallAndForgetsEverything() = runTest {
        var cancelled = false
        val filler = VfFiller()
        filler.onCall = {
            try {
                awaitCancellation()
            } catch (e: kotlinx.coroutines.CancellationException) {
                cancelled = true
                throw e
            }
        }
        val f = fixture(filler = filler)
        f.flow.begin()
        runCurrent()
        say(f)
        f.flow.fill()
        runCurrent()
        assertTrue(f.state is VoiceFillState.Filling)
        f.flow.cancel()
        runCurrent()
        assertTrue("the model call was cancelled", cancelled)
        assertEquals(VoiceFillState.Idle, f.state)
        assertTrue(f.leftovers().isEmpty())
        // Nothing is left to fill again.
        f.flow.fill()
        assertEquals(VoiceFillState.Idle, f.state)
        assertEquals(0, f.applied.size)
    }

    @Test
    fun cancelDuringTranscriptionDeletesTheAudio() = runTest {
        val f = fixture(hangSpeech = true)
        f.flow.begin()
        runCurrent()
        f.flow.startRecording()
        advanceTimeBy(500)
        assertEquals(1, f.leftovers().size)
        f.flow.stopRecording()
        runCurrent()
        assertEquals(DictationState.Transcribing, f.flow.dictationState.value)
        f.flow.cancel()
        runCurrent()
        assertEquals(VoiceFillState.Idle, f.state)
        assertEquals(DictationState.Idle, f.flow.dictationState.value)
        assertTrue("temp audio deleted", f.leftovers().isEmpty())
    }

    @Test
    fun cancelDuringRecordingDeletesTheAudio() = runTest {
        val f = fixture()
        f.flow.begin()
        runCurrent()
        f.flow.startRecording()
        assertEquals(1, f.leftovers().size)
        f.flow.cancelRecording()
        assertEquals(VoiceFillState.Idle, f.state)
        assertTrue(f.leftovers().isEmpty())
    }

    @Test
    fun closingTheSheetAfterAFirstStatementKeepsIt() = runTest {
        val f = fixture(texts = listOf("nom martin", "x"))
        f.flow.begin()
        runCurrent()
        say(f)
        f.flow.addStatement()
        f.flow.startRecording()
        f.flow.cancelRecording()
        assertEquals(1, (f.state as VoiceFillState.Heard).statements.size)
        assertTrue(f.leftovers().isEmpty())
    }

    @Test
    fun aProviderFailureCanBeRetriedWithTheSameStatements() = runTest {
        val filler = VfFiller(answer = ::answerAll, error = AiException.Network(IOException("down")))
        val f = fixture(filler = filler)
        f.flow.begin()
        runCurrent()
        say(f)
        f.flow.fill()
        runCurrent()
        assertEquals(VoiceFillState.Failed(FillFailure.PROVIDER, retry = true), f.state)
        filler.error = null
        f.flow.fill()
        runCurrent()
        assertTrue(f.state is VoiceFillState.Review)
        assertEquals(2, filler.transcripts.size)
        assertEquals(filler.transcripts[0], filler.transcripts[1])
    }

    @Test
    fun onlyAcceptedValuesAreApplied() = runTest {
        // "léa martin" is said as "martin léa": same words, other order, so it is flagged.
        val filler = VfFiller(answer = { listOf(RawFill("p1t1", "Léa Martin", "martin léa"), RawFill("p1t2", "Fille", "fille")) })
        val f = fixture(texts = listOf("martin léa fille"), filler = filler)
        f.flow.begin()
        runCurrent()
        say(f)
        f.flow.fill()
        runCurrent()
        val review = (f.state as VoiceFillState.Review).review
        assertEquals(listOf(false, true), review.items.map { it.accepted })
        assertTrue(review.items[0].flagged)
        f.flow.applyReview()
        runCurrent()
        assertEquals(listOf("p1t2"), f.applied.single().first.map { it.id })
    }

    @Test
    fun applyAllAppliesOnlyTheUnflagged() = runTest {
        val filler = VfFiller(answer = { listOf(RawFill("p1t1", "Léa Martin", "martin léa"), RawFill("p1t2", "Fille", "fille")) })
        val f = fixture(texts = listOf("martin léa fille"), filler = filler)
        f.flow.begin()
        runCurrent()
        say(f)
        f.flow.fill()
        runCurrent()
        f.flow.review(ReviewAction.AcceptAll)
        f.flow.applyReview()
        runCurrent()
        assertEquals(listOf("p1t2"), f.applied.single().first.map { it.id })
    }

    @Test
    fun nothingAcceptedAppliesNothing() = runTest {
        val f = fixture(filler = VfFiller(answer = ::answerAll))
        f.flow.begin()
        runCurrent()
        say(f)
        f.flow.fill()
        runCurrent()
        (f.state as VoiceFillState.Review).review.items.forEach { f.flow.review(ReviewAction.Toggle(it.id)) }
        f.flow.applyReview()
        runCurrent()
        assertTrue(f.state is VoiceFillState.Review)
        assertEquals(0, f.applied.size)
    }

    @Test
    fun aFailedApplyIsReportedAndForgotten() = runTest {
        val f = fixture(filler = VfFiller(answer = ::answerAll), applyError = IllegalStateException("boom"))
        f.flow.begin()
        runCurrent()
        say(f)
        f.flow.fill()
        runCurrent()
        f.flow.applyReview()
        runCurrent()
        assertEquals(VoiceFillState.Failed(FillFailure.APPLY_FAILED, retry = false), f.state)
        f.flow.fill()
        assertNotNull(f.state)
        assertEquals(1, f.filler.chunks.size)
    }

    @Test
    fun beginIsIgnoredWhileARunIsOpen() = runTest {
        val f = fixture()
        f.flow.begin()
        runCurrent()
        f.flow.begin()
        runCurrent()
        assertEquals(1, f.extractCalls[0])
    }

    @Test
    fun failuresMapToMessages() {
        assertEquals(FillFailure.MODEL_MISSING, VoiceFillFlow.failureOf(AiException.ModelNotInstalled(dev.pfongkye.ideas.ai.Capability.FORM_FILLING)))
        assertEquals(FillFailure.TOO_LONG, VoiceFillFlow.failureOf(AiException.OnDeviceInputTooLong()))
        assertEquals(FillFailure.DEVICE_BUSY, VoiceFillFlow.failureOf(AiException.OnDeviceBusy()))
        assertEquals(FillFailure.UNREADABLE, VoiceFillFlow.failureOf(AiException.InvalidOutput("x")))
    }
}
