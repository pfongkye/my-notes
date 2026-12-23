package dev.pfongkye.ideas.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.EmbeddingEstimate
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.ai.Provider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The embeddings row and the choice dialog of the providers screen (English strings). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rUS-w411dp-h2000dp-xxhdpi")
class EmbeddingProvidersTest {
    @get:Rule
    val compose = createComposeRule()

    private val cloudStep = StepProviderState(Capability.EMBEDDINGS, ProcessingMode.CLOUD, Provider.OPENAI, "text-embedding-3-small", true, emptyList(), null, needsChoice = true)

    private fun stateOf(step: StepProviderState, choice: EmbeddingChoiceState? = null) =
        ProvidersFixtures.base.copy(steps = listOf(step), embeddingChoice = choice)

    private fun choice(estimate: EmbeddingEstimate? = EmbeddingEstimate.of(listOf(3000, 3000), 0.02), block: EmbeddingBlock? = null, onDevice: Boolean = false) =
        EmbeddingChoiceState(onDevice, Provider.OPENAI, "text-embedding-3-small", estimate, block)

    @Test
    fun theRowShowsTitleModelDisclosureAndAsksForAChoice() {
        compose.setContent { IdeasTheme { ProvidersScreen(stateOf(cloudStep), ProvidersActions()) } }
        compose.onNodeWithText("Search by meaning (embeddings)").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Model: text-embedding-3-small", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("send the title, summary and body of every card", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Choose before first use", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Review before indexing").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun aConfirmedChoiceSaysSoAndKeepsTheReviewButton() {
        compose.setContent { IdeasTheme { ProvidersScreen(stateOf(cloudStep.copy(needsChoice = false)), ProvidersActions()) } }
        compose.onNodeWithText("Your choice is confirmed", substring = true).performScrollTo().assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("Choose before first use", substring = true).fetchSemanticsNodes().size)
    }

    @Test
    fun theOpenRouterRowHasNoModelBrowser() {
        val step = cloudStep.copy(provider = Provider.OPENROUTER, model = "openai/text-embedding-3-small")
        compose.setContent { IdeasTheme { ProvidersScreen(stateOf(step), ProvidersActions()) } }
        assertEquals(0, compose.onAllNodesWithText("Browse", substring = true).fetchSemanticsNodes().size)
    }

    @Test
    fun theReviewButtonOpensTheDialogAndStartsNothing() {
        var reviews = 0
        var confirms = 0
        compose.setContent { IdeasTheme { ProvidersScreen(stateOf(cloudStep), ProvidersActions(onEmbeddingReview = { reviews++ }, onEmbeddingConfirm = { confirms++ })) } }
        compose.onNodeWithText("Review before indexing").performScrollTo().performClick()
        assertEquals(1, reviews)
        assertEquals(0, confirms)
    }

    @Test
    fun theCloudDialogShowsCardsTokensRecipientAndCostThenConfirms() {
        var confirms = 0
        compose.setContent { IdeasTheme { ProvidersScreen(stateOf(cloudStep, choice()), ProvidersActions(onEmbeddingConfirm = { confirms++ })) } }
        compose.onNodeWithText("Index your cards for search by meaning?").assertIsDisplayed()
        compose.onNodeWithText("2 cards, about 2,000 tokens of text", substring = true).assertIsDisplayed()
        compose.onNodeWithText("sent to OpenAI (model text-embedding-3-small)", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Estimated cost: less than", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Allow indexing").assertIsEnabled().performClick()
        assertEquals(1, confirms)
    }

    @Test
    fun theDialogCannotBeConfirmedWhileCountingOrBlocked() {
        compose.setContent { IdeasTheme { ProvidersScreen(stateOf(cloudStep, choice(estimate = null)), ProvidersActions()) } }
        compose.onNodeWithText("Counting your cards", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Allow indexing").assertIsNotEnabled()
    }

    @Test
    fun aMissingKeyOrThePrivacySwitchBlocksTheConfirmation() {
        compose.setContent { IdeasTheme { ProvidersScreen(stateOf(cloudStep, choice(block = EmbeddingBlock.PRIVACY_SWITCH)), ProvidersActions()) } }
        compose.onNodeWithText("so nothing can be sent", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Allow indexing").assertIsNotEnabled()
    }

    @Test
    fun theDeviceDialogSaysNothingLeavesThePhone() {
        val onDevice = choice(onDevice = true).copy(modelInstalled = false)
        compose.setContent { IdeasTheme { ProvidersScreen(stateOf(cloudStep.copy(mode = ProcessingMode.ON_DEVICE), onDevice), ProvidersActions()) } }
        compose.onNodeWithText("The text stays on this phone", substring = true).assertIsDisplayed()
        compose.onNodeWithText("No cost: nothing leaves the phone.").assertIsDisplayed()
        compose.onNodeWithText("No embedding model is installed yet", substring = true).assertIsDisplayed()
    }

    @Test
    fun anUnknownPriceSaysSo() {
        compose.setContent { IdeasTheme { ProvidersScreen(stateOf(cloudStep, choice(estimate = EmbeddingEstimate.of(listOf(300), null))), ProvidersActions()) } }
        compose.onNodeWithText("unknown for this model", substring = true).assertIsDisplayed()
    }
}
