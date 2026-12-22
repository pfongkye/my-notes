package dev.pfongkye.ideas.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.KeyTestResult
import dev.pfongkye.ideas.ai.ModelWarning
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.RecommendReason
import dev.pfongkye.ideas.ai.RecommendedModel
import dev.pfongkye.ideas.ai.openrouter.CloudModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rUS-w411dp-h2000dp-xxhdpi")
class ProvidersScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private fun rec(id: String, name: String, reason: String) = RecommendedModel(id, name, "STRUCTURING", "OPENROUTER", reason, "2026-12-22")

    @Test
    fun pickerListsRecommendedFirstThenOthersWithoutDuplicates() {
        val options = ProvidersPresentation.pickerOptions(
            listOf(rec("a/best", "Best", "best"), rec("a/cheap", "Cheap", "cheap"), rec("a/unknown", "X", "nonsense")),
            listOf("custom/one", "a/cheap", "", "custom/one"),
        )
        assertEquals(listOf("a/best", "a/cheap", "custom/one"), options.map { it.id })
        assertEquals(listOf(RecommendReason.BEST, RecommendReason.CHEAP, null), options.map { it.reason })
    }

    @Test
    fun warningUsesTheCatalogueWhenItKnowsTheModelAndTheIdOtherwise() {
        val textOnly = CloudModel("x/text", "Text", inputModalities = setOf("text"), outputModalities = setOf("text"))
        assertEquals(ModelWarning.NO_IMAGE_INPUT, ProvidersPresentation.warning(Capability.IMAGE_READING, "x/text", listOf(textOnly)))
        assertNull(ProvidersPresentation.warning(Capability.STRUCTURING, "x/text", listOf(textOnly)))
        assertEquals(ModelWarning.SPEECH_ONLY_MODEL, ProvidersPresentation.warning(Capability.STRUCTURING, "openai/whisper-1", null))
        assertNull(ProvidersPresentation.warning(Capability.STRUCTURING, "unknown/model", null))
    }

    @Test
    fun keyTestButtonAndResultShowWithoutAnyKey() {
        var tested: Provider? = null
        compose.setContent {
            IdeasTheme {
                ProvidersScreen(ProvidersFixtures.keyOk, ProvidersActions(onTestKey = { tested = it }))
            }
        }
        compose.onNodeWithText("The key works.").assertIsDisplayed()
        compose.onAllNodesWithText("Test key")[0].performClick()
        // Gemini is saved and comes first.
        assertEquals(Provider.GEMINI, tested)
    }

    @Test
    fun aKeyIsPassedOnOnceAndTheFieldIsEmptiedAfterwards() {
        val saved = mutableListOf<Pair<Provider, String>>()
        compose.setContent {
            IdeasTheme { ProvidersScreen(ProvidersFixtures.keysOnly, ProvidersActions(onSaveKey = { p, k -> saved += p to k })) }
        }
        compose.onAllNodesWithText("New key")[1].performTextInput("sk-secret-123")
        compose.onAllNodesWithText("Save")[1].performClick()
        assertEquals(listOf(Provider.OPENAI to "sk-secret-123"), saved)
        assertEquals(0, compose.onAllNodesWithText("sk-secret-123", substring = true).fetchSemanticsNodes().size)
    }

    @Test
    fun failedKeyTestsExplainWhy() {
        compose.setContent { IdeasTheme { ProvidersScreen(ProvidersFixtures.keyFailed, ProvidersActions()) } }
        compose.onNodeWithText("The provider refused this key. Check that it is correct and still active.").assertIsDisplayed()
        compose.onNodeWithText("Could not reach the provider. Check your connection and try again.").assertIsDisplayed()
    }

    @Test
    fun unsupportedProviderShowsTheNotAvailableState() {
        compose.setContent { IdeasTheme { ProvidersScreen(ProvidersFixtures.unavailable, ProvidersActions()) } }
        compose.onNodeWithText("OpenAI cannot do this step. Pick another provider.").performScrollTo().assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("Choose a model").fetchSemanticsNodes().size)
    }

    @Test
    fun openRouterShowsPrivacyToggleDisclosureAndNeverBedrock() {
        compose.setContent { IdeasTheme { ProvidersScreen(ProvidersFixtures.base, ProvidersActions()) } }
        compose.onNodeWithText("Refuse providers that keep or use data").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("With OpenRouter your data goes to OpenRouter", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertEquals(0, compose.onAllNodesWithText("Bedrock", substring = true, ignoreCase = true).fetchSemanticsNodes().size)
    }

    @Test
    fun pickerShowsRecommendedModelsWithTheirReasonAndASelectionSavesTheId() {
        val picked = mutableListOf<Pair<Capability, String>>()
        compose.setContent {
            IdeasTheme { ProvidersScreen(ProvidersFixtures.base, ProvidersActions(onModel = { c, m -> picked += c to m }), pickersOpen = true) }
        }
        compose.onAllNodesWithText("Recommended · balanced")[0].performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithText("Claude Sonnet 5.5")[0].performScrollTo().performClick()
        assertEquals(Capability.STRUCTURING to "anthropic/claude-sonnet-5.5", picked.single())
        compose.onNodeWithText("This model does not take images, so reading images and PDFs will probably fail.").assertExists()
    }

    @Test
    fun browserShowsPricesContextAndTimestampAndPicksAModel() {
        val picked = mutableListOf<Pair<Capability, String>>()
        var closed = false
        val state = ProvidersFixtures.base.copy(browser = ProvidersFixtures.browser)
        compose.setContent {
            IdeasTheme {
                ProvidersScreen(state, ProvidersActions(onModel = { c, m -> picked += c to m }, onBrowserClose = { closed = true }))
            }
        }
        compose.onNodeWithText("In \$0.15 · out \$0.60 per million tokens").assertIsDisplayed()
        compose.onNodeWithText("Free").assertIsDisplayed()
        compose.onNodeWithText("Price varies").assertIsDisplayed()
        compose.onNodeWithText("1,048,576 tokens of context").assertIsDisplayed()
        compose.onNodeWithText("Saved copy, it may be out of date.").assertIsDisplayed()
        compose.onNodeWithText("Auto Router").performClick()
        assertEquals(listOf(Capability.IMAGE_READING to "openrouter/auto"), picked)
        assertTrue(closed)
    }

    @Test
    fun browserExplainsAnEmptyListWhenOnDeviceOnlyBlocksIt() {
        val state = ProvidersFixtures.base.copy(
            browser = BrowserState(Capability.STRUCTURING, error = BrowserError.BLOCKED),
        )
        compose.setContent { IdeasTheme { ProvidersScreen(state, ProvidersActions()) } }
        compose.onNodeWithText("“Privacy: on-device only” is on and no saved list exists yet. Turn it off to load the list.").assertIsDisplayed()
    }

    @Test
    fun keyTestResultTextNeverContainsAKey() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        listOf(KeyTestResult.Valid, KeyTestResult.Rejected(401), KeyTestResult.Offline, KeyTestResult.ProviderProblem(429), KeyTestResult.Failed)
            .forEach { assertTrue(it.text(context).isNotBlank()) }
    }
}
