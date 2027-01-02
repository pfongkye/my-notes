package dev.pfongkye.ideas.ui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.pfongkye.ideas.learn.ingest.IngestActions
import dev.pfongkye.ideas.learn.ingest.IngestFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-w411dp-h2400dp")
class IngestScreensTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theShareChooserOffersLearnNextToNotesAndForms() {
        compose.setContent { ShareTargetDialog(onNotes = {}, onForms = {}, onDismiss = {}, onLearn = {}) }
        compose.onNodeWithText("Notes").assertExists()
        compose.onNodeWithText("Forms").assertExists()
        compose.onNodeWithText("Learn").assertExists()
    }

    @Test
    fun theShareChooserHasNoLearnWhileTheModuleIsOff() {
        compose.setContent { ShareTargetDialog(onNotes = {}, onForms = {}, onDismiss = {}) }
        compose.onNodeWithText("Learn").assertDoesNotExist()
    }

    @Test
    fun aChildCannotTypeAUrlAndSeesWhy() {
        compose.setContent { IngestFlow(IngestSamples.addChild, IngestActions()) }
        compose.onNodeWithText("Read the page").assertIsNotEnabled()
        compose.onAllNodes(hasText("Child profiles cannot import web pages", substring = true)).onFirst().assertExists()
    }

    @Test
    fun theReviewListShowsCitationLicenceAndTheDroppedCount() {
        compose.setContent { IngestFlow(IngestSamples.review, IngestActions()) }
        compose.onNode(hasText("4 generated cards were left out", substring = true)).assertExists()
        compose.onNode(hasText("Photosynthesis releases oxygen as a by-product", substring = true)).assertExists()
        compose.onAllNodes(hasText("Photosynthesis · CC BY-SA 4.0")).onFirst().assertExists()
        compose.onAllNodes(hasText("Licensed under CC BY-SA 4.0", substring = true)).onFirst().assertExists()
        compose.onNodeWithText("Accept all").assertIsEnabled()
    }

    @Test
    fun acceptRejectAndEditCallTheirActions() {
        val calls = mutableListOf<String>()
        val actions = IngestActions(
            onAccept = { calls += "accept $it" }, onReject = { calls += "reject $it" }, onEdit = { calls += "edit $it" }, onAcceptAll = { calls += "all" },
        )
        compose.setContent { IngestFlow(IngestSamples.review.copy(drafts = IngestSamples.cards.take(1)), actions) }
        compose.onNodeWithText("Accept", substring = false).performClick()
        compose.onNodeWithText("Edit").performClick()
        compose.onNodeWithText("Reject").performClick()
        compose.onNodeWithText("Accept all").performClick()
        assertEquals(listOf("accept c1", "edit c1", "reject c1", "all"), calls)
    }

    @Test
    fun theLicenceProposalNeedsAClickAndUnknownExplainsItself() {
        val chosen = mutableListOf<String>()
        compose.setContent { IngestFlow(IngestSamples.previewState, IngestActions(onLicense = { chosen += it.id })) }
        compose.onNode(hasText("Current: Unknown")).assertExists()
        compose.onAllNodes(hasText("private to this profile", substring = true)).onFirst().assertExists()
        compose.onNodeWithText("Use CC BY-SA 4.0").performClick()
        assertEquals(listOf("CC-BY-SA-4.0"), chosen)
    }
}
