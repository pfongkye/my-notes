package dev.pfongkye.ideas.pdf.voice

import dev.pfongkye.ideas.ai.FormFillingReadiness
import dev.pfongkye.ideas.ai.FormFiller
import dev.pfongkye.ideas.ai.ProfileAwareFormFiller
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.RawFill
import dev.pfongkye.ideas.pdf.PageRect
import dev.pfongkye.ideas.profile.Person
import dev.pfongkye.ideas.profile.PersonType
import dev.pfongkye.ideas.profile.Profile
import dev.pfongkye.ideas.profile.ProfileMatcher
import dev.pfongkye.ideas.profile.StandardFields
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** "Remplir avec mes informations" then "Compléter en parlant": the flow around the matcher, with fakes. */
@OptIn(ExperimentalCoroutinesApi::class)
class ProfileFillFlowTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val catalogue = StandardFields.parse(File("src/main/assets/${StandardFields.ASSET}").readText())
    private val profile = Profile(
        listOf(
            Person("alice", PersonType.ME, "Alice", mapOf("last_name" to "Lambert", "first_name" to "Alice")),
            Person("bruno", PersonType.PARTNER, "Bruno", mapOf("last_name" to "Lambert", "first_name" to "Bruno")),
        ),
    )

    private fun text(id: String, label: String, left: Float, top: Float) = FillTarget(
        id, 0, TargetKind.TEXT, label, rect = PageRect(left + 80, top, left + 200, top + 12), labelRect = PageRect(left, top, left + 78, top + 12),
    )

    private val form = listOf(text("p1t1", "PRÉNOM :", 40f, 100f), text("p1t2", "PRÉNOM :", 320f, 100f), text("p1t3", "ÉCOLE :", 40f, 130f))
    private val headings = listOf(SectionHeading(0, 80f, "RESPONSABLES"))

    private class Filler : ProfileAwareFormFiller {
        val people = mutableListOf<List<String>>()
        val plain = mutableListOf<List<FillTarget>>()
        var answer: (List<FillTarget>) -> List<RawFill> = { emptyList() }
        override suspend fun fill(transcript: String, targets: List<FillTarget>, language: String?): List<RawFill> {
            plain += targets
            return answer(targets)
        }

        override suspend fun fill(transcript: String, targets: List<FillTarget>, language: String?, people: List<String>): List<RawFill> {
            this.people += people
            return answer(targets)
        }
    }

    private class Plain(val seen: MutableList<String> = mutableListOf()) : FormFiller {
        override suspend fun fill(transcript: String, targets: List<FillTarget>, language: String?): List<RawFill> {
            seen += transcript
            return listOf(RawFill("p1t3", "Test", "test"))
        }
    }

    private class Rig(val flow: VoiceFillFlow, val applied: MutableList<List<ReviewItem>>)

    private fun TestScope.rig(
        filler: FormFiller,
        readiness: FormFillingReadiness = FormFillingReadiness.ReadyOnDevice,
        saved: Profile? = profile,
        texts: List<String> = listOf("l'école c'est Test"),
    ): Rig {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val runner = DictationRunner(VfRecorder(), { VfSpeech(texts.toMutableList()) }, File(tmp.root, "d"), { "fr" }, backgroundScope, io = dispatcher)
        val applied = mutableListOf<List<ReviewItem>>()
        val flow = VoiceFillFlow(
            scope = backgroundScope, dictation = runner, readiness = { readiness }, disclosure = VfDisclosure(seen = true),
            extract = { ExtractionResult.Found(form, positioned = true, headings = headings) },
            filler = { filler }, apply = { items, _ -> applied += items; ApplyReport(applied = items.size) }, language = { "fr" },
            profile = { saved }, matcher = ProfileMatcher(catalogue),
        )
        return Rig(flow, applied)
    }

    private fun Rig.review() = (flow.state.value as VoiceFillState.Review)

    @Test
    fun theProfileFillsFirstWithoutAnyModelCall() = runTest {
        val filler = Filler()
        val r = rig(filler, readiness = FormFillingReadiness.ReadyCloud(Provider.GEMINI))
        r.flow.beginProfile()
        runCurrent()
        val review = r.review()
        assertEquals(listOf("Alice", "Bruno"), review.review.items.map { it.value })
        assertEquals(listOf("Alice", "Bruno"), review.review.items.map { it.source!!.person })
        assertEquals(listOf("Alice", "Bruno"), review.profile!!.parents)
        assertTrue(review.profile!!.cloudStep)
        assertTrue(filler.plain.isEmpty() && filler.people.isEmpty())
        r.flow.applyReview()
        runCurrent()
        assertEquals(2, r.applied.single().size)
        assertTrue(r.flow.state.value is VoiceFillState.Done)
    }

    @Test
    fun swappingTheParentsSwapsTheColumnsAndKeepsTheReviewOpen() = runTest {
        val r = rig(Filler())
        r.flow.beginProfile()
        runCurrent()
        r.flow.swapParents()
        assertEquals(listOf("Bruno", "Alice"), r.review().review.items.map { it.value })
        assertEquals(listOf("Bruno", "Alice"), r.review().profile!!.parents)
    }

    @Test
    fun nothingMatchingEndsWithAMessageAndNoCall() = runTest {
        val filler = Filler()
        val r = rig(filler, saved = Profile(listOf(Person("x", PersonType.ME, "X", mapOf("caf_number" to "1")))))
        r.flow.beginProfile()
        runCurrent()
        assertEquals(VoiceFillState.Failed(FillFailure.NO_PROFILE_MATCH, retry = false), r.flow.state.value)
        assertEquals(0, filler.plain.size + filler.people.size)
    }

    @Test
    fun noProfileGivesTheSameMessage() = runTest {
        val r = rig(Filler(), saved = null)
        r.flow.beginProfile()
        runCurrent()
        assertEquals(VoiceFillState.Failed(FillFailure.NO_PROFILE_MATCH, retry = false), r.flow.state.value)
    }

    private fun TestScope.speak(r: Rig) {
        r.flow.beginProfile()
        runCurrent()
        r.flow.speakTheRest()
        r.flow.startRecording()
        advanceTimeBy(500)
        r.flow.stopRecording()
        runCurrent()
        r.flow.fill()
        runCurrent()
    }

    @Test
    fun speakingCompletesAndASavedValueStaysTheDefaultOfAConflict() = runTest {
        val filler = Filler().apply { answer = { listOf(RawFill("p1t3", "Test", "test"), RawFill("p1t1", "Alicia", "alicia")) } }
        val r = rig(filler, texts = listOf("l'école c'est Test, Alicia"))
        speak(r)
        val items = r.review().review.items
        assertEquals(listOf("p1t1", "p1t2", "p1t3"), items.map { it.id })
        // The saved value is selected, with the spoken one next to it.
        assertEquals("Alice", items[0].value)
        assertNotNull(items[0].source)
        assertEquals("Alicia", items[0].other!!.value)
        assertEquals("alicia", items[0].other!!.quote)
        assertEquals("Test", items[2].value)
        assertNull(items[2].source)
        assertNull(items[2].other)
        // Apply all writes the saved value of the conflict, one value per field, in one batch.
        r.flow.applyReview()
        runCurrent()
        assertEquals(listOf("Alice", "Bruno", "Test"), r.applied.single().map { it.value })
    }

    @Test
    fun choosingTheSpokenValueWritesItInsteadOfTheSavedOne() = runTest {
        val filler = Filler().apply { answer = { listOf(RawFill("p1t1", "Alicia", "alicia")) } }
        val r = rig(filler, texts = listOf("Alicia"))
        speak(r)
        r.flow.review(ReviewAction.Choose("p1t1", ReviewPick.SPOKEN))
        assertEquals(2, r.review().review.acceptedCount)
        r.flow.applyReview()
        runCurrent()
        assertEquals(1, r.applied.size)
        assertEquals(listOf("Alicia", "Bruno"), r.applied.single().map { it.value })
    }

    @Test
    fun ignoringAConflictLeavesTheFieldEmpty() = runTest {
        val filler = Filler().apply { answer = { listOf(RawFill("p1t1", "Alicia", "alicia")) } }
        val r = rig(filler, texts = listOf("Alicia"))
        speak(r)
        r.flow.review(ReviewAction.Choose("p1t1", ReviewPick.IGNORE))
        r.flow.applyReview()
        runCurrent()
        assertEquals(listOf("Bruno"), r.applied.single().map { it.value })
    }

    @Test
    fun theSameValueSaidIsNotAConflict() = runTest {
        val filler = Filler().apply { answer = { listOf(RawFill("p1t1", "alice", "alice")) } }
        val r = rig(filler, texts = listOf("alice"))
        speak(r)
        val first = r.review().review.items[0]
        assertNull(first.other)
        assertEquals("Alice", first.value)
        assertNotNull(first.source)
    }

    @Test
    fun onDeviceStepGetsNamesAndRolesOnly() = runTest {
        val filler = Filler().apply { answer = { emptyList() } }
        val r = rig(filler, readiness = FormFillingReadiness.ReadyOnDevice)
        r.flow.beginProfile()
        runCurrent()
        r.flow.speakTheRest()
        r.flow.startRecording(); advanceTimeBy(500); r.flow.stopRecording(); runCurrent()
        r.flow.fill()
        runCurrent()
        assertEquals(listOf("Alice (me)", "Bruno (adult)"), filler.people.first())
        assertTrue(filler.people.flatten().none { it.contains("Lambert") })
    }

    @Test
    fun aCloudStepGetsNothingFromTheProfileEvenWhenItIsAwareOfPeople() = runTest {
        val filler = Filler().apply { answer = { emptyList() } }
        val r = rig(filler, readiness = FormFillingReadiness.ReadyCloud(Provider.OPENAI))
        r.flow.beginProfile()
        runCurrent()
        r.flow.speakTheRest()
        r.flow.startRecording(); advanceTimeBy(500); r.flow.stopRecording(); runCurrent()
        r.flow.fill()
        runCurrent()
        assertTrue(filler.people.isEmpty())
        assertEquals(1, filler.plain.size)
        assertFalse(filler.plain.flatten().any { it.current.isNotEmpty() })
    }

    @Test
    fun cancellingTheRecordingGoesBackToTheReview() = runTest {
        val r = rig(Filler())
        r.flow.beginProfile()
        runCurrent()
        r.flow.speakTheRest()
        assertTrue(r.flow.state.value is VoiceFillState.Listening)
        r.flow.cancelRecording()
        assertEquals(2, r.review().review.items.size)
        r.flow.cancel()
        assertEquals(VoiceFillState.Idle, r.flow.state.value)
    }
}
