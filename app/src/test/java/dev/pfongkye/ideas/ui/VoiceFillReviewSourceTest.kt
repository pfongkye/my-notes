package dev.pfongkye.ideas.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.pfongkye.ideas.pdf.voice.ProfileRun
import dev.pfongkye.ideas.pdf.voice.ProfileSource
import dev.pfongkye.ideas.pdf.voice.ReviewAction
import dev.pfongkye.ideas.pdf.voice.ReviewItem
import dev.pfongkye.ideas.pdf.voice.ReviewPick
import dev.pfongkye.ideas.pdf.voice.ReviewState
import dev.pfongkye.ideas.pdf.voice.textTarget
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The review sheet for values copied from the saved details: the source replaces the quote. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h900dp-xxhdpi")
class VoiceFillReviewSourceTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<ReviewAction>()

    private val birth = ReviewItem(textTarget("p1t1", "DATE DE NAISSANCE"), "03/03/2015", null, "", false, true, ProfileSource("Paul", "Date of birth"))
    private val school = ReviewItem(textTarget("p1t2", "ÉCOLE"), "École Test", null, "", true, false, ProfileSource("Paul", "School"))
    private val spoken = ReviewItem(textTarget("p1t3", "PRÉNOM"), "Alicia", null, "alicia", false, true)
    private val both = ReviewItem(textTarget("p1t4", "NOM"), "Lambert", null, "", false, true, ProfileSource("Alice", "Last name"), spoken.copy(value = "Lambart", quote = "lambart"))

    private var swaps = 0
    private var speaks = 0

    private fun show(run: ProfileRun? = null) = compose.setContent {
        IdeasTheme {
            VoiceFillReviewSheet(
                ReviewState(listOf(birth, school, spoken, both)), { calls += it }, {}, {}, {}, run,
                onSwapParents = { swaps++ }, onSpeakTheRest = { speaks++ },
            )
        }
    }

    @Test
    fun theSourceIsShownInsteadOfAQuote() {
        show()
        compose.onNodeWithText("My details › Paul › Date of birth").assertIsDisplayed()
        compose.onNodeWithText("My details › Paul › School").assertIsDisplayed()
        compose.onNodeWithText("You said: “alicia”").assertIsDisplayed()
        compose.onNodeWithText("03/03/2015").assertIsDisplayed()
    }

    @Test
    fun aWeakSavedValueIsMarkedToCheckAndSkipped() {
        show()
        compose.onNodeWithText("To check").assertIsDisplayed()
        compose.onNodeWithText("Skipped").assertIsDisplayed()
    }

    @Test
    fun aConflictShowsBothValuesWithTheirSourcesAndTheSavedOneIsSelected() {
        show()
        compose.onNodeWithText("Different values: choose one").assertIsDisplayed()
        compose.onNodeWithText("Saved: Lambert").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithText("Said: Lambart").assertIsDisplayed().assertIsNotSelected()
        compose.onNodeWithText("My details › Alice › Last name").assertIsDisplayed()
        compose.onNodeWithText("You said: “lambart”").assertIsDisplayed()
        compose.onNodeWithText("Ignore this field").assertIsNotSelected()
    }

    @Test
    fun tappingTheSpokenValueOrIgnoreSendsTheChoice() {
        show()
        compose.onNodeWithText("Said: Lambart").performClick()
        compose.onNodeWithText("Ignore this field").performClick()
        compose.onNodeWithText("Saved: Lambert").performClick()
        assertEquals(
            listOf<ReviewAction>(
                ReviewAction.Choose("p1t4", ReviewPick.SPOKEN), ReviewAction.Choose("p1t4", ReviewPick.IGNORE), ReviewAction.Choose("p1t4", ReviewPick.SAVED),
            ),
            calls,
        )
    }

    @Test
    fun theSelectionFollowsTheState() {
        var review by mutableStateOf(ReviewState(listOf(both)))
        compose.setContent {
            IdeasTheme { VoiceFillReviewSheet(review, { review = review.reduce(it) }, {}, {}, {}) }
        }
        compose.onNodeWithText("Apply (1)").assertIsDisplayed()
        compose.onNodeWithText("Said: Lambart").performClick()
        compose.onNodeWithText("Said: Lambart").assertIsSelected()
        compose.onNodeWithText("Saved: Lambert").assertIsNotSelected()
        compose.onNodeWithText("Apply (1)").assertIsDisplayed()
        compose.onNodeWithText("Ignore this field").performClick()
        compose.onNodeWithText("Ignore this field").assertIsSelected()
        compose.onNodeWithText("Apply (1)").assertDoesNotExist()
    }

    @Test
    fun aWeakSavedValueInAConflictIsMarkedAndNotTickedWithTheSavedChoiceMarked() {
        val weakBoth = both.copy(flagged = true, accepted = false)
        compose.setContent { IdeasTheme { VoiceFillReviewSheet(ReviewState(listOf(weakBoth)), {}, {}, {}, {}) } }
        compose.onNodeWithText("Saved: Lambert").assertIsSelected()
        compose.onNodeWithText("To check").assertIsDisplayed()
        compose.onNodeWithText("Skipped").assertIsDisplayed()
        compose.onNodeWithText("Apply (0)").assertIsNotEnabled()
    }

    @Test
    fun theChoiceOfAConflictSurvivesARotation() {
        // The sheet keeps no choice of its own: the review state lives in the flow, so a restored sheet shows the same choice.
        var review by mutableStateOf(ReviewState(listOf(both)))
        val tester = StateRestorationTester(compose)
        tester.setContent { IdeasTheme { VoiceFillReviewSheet(review, { review = review.reduce(it) }, {}, {}, {}) } }
        compose.onNodeWithText("Said: Lambart").performClick()
        tester.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Said: Lambart").assertIsSelected()
        compose.onNodeWithText("Saved: Lambert").assertIsNotSelected()
        compose.onNodeWithText("Apply (1)").assertIsDisplayed()
    }

    @Test
    fun withACloudStepTheSheetSaysSavedDetailsAreNotUsed() {
        show(ProfileRun("Paul", listOf("Alice", "Bruno"), cloudStep = true))
        compose.onNodeWithText("Your saved details are not used with a cloud provider").assertIsDisplayed()
        compose.onNodeWithText("Parents, in this order: Alice, Bruno").assertIsDisplayed()
    }

    @Test
    fun withTwoParentsTheSheetOffersToSwapThemAndToSpeakTheRest() {
        show(ProfileRun("Paul", listOf("Alice", "Bruno")))
        compose.onNodeWithText("Swap the parents").performClick()
        compose.onNodeWithText("Complete by voice").performClick()
        assertEquals(1, swaps)
        assertEquals(1, speaks)
    }

    @Test
    fun withOneParentThereIsNothingToSwap() {
        show(ProfileRun("Paul", listOf("Alice")))
        compose.onNodeWithText("Swap the parents").assertDoesNotExist()
        compose.onNodeWithText("Complete by voice").assertIsDisplayed()
    }

    @Test
    fun aSpokenOnlyReviewHasNeitherButton() {
        show(null)
        compose.onNodeWithText("Swap the parents").assertDoesNotExist()
        compose.onNodeWithText("Complete by voice").assertDoesNotExist()
    }
}
