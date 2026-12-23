package dev.pfongkye.ideas.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.pfongkye.ideas.pdf.voice.ProfileRun
import dev.pfongkye.ideas.pdf.voice.ProfileSource
import dev.pfongkye.ideas.pdf.voice.ReviewAction
import dev.pfongkye.ideas.pdf.voice.ReviewItem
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
    private val both = ReviewItem(textTarget("p1t4", "NOM"), "Lambert", null, "", false, true, ProfileSource("Alice", "Last name"), spoken.copy(value = "Lambart"))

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
    fun aSpokenValueCompetingWithASavedOneCanBeChosen() {
        show()
        compose.onNodeWithText("You said: Lambart").assertIsDisplayed()
        compose.onNodeWithText("Use this one").performClick()
        assertEquals(listOf<ReviewAction>(ReviewAction.UseOther("p1t4")), calls)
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
