package dev.pfongkye.ideas.ui

import androidx.lifecycle.SavedStateHandle
import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.AnswerSource
import dev.pfongkye.ideas.ai.Answerer
import dev.pfongkye.ideas.ai.AskPlan
import dev.pfongkye.ideas.ai.AskProblem
import dev.pfongkye.ideas.ai.Provider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AskControllerTest {
    private val cards = listOf(
        AnswerSource("id-1", "Solar bench", "A bench with a solar panel."),
        AnswerSource("id-2", "Garden", "Tomatoes in May."),
    )

    private var plan = AskPlan(cloud = false, problem = null, needsConfirmation = false, provider = Provider.GEMINI, model = "m")
    private val retrieved = mutableListOf<Pair<String, Int>>()
    private val calls = mutableListOf<String>()
    private var confirmed = 0
    private var found: List<AnswerSource> = cards
    private var reply: suspend () -> String = { "Un banc solaire [id-1]." }

    private fun TestScope.controller(handle: SavedStateHandle = SavedStateHandle()) = AskController(
        handle = handle,
        scope = backgroundScope,
        plan = { plan },
        retrieve = { q, limit -> retrieved += q to limit; found },
        system = { "SYSTEM" },
        answerer = {
            object : Answerer {
                override suspend fun answer(system: String, user: String): String {
                    calls += user
                    return reply()
                }
            }
        },
        confirmCloud = { confirmed++ },
    )

    private fun TestScope.ask(c: AskController, question: String = "Quel banc ?") {
        c.setQuestion(question)
        c.ask()
        runCurrent()
    }

    @Test
    fun anAnswerShowsTheCitedCardsAsSources() = runTest {
        val c = controller()
        ask(c)
        val s = c.state.value
        assertEquals(AskPhase.ANSWERED, s.phase)
        assertEquals("Un banc solaire [1].", s.answer)
        assertEquals(listOf(AskSourceItem("id-1", "Solar bench")), s.sources)
        assertTrue(s.cited)
        assertEquals(2, s.consulted)
        assertTrue(calls.single().contains("### NOTE id-1: Solar bench"))
    }

    @Test
    fun onDeviceAsksForTheTopFiveAndTheCloudForMore() = runTest {
        val c = controller()
        ask(c)
        assertEquals(5, retrieved.single().second)
        plan = plan.copy(cloud = true, needsConfirmation = false)
        ask(c)
        assertEquals(12, retrieved.last().second)
    }

    @Test
    fun anUnknownCitationIsDroppedAndTheConsultedCardsAreListedInstead() = runTest {
        reply = { "Peut-être le mardi [ghost]." }
        val c = controller()
        ask(c)
        val s = c.state.value
        assertEquals(AskPhase.ANSWERED, s.phase)
        assertEquals("Peut-être le mardi.", s.answer)
        assertFalse(s.cited)
        assertEquals(listOf("id-1", "id-2"), s.sources.map { it.id })
    }

    @Test
    fun theModelSayingNoAnswerIsARefusalWithNoSource() = runTest {
        reply = { "NO_ANSWER" }
        val c = controller()
        ask(c)
        assertEquals(AskPhase.REFUSED, c.state.value.phase)
        assertTrue(c.state.value.sources.isEmpty())
    }

    @Test
    fun noMatchingCardIsARefusalWithoutCallingAnyModel() = runTest {
        found = emptyList()
        val c = controller()
        ask(c)
        assertEquals(AskPhase.REFUSED, c.state.value.phase)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun aProblemStopsBeforeAnythingIsRetrievedOrSent() = runTest {
        AskProblem.entries.forEach { problem ->
            plan = plan.copy(problem = problem)
            val c = controller()
            ask(c)
            assertEquals(AskPhase.FAILED, c.state.value.phase)
            assertEquals(AskFailure.Problem(problem), c.state.value.failure)
        }
        assertTrue(retrieved.isEmpty())
        assertTrue(calls.isEmpty())
    }

    @Test
    fun theCloudShowsWhatIsSentAndSendsNothingUntilTheUserConfirms() = runTest {
        plan = plan.copy(cloud = true, needsConfirmation = true, provider = Provider.OPENAI, model = "gpt")
        val c = controller()
        ask(c)
        val s = c.state.value
        assertEquals(AskPhase.CONFIRM, s.phase)
        assertEquals(listOf("id-1", "id-2"), s.preview!!.notes.map { it.id })
        assertEquals("Quel banc ?", s.preview.question)
        assertTrue(calls.isEmpty())
        assertEquals(0, confirmed)

        c.confirm()
        runCurrent()
        assertEquals(1, confirmed)
        assertEquals(1, calls.size)
        assertEquals(AskPhase.ANSWERED, c.state.value.phase)
    }

    @Test
    fun cancellingThePreviewSendsNothingAndConfirmsNothing() = runTest {
        plan = plan.copy(cloud = true, needsConfirmation = true)
        val c = controller()
        ask(c)
        c.cancelConfirm()
        runCurrent()
        assertEquals(AskPhase.IDLE, c.state.value.phase)
        assertEquals("Quel banc ?", c.state.value.question)
        assertTrue(calls.isEmpty())
        assertEquals(0, confirmed)
    }

    @Test
    fun theTextShownIsTheTextSent() = runTest {
        plan = plan.copy(cloud = true, needsConfirmation = true)
        val c = controller()
        ask(c)
        val shown = c.state.value.preview!!.notes.map { it.text }
        c.confirm()
        runCurrent()
        shown.forEach { assertTrue(calls.single().contains(it)) }
    }

    @Test
    fun stopCancelsTheGenerationAndKeepsTheQuestion() = runTest {
        val gate = CompletableDeferred<String>()
        reply = { gate.await() }
        val c = controller()
        ask(c)
        assertEquals(AskPhase.GENERATING, c.state.value.phase)
        assertTrue(c.state.value.busy)
        c.stop()
        runCurrent()
        assertEquals(AskPhase.STOPPED, c.state.value.phase)
        assertEquals("Quel banc ?", c.state.value.question)
        gate.complete("late [id-1]")
        runCurrent()
        assertEquals(AskPhase.STOPPED, c.state.value.phase)
    }

    @Test
    fun aFailureOfTheStepIsShownAndTheQuestionIsKept() = runTest {
        reply = { throw AiException.ModelNotInstalled(dev.pfongkye.ideas.ai.Capability.ANSWERING) }
        val c = controller()
        ask(c)
        assertEquals(AskPhase.FAILED, c.state.value.phase)
        assertTrue((c.state.value.failure as AskFailure.Ai).error is AiException.ModelNotInstalled)
        assertEquals("Quel banc ?", c.state.value.question)
    }

    @Test
    fun aSecondQuestionReplacesTheFirstAnswer() = runTest {
        val c = controller()
        ask(c)
        reply = { "NO_ANSWER" }
        ask(c, "Autre ?")
        val s = c.state.value
        assertEquals(AskPhase.REFUSED, s.phase)
        assertEquals("", s.answer)
        assertEquals(2, calls.size)
        // Only the new question is in the second message: no history is sent.
        assertFalse(calls.last().contains("Quel banc ?"))
    }

    // Saved state

    @Test
    fun theQuestionAndTheLastAnswerSurviveARestore() = runTest {
        val handle = SavedStateHandle()
        ask(controller(handle))
        val restored = controller(handle).state.value
        assertEquals(AskPhase.ANSWERED, restored.phase)
        assertEquals("Quel banc ?", restored.question)
        assertEquals("Un banc solaire [1].", restored.answer)
        assertEquals(listOf(AskSourceItem("id-1", "Solar bench")), restored.sources)
        assertTrue(restored.cited)
    }

    @Test
    fun aRefusalSurvivesARestoreAndAWorkingStateDoesNot() = runTest {
        val handle = SavedStateHandle()
        reply = { "NO_ANSWER" }
        ask(controller(handle))
        assertEquals(AskPhase.REFUSED, controller(handle).state.value.phase)

        val gate = CompletableDeferred<String>()
        val busyHandle = SavedStateHandle()
        reply = { gate.await() }
        ask(controller(busyHandle))
        val restored = controller(busyHandle).state.value
        assertEquals(AskPhase.IDLE, restored.phase)
        assertEquals("Quel banc ?", restored.question)
    }

    @Test
    fun beginReplacesTheResultAndDictationAppendsToTheQuestion() = runTest {
        val c = controller()
        ask(c)
        c.begin("Nouvelle question ?")
        assertEquals(AskPhase.IDLE, c.state.value.phase)
        assertEquals("Nouvelle question ?", c.state.value.question)
        c.appendQuestion(" et le jardin ")
        assertEquals("Nouvelle question ? et le jardin", c.state.value.question)
    }

    @Test
    fun aBlankQuestionAsksNothing() = runTest {
        val c = controller()
        ask(c, "   ")
        assertEquals(AskPhase.IDLE, c.state.value.phase)
        assertTrue(retrieved.isEmpty())
        assertNull(c.state.value.failure)
    }

    @Test
    fun theSearchFieldOffersAskForAQuestionMarkOrFiveWords() {
        assertTrue(looksLikeQuestion("quel banc ?"))
        assertTrue(looksLikeQuestion("what did I write about the solar bench"))
        assertFalse(looksLikeQuestion("solar bench"))
        assertFalse(looksLikeQuestion("quatre mots seulement ici"))
        assertFalse(looksLikeQuestion("   "))
    }
}
