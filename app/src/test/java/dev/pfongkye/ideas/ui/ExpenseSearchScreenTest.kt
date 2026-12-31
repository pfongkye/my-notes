package dev.pfongkye.ideas.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.pfongkye.ideas.data.EmbeddingKind
import dev.pfongkye.ideas.data.ExpenseCategoryEntity
import dev.pfongkye.ideas.expenses.search.ExpenseSearchHit
import dev.pfongkye.ideas.expenses.search.MatchReason
import dev.pfongkye.ideas.expenses.search.SearchMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-w411dp-h891dp-xxhdpi")
class ExpenseSearchScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private fun hit(kind: EmbeddingKind, id: Long, title: String, why: MatchReason) =
        ExpenseSearchHit(kind, id, title, title, 20_000, 450, "EUR", if (kind == EmbeddingKind.BANK) null else id, why)

    private val hits = listOf(
        ExpenseSearchGroup(EmbeddingKind.EXPENSE, listOf(hit(EmbeddingKind.EXPENSE, 1, "Starbucks", MatchReason.BOTH))),
        ExpenseSearchGroup(EmbeddingKind.PRODUCT, listOf(hit(EmbeddingKind.PRODUCT, 2, "Espresso beans", MatchReason.MEANING))),
        ExpenseSearchGroup(EmbeddingKind.BANK, listOf(hit(EmbeddingKind.BANK, 3, "Coffee shop", MatchReason.KEYWORD))),
    )

    private fun state(mode: SearchMode?, query: String = "coffee", groups: List<ExpenseSearchGroup> = hits, cloud: CloudTarget? = null, dismissed: Boolean = false) =
        ExpenseSearchUiState(query = query, groups = groups, mode = mode, loaded = true, cloud = cloud, consentDismissed = dismissed, indexed = 2, total = 9)

    @Test
    fun groupsAndWhyLabelsAreShown() {
        compose.setContent { IdeasTheme { ExpenseSearchScreen(state(SearchMode.HYBRID)) } }
        for (t in listOf("Expenses", "Products", "Bank drafts", "Keyword and meaning", "Similar meaning", "Keyword match", "Search by meaning on this phone", "Rebuild meaning index")) {
            compose.onNodeWithText(t, substring = true).assertIsDisplayed()
        }
    }

    @Test
    fun tappingAHitGivesItToTheCaller() {
        val opened = mutableListOf<Long>()
        compose.setContent { IdeasTheme { ExpenseSearchScreen(state(SearchMode.HYBRID), onOpen = { opened += it.id }) } }
        compose.onNodeWithText("Starbucks").performClick()
        compose.onNodeWithText("Coffee shop").performClick()
        assertEquals(listOf(1L, 3L), opened)
    }

    @Test
    fun offModeExplainsHowToTurnMeaningOn() {
        compose.setContent { IdeasTheme { ExpenseSearchScreen(state(SearchMode.KEYWORD_ONLY_OFF)) } }
        compose.onNodeWithText("Turn it on in Settings, Providers and models", substring = true).assertIsDisplayed()
    }

    @Test
    fun consentCardNamesTheProviderAndItsButtonsCallBack() {
        var allowed = 0
        var kept = 0
        compose.setContent {
            IdeasTheme {
                ExpenseSearchScreen(
                    state(SearchMode.KEYWORD_NEEDS_CLOUD_CONSENT, cloud = CloudTarget("Gemini", "text-embedding-004")),
                    onAllowCloud = { allowed++ }, onKeepKeyword = { kept++ },
                )
            }
        }
        compose.onNodeWithText("Gemini (text-embedding-004)", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Allow").performClick()
        compose.onNodeWithText("Keep keyword search only").performClick()
        assertEquals(1, allowed)
        assertEquals(1, kept)
    }

    @Test
    fun dismissedConsentLeavesAShortNoteInsteadOfTheCard() {
        compose.setContent {
            IdeasTheme { ExpenseSearchScreen(state(SearchMode.KEYWORD_NEEDS_CLOUD_CONSENT, cloud = CloudTarget("Gemini", "m"), dismissed = true)) }
        }
        compose.onNodeWithText("Allow").assertDoesNotExist()
        compose.onNodeWithText("Keyword results only", substring = true).assertIsDisplayed()
    }

    @Test
    fun buildingModeShowsProgress() {
        compose.setContent { IdeasTheme { ExpenseSearchScreen(state(SearchMode.KEYWORD_ONLY_BUILDING)) } }
        compose.onNodeWithText("Meaning index: 2 of 9", substring = true).assertIsDisplayed()
    }

    @Test
    fun emptyAndNoResultTexts() {
        compose.setContent { IdeasTheme { ExpenseSearchScreen(ExpenseSearchUiState(loaded = true)) } }
        compose.onNodeWithText("Type a word to search", substring = true).assertIsDisplayed()
    }

    @Test
    fun noResultText() {
        compose.setContent { IdeasTheme { ExpenseSearchScreen(state(SearchMode.KEYWORD_ONLY_OFF, query = "zebra", groups = emptyList())) } }
        compose.onNodeWithText("No expense, product or bank draft matches.").assertIsDisplayed()
    }

    private val food = ExpenseCategoryEntity(id = 1, name = "Food", iconKey = "x", color = 0xFFE57373.toInt(), sort = 0, builtin = false)
    private val fun2 = ExpenseCategoryEntity(id = 2, name = "Fun", iconKey = "x", color = 0xFF64B5F6.toInt(), sort = 1, builtin = false)

    @Test
    fun categoryChipsToggleAndAllClears() {
        val toggled = mutableListOf<Long>()
        var cleared = 0
        compose.setContent {
            IdeasTheme {
                ExpenseSearchScreen(state(null), categories = listOf(food, fun2), onToggleCategory = { toggled += it }, onClearCategories = { cleared++ })
            }
        }
        compose.onNodeWithText("All categories").assertIsDisplayed()
        compose.onNodeWithText("Fun").performClick()
        compose.onNodeWithText("All categories").performClick()
        assertEquals(listOf(2L), toggled)
        assertEquals(1, cleared)
    }

    @Test
    fun noCategoryChipsWithoutCategories() {
        compose.setContent { IdeasTheme { ExpenseSearchScreen(state(null)) } }
        compose.onNodeWithText("All categories").assertDoesNotExist()
    }

    @Test
    fun clearButtonEmptiesTheQuery() {
        var query = "x"
        compose.setContent { IdeasTheme { ExpenseSearchScreen(state(null, query = "coffee"), onQuery = { query = it }) } }
        compose.onNodeWithContentDescription("Clear the search").performClick()
        assertEquals("", query)
    }
}

private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertDoesNotExist() = this.assertDoesNotExist()
