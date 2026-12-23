package dev.pfongkye.ideas.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.CloudRecommended
import dev.pfongkye.ideas.ai.ModelWarning
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.ProviderSupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** The voice filling row of the providers screen (English strings; the French ones are checked by the strings test). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rUS-w411dp-h2000dp-xxhdpi")
class FormFillingProvidersTest {
    @get:Rule
    val compose = createComposeRule()

    private fun stateOf(step: StepProviderState) = ProvidersFixtures.base.copy(steps = listOf(step))

    private val cloudStep = StepProviderState(Capability.FORM_FILLING, ProcessingMode.CLOUD, Provider.OPENAI, "gpt-5.4-mini", true, emptyList(), null)

    @Test
    fun rowShowsTitleModelAndTheDisclosureOfWhatLeavesThePhone() {
        compose.setContent { IdeasTheme { ProvidersScreen(stateOf(cloudStep), ProvidersActions()) } }
        compose.onNodeWithText("Voice filling of forms").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Model: gpt-5.4-mini", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("sends the transcript of what you said and the labels of the form fields", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun onDeviceRowWithoutAChoiceAsksForOne() {
        val step = cloudStep.copy(mode = ProcessingMode.ON_DEVICE, needsChoice = true)
        compose.setContent { IdeasTheme { ProvidersScreen(stateOf(step), ProvidersActions()) } }
        compose.onNodeWithText("Choose before first use", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun onDeviceRowAfterAChoiceDoesNotAsk() {
        val step = cloudStep.copy(mode = ProcessingMode.ON_DEVICE, needsChoice = false)
        compose.setContent { IdeasTheme { ProvidersScreen(stateOf(step), ProvidersActions()) } }
        compose.onNodeWithText("This step is set to on-device", substring = true).performScrollTo().assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithTextCount("Choose before first use"))
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextCount(text: String) =
        onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size

    @Test
    fun everyProviderSupportsTheStepAndHasARecommendedModel() {
        val recommended = CloudRecommended.parse(File("src/main/assets/models/cloud-recommended.json").readText())
        for (provider in Provider.entries) {
            assertTrue(ProviderSupport.supports(provider, Capability.FORM_FILLING))
            assertTrue(provider.name, recommended.forStep(provider, Capability.FORM_FILLING).isNotEmpty())
        }
    }

    @Test
    fun aSpeechOnlyModelIsWarnedAboutForTheStep() {
        assertEquals(ModelWarning.SPEECH_ONLY_MODEL, ProvidersPresentation.warning(Capability.FORM_FILLING, "openai/whisper-1", null))
        assertNull(ProvidersPresentation.warning(Capability.FORM_FILLING, "unknown/model", null))
    }
}
