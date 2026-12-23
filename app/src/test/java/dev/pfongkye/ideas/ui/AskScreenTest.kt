package dev.pfongkye.ideas.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import dev.pfongkye.ideas.ai.AnswerSource
import dev.pfongkye.ideas.ai.AskProblem
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.SpeechToText
import dev.pfongkye.ideas.ai.Transcript
import dev.pfongkye.ideas.data.CardStatus
import dev.pfongkye.ideas.pdf.voice.DictationRecorder
import dev.pfongkye.ideas.pdf.voice.DictationRunner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rUS-w360dp-h800dp-xxhdpi")
class AskScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private val actions = AskActions(
        onBack = { calls += "back" },
        onQuestion = { calls += "question:$it" },
        onAsk = { calls += "ask" },
        onStop = { calls += "stop" },
        onConfirm = { calls += "confirm" },
        onCancelConfirm = { calls += "cancel" },
        onOpenCard = { calls += "open:$it" },
        onOpenSettings = { calls += "providers" },
        onOpenModels = { calls += "models" },
        onDictate = { calls += "dictate" },
        onDictationStart = {},
        onDictationStop = {},
        onDictationCancel = {},
    )

    private val dictation = DictationRunner(
        recorder = object : DictationRecorder {
            override fun start(file: File) {}
            override fun stop(): Long? = null
            override fun level() = 0f
        },
        speech = { object : SpeechToText { override suspend fun transcribe(audio: File, lang: String?) = Transcript("", "", "") } },
        tempDir = File(System.getProperty("java.io.tmpdir"), "ask-test"),
        language = { null },
        scope = CoroutineScope(Dispatchers.Unconfined),
    )

    private fun show(state: AskUiState, fontScale: Float = 1f) = compose.setContent {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
            IdeasTheme { AskScreen(state, dictation, dictationOpen = false, actions = actions) }
        }
    }

    private val answered = AskUiState(
        question = "Quel banc ?", phase = AskPhase.ANSWERED, answer = "Un banc solaire [1].",
        sources = listOf(AskSourceItem("id-1", "Solar bench")), consulted = 2,
    )

    @Test
    fun anAnswerShowsItsCardsAndTappingOneOpensIt() {
        show(answered)
        compose.onNodeWithText("Un banc solaire [1].").assertIsDisplayed()
        compose.onNodeWithText("Cards used").assertIsDisplayed()
        compose.onNodeWithText("Solar bench").performClick()
        assertEquals(listOf("open:id-1"), calls)
    }

    @Test
    fun anUncitedAnswerSaysSoAndListsTheConsultedCards() {
        show(answered.copy(cited = false))
        compose.onNodeWithText("Cards consulted").assertIsDisplayed()
        compose.onNodeWithText("This answer does not cite any card, so check it against the cards consulted below.").assertIsDisplayed()
    }

    @Test
    fun theRefusalIsPlain() {
        show(AskUiState(question = "q", phase = AskPhase.REFUSED))
        compose.onNodeWithText("I found nothing in your notes on this subject.").assertIsDisplayed()
    }

    @Test
    fun whileWorkingTheStopButtonReplacesAskAndStops() {
        show(AskUiState(question = "q", phase = AskPhase.GENERATING, consulted = 3))
        compose.onNodeWithText("Stop").performClick()
        assertEquals(listOf("stop"), calls)
        compose.onNodeWithText("Writing the answer from 3 cards. On a phone this can take a minute. You can stop at any time.").assertIsDisplayed()
    }

    @Test
    fun askIsDisabledForABlankQuestion() {
        show(AskUiState())
        compose.onNodeWithText("Ask").assertIsNotEnabled()
        compose.onNodeWithText("Dictate").assertIsEnabled()
    }

    @Test
    fun askSendsTheQuestion() {
        show(AskUiState(question = "Quel banc ?"))
        compose.onNodeWithText("Ask").performClick()
        assertEquals(listOf("ask"), calls)
    }

    @Test
    fun theCloudPreviewShowsTheQuestionAndTheCardTextBeforeAnythingIsSent() {
        val notes = listOf(AnswerSource("id-1", "Solar bench", "A bench with a solar panel."))
        show(AskUiState(question = "Quel banc ?", phase = AskPhase.CONFIRM, preview = AskPreview(Provider.OPENAI, "gpt-x", "Quel banc ?", notes)))
        compose.onNodeWithText("What will be sent").assertIsDisplayed()
        compose.onNodeWithText("A bench with a solar panel.").assertIsDisplayed()
        assertTrue(calls.isEmpty())
        compose.onNodeWithText("Send and answer").performClick()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("confirm", "cancel"), calls)
    }

    @Test
    fun aMissingModelOffersModelsAndProviders() {
        show(AskUiState(question = "q", phase = AskPhase.FAILED, failure = AskFailure.Problem(AskProblem.NEEDS_CHOICE)))
        compose.onNodeWithText("Open AI models").performClick()
        compose.onNodeWithText("Open providers").performClick()
        assertEquals(listOf("models", "providers"), calls)
    }

    @Test
    fun everythingIsReachableAtFontScale1_3() {
        show(answered, fontScale = 1.3f)
        compose.onNodeWithText("Ask").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Solar bench").performScrollTo().assertIsDisplayed()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rUS-w800dp-h360dp-land-xxhdpi")
class AskScreenLandscapeTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theQuestionAndTheButtonsAreReachableInLandscape() {
        compose.setContent {
            IdeasTheme {
                AskScreen(
                    AskUiState(question = "Quel banc ?", phase = AskPhase.ANSWERED, answer = "Réponse", sources = listOf(AskSourceItem("a", "Titre"))),
                    DictationRunner(
                        recorder = object : DictationRecorder {
                            override fun start(file: File) {}
                            override fun stop(): Long? = null
                            override fun level() = 0f
                        },
                        speech = { object : SpeechToText { override suspend fun transcribe(audio: File, lang: String?) = Transcript("", "", "") } },
                        tempDir = File(System.getProperty("java.io.tmpdir"), "ask-test"),
                        language = { null },
                        scope = CoroutineScope(Dispatchers.Unconfined),
                    ),
                    dictationOpen = false,
                    actions = AskActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}),
                )
            }
        }
        compose.onNodeWithText("Ask").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Titre").performScrollTo().assertIsDisplayed()
    }
}
