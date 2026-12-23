package dev.pfongkye.ideas.ai

import dev.pfongkye.ideas.ai.ondevice.TokenBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The user message of Ask my ideas (budget), the reading of the reply (citations, refusal) and the decision to run. */
class AnswerPromptTest {
    private fun card(id: String, chars: Int, title: String = "Title $id") = AnswerSource(id, title, "x".repeat(chars))

    @Test
    fun onDeviceKeepsTheTopFiveCardsOnly() {
        val cards = (1..9).map { card("c$it", 100) }
        val request = AnswerPrompt.build("question?", cards, AnswerLimits(AnswerLimits.ON_DEVICE_CARDS, 10_000))
        assertEquals(listOf("c1", "c2", "c3", "c4", "c5"), request.notes.map { it.id })
        assertFalse(request.user.contains("c6"))
    }

    @Test
    fun cloudTakesMoreCardsButStillNotTheLibrary() {
        val cards = (1..40).map { card("c$it", 100) }
        val request = AnswerPrompt.build("q", cards, AnswerLimits.cloud)
        assertEquals(AnswerLimits.CLOUD_CARDS, request.notes.size)
        assertTrue(AnswerLimits.CLOUD_CARDS > AnswerLimits.ON_DEVICE_CARDS)
    }

    @Test
    fun theNotesStayInsideTheOnDeviceTokenBudget() {
        val system = "s".repeat(900)
        val question = "Quelle était l'idée du banc solaire ?"
        val limits = AnswerLimits.onDevice(system.length, question)
        // Five long cards: far more text than the window can hold.
        val request = AnswerPrompt.build(question, (1..5).map { card("c$it", 20_000) }, limits)
        val total = system.length + request.user.length
        val tokens = TokenBudget.estimateTokens(total)
        assertTrue("$tokens tokens", tokens + TokenBudget.OUTPUT_TOKENS + TokenBudget.MARGIN_TOKENS <= TokenBudget.CONTEXT_TOKENS)
        assertEquals(5, request.notes.size)
        assertTrue(request.notes.all { it.text.endsWith("...") })
    }

    @Test
    fun aShortCardKeepsAllItsTextAndLeavesRoomToTheNext() {
        val cards = listOf(card("a", 50), card("b", 5_000))
        val request = AnswerPrompt.build("q", cards, AnswerLimits(5, 2_000))
        assertEquals(50, request.notes[0].text.length)
        assertTrue(request.notes[1].text.length > 1_000)
        assertTrue(request.notes[1].text.endsWith("..."))
        assertTrue(request.user.length < 2_000 + 200)
    }

    @Test
    fun aCardWithNoRoomLeftIsLeftOutAndABlankCardIsSkipped() {
        val cards = listOf(card("a", 0, title = ""), card("b", 5_000), card("b", 10))
        val request = AnswerPrompt.build("q", cards, AnswerLimits(5, 60))
        assertTrue(request.notes.isEmpty())
    }

    @Test
    fun theQuestionIsClippedAndTheMessageHasOnlyTheNotesAndTheQuestion() {
        val request = AnswerPrompt.build("q".repeat(5_000), listOf(card("a", 10)), AnswerLimits(5, 5_000))
        assertEquals(AnswerPrompt.MAX_QUESTION_CHARS, request.question.length)
        assertTrue(request.user.startsWith("## NOTES"))
        assertTrue(request.user.contains("### NOTE a: Title a"))
        assertTrue(request.user.contains("## QUESTION"))
    }

    // Reading the reply

    private val known = setOf("id-1", "id-2", "id-3")

    @Test
    fun knownCitationsBecomeNumbersInOrderOfFirstUse() {
        val outcome = AnswerPrompt.parse("Le banc charge les téléphones [id-2]. Il s'allume la nuit [id-1, id-2].", known) as AnswerOutcome.Answer
        assertEquals("Le banc charge les téléphones [1]. Il s'allume la nuit [2][1].", outcome.text)
        assertEquals(listOf("id-2", "id-1"), outcome.cited)
    }

    @Test
    fun unknownIdsAreDroppedAndNeverShown() {
        val outcome = AnswerPrompt.parse("Réponse [made-up] suite [id-3, ghost] fin [id=id-3].", known) as AnswerOutcome.Answer
        assertEquals(listOf("id-3"), outcome.cited)
        assertFalse(outcome.text.contains("made-up"))
        assertFalse(outcome.text.contains("ghost"))
        assertEquals("Réponse suite [1] fin [1].", outcome.text)
    }

    @Test
    fun anAnswerWithoutAnyKnownCitationHasNoCitedCard() {
        val outcome = AnswerPrompt.parse("Probablement le mardi [zzz].", known) as AnswerOutcome.Answer
        assertTrue(outcome.cited.isEmpty())
        assertEquals("Probablement le mardi.", outcome.text)
    }

    @Test
    fun theSentinelIsARefusalInAnyCaseOrQuoting() {
        listOf("NO_ANSWER", " no_answer. ", "\"NO_ANSWER\"", "NO_ANSWER\n\nje ne sais pas", "", "   ").forEach {
            assertEquals(it, AnswerOutcome.Refusal, AnswerPrompt.parse(it, known))
        }
    }

    @Test
    fun aReplyMadeOnlyOfUnknownCitationsIsARefusal() {
        assertEquals(AnswerOutcome.Refusal, AnswerPrompt.parse("[ghost]", known))
    }

    // Deciding to run

    private fun config(mode: ProcessingMode, privacy: Boolean = false) =
        FakeConfig(onDeviceOnly = privacy, modes = mutableMapOf(Capability.ANSWERING to mode))

    @Test
    fun onDeviceRunsWhenAModelIsInstalled() {
        val plan = AskPlan.of(config(ProcessingMode.ON_DEVICE), chosen = false, confirmed = null, onDeviceInstalled = true, hasKey = { false })
        assertNull(plan.problem)
        assertFalse(plan.cloud)
        assertFalse(plan.needsConfirmation)
    }

    @Test
    fun onDeviceWithoutAModelNeedsAChoiceUntilTheUserChose() {
        val c = config(ProcessingMode.ON_DEVICE)
        assertEquals(AskProblem.NEEDS_CHOICE, AskPlan.of(c, chosen = false, confirmed = null, onDeviceInstalled = false, hasKey = { true }).problem)
        assertEquals(AskProblem.MODEL_MISSING, AskPlan.of(c, chosen = true, confirmed = null, onDeviceInstalled = false, hasKey = { true }).problem)
    }

    @Test
    fun cloudIsBlockedByThePrivacySwitchAndByAMissingKey() {
        assertEquals(AskProblem.BLOCKED_BY_PRIVACY, AskPlan.of(config(ProcessingMode.CLOUD, privacy = true), true, null, true) { true }.problem)
        assertEquals(AskProblem.MISSING_KEY, AskPlan.of(config(ProcessingMode.CLOUD), true, null, true) { false }.problem)
    }

    @Test
    fun cloudAsksForConfirmationUntilTheSameProviderAndModelWasConfirmed() {
        val c = config(ProcessingMode.CLOUD)
        assertTrue(AskPlan.of(c, true, null, false) { true }.needsConfirmation)
        val signature = AnsweringConsent.signature(c)
        assertFalse(AskPlan.of(c, true, signature, false) { true }.needsConfirmation)
        c.models[Capability.ANSWERING to Provider.GEMINI] = "another-model"
        assertTrue(AskPlan.of(c, true, signature, false) { true }.needsConfirmation)
        c.providers[Capability.ANSWERING] = Provider.OPENAI
        assertTrue(AskPlan.of(c, true, signature, false) { true }.needsConfirmation)
    }
}
