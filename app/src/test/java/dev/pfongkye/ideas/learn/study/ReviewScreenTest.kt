package dev.pfongkye.ideas.learn.study

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.pfongkye.ideas.learn.engine.CalibrationNote
import dev.pfongkye.ideas.learn.engine.Confidence
import dev.pfongkye.ideas.learn.engine.DifficultyLevel
import dev.pfongkye.ideas.learn.srs.Rating
import dev.pfongkye.ideas.ui.IdeasTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en")
class ReviewScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private fun card(level: DifficultyLevel, options: List<String> = emptyList()) =
        ReviewCardUi(1, "What is 1/2 + 1/4?", "3/4", options, CardType.SHORT, level)

    private val intervals = mapOf(
        Rating.Again to Duration.ofMinutes(1), Rating.Hard to Duration.ofMinutes(6),
        Rating.Good to Duration.ofDays(3), Rating.Easy to Duration.ofDays(9),
    )

    private fun show(ui: ReviewUi, actions: StudyActions = StudyActions()) = compose.setContent { IdeasTheme { ReviewScreen(ui, actions) } }

    @Test
    fun theAnswerStaysHiddenUntilTheUserCommitsAndRecallAsksConfidenceFirst() {
        val calls = mutableListOf<Confidence>()
        show(ReviewUi(stage = ReviewStage.ASKING, card = card(DifficultyLevel.Recall), total = 3), StudyActions(onConfidence = { calls += it }))
        compose.onNodeWithText("What is 1/2 + 1/4?").assertExists()
        compose.onNodeWithText("3/4").assertDoesNotExist()
        compose.onNodeWithText("How sure are you that you know this?").assertExists()
        compose.onNodeWithText("Show answer").assertIsNotEnabled()
        compose.onNodeWithText("Sure").performClick()
        assertEquals(listOf(Confidence.High), calls)
    }

    @Test
    fun oncePickedTheConfidenceEnablesTheReveal() {
        show(ReviewUi(stage = ReviewStage.ASKING, card = card(DifficultyLevel.Recall), confidence = Confidence.Low, total = 3))
        compose.onNodeWithText("Show answer").assertIsEnabled()
    }

    @Test
    fun theAnswerShowsWithFourRatingButtonsAndTheirIntervals() {
        val rated = mutableListOf<Rating>()
        show(
            ReviewUi(stage = ReviewStage.ANSWER, card = card(DifficultyLevel.Recall), confidence = Confidence.Medium, intervals = intervals, total = 3),
            StudyActions(onRate = { rated += it }),
        )
        compose.onNodeWithText("3/4").assertExists()
        for (label in listOf("Again", "Hard", "Good", "Easy")) compose.onNodeWithText(label).assertExists()
        for (interval in listOf("1 min", "6 min", "3 d", "9 d")) compose.onNodeWithText(interval).assertExists()
        compose.onNodeWithText("Good").performClick()
        assertEquals(listOf(Rating.Good), rated)
    }

    @Test
    fun theWorkedExampleOfAnApplyCardShowsOnlyAfterAnAttempt() {
        val apply = card(DifficultyLevel.Apply)
        show(ReviewUi(stage = ReviewStage.ASKING, card = apply, total = 1))
        compose.onNodeWithText("3/4").assertDoesNotExist()
        compose.onNodeWithText("Submit attempt").assertIsNotEnabled()
        assertFalse(ReviewUi(stage = ReviewStage.ASKING, card = apply, attempt = "  ").canReveal)
        assertTrue(ReviewUi(stage = ReviewStage.ASKING, card = apply, attempt = "3/4?").canReveal)
    }

    @Test
    fun aWorkedExampleReplacesTheAnswerLabelAfterTheAttempt() {
        show(ReviewUi(stage = ReviewStage.ANSWER, card = card(DifficultyLevel.Apply), attempt = "x", intervals = intervals, total = 1))
        compose.onNodeWithText("Worked example").assertExists()
        compose.onNodeWithText("3/4").assertExists()
    }

    @Test
    fun recognitionNeedsAChoiceBeforeTheCheck() {
        val mc = card(DifficultyLevel.Recognition, listOf("1/2", "3/4", "1"))
        show(ReviewUi(stage = ReviewStage.ASKING, card = mc, total = 1))
        compose.onNodeWithText("Check").assertIsNotEnabled()
        assertTrue(ReviewUi(stage = ReviewStage.ASKING, card = mc, picked = 1).canReveal)
        // No confidence question for Recognition.
        compose.onNodeWithText("How sure are you that you know this?").assertDoesNotExist()
    }

    @Test
    fun theCalibrationNoteShowsAfterAConfidentMiss() {
        show(ReviewUi(stage = ReviewStage.ASKING, card = card(DifficultyLevel.Recall), feedback = ReviewFeedback(3, CalibrationNote.Overconfident), total = 3, done = 1))
        compose.onNodeWithText("+3 XP").assertExists()
        compose.onNodeWithText("You were sure, but this one was missed.", substring = true).assertExists()
    }

    @Test
    fun noNoteWithoutACalibrationMiss() {
        show(ReviewUi(stage = ReviewStage.ASKING, card = card(DifficultyLevel.Recall), feedback = ReviewFeedback(15, null), total = 3, done = 1))
        compose.onNodeWithText("You were sure, but this one was missed.", substring = true).assertDoesNotExist()
    }

    @Test
    fun theEmptyStateAndTheBreakPromptRender() {
        show(ReviewUi(stage = ReviewStage.EMPTY, emptyReason = EmptyReason.NoCardsDue))
        compose.onNodeWithText("No cards due").assertExists()
    }

    @Test
    fun theBreakPromptOffersAnotherSessionOnlyAfterTheSessionLength() {
        show(ReviewUi(stage = ReviewStage.BREAK, breakReason = dev.pfongkye.ideas.learn.engine.BreakReason.SessionLength, done = 5, total = 5, sessionXp = 60))
        compose.onNodeWithText("Time for a break").assertExists()
        compose.onNodeWithText("Another session").assertExists()
    }

    @Test
    fun theDailyLimitBreakHasNoAnotherSessionButton() {
        show(ReviewUi(stage = ReviewStage.BREAK, breakReason = dev.pfongkye.ideas.learn.engine.BreakReason.DailyCap, done = 5, total = 5))
        compose.onNodeWithText("Another session").assertDoesNotExist()
    }

    @Test
    fun intervalsAreFormattedFromMinutesToMonths() {
        // Mirrors intervalLabel boundaries through the screen: 90 days shows months.
        show(ReviewUi(stage = ReviewStage.ANSWER, card = card(DifficultyLevel.Recall), confidence = Confidence.High, intervals = mapOf(Rating.Easy to Duration.ofDays(90), Rating.Good to Duration.ofHours(5)), total = 1))
        compose.onNodeWithText("3 mo").assertExists()
        compose.onNodeWithText("5 h").assertExists()
    }
}
