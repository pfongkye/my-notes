package dev.pfongkye.ideas.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dev.pfongkye.ideas.data.CardStatus
import dev.pfongkye.ideas.data.MatchField
import dev.pfongkye.ideas.data.SearchHit
import dev.pfongkye.ideas.data.SearchSnippet
import dev.pfongkye.ideas.data.SearchSource
import dev.pfongkye.ideas.data.TagCount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rUS-w360dp-h800dp-xxhdpi")
class SearchScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val cards = listOf(
        CardListItem("c1", "Vélo du week-end", "Sortie", listOf("sport"), 1_700_000_000_000, CardStatus.KEPT),
        CardListItem("c2", "Courses", "Liste", emptyList(), 1_700_000_100_000, CardStatus.INBOX),
    )

    private var state by mutableStateOf(SearchUiState(loaded = true))
    private val queries = mutableListOf<String>()
    private var cleared = 0
    private var opened: String? = null

    private fun show(tags: List<TagCount> = emptyList()) = compose.setContent {
        IdeasTheme {
            LibraryScreen(
                false, 0, null, cards, emptyList(), null, { QueuedReason.WAITING }, AttachActions({}, {}, {}),
                {}, {}, { opened = it }, {}, {}, {}, {},
                search = SearchUi(
                    state = state,
                    tagCounts = tags,
                    onQuery = { queries += it; state = state.copy(query = it) },
                    onFilters = { change -> state = state.copy(filters = change(state.filters)) },
                    onClearAll = { cleared++; state = SearchUiState(loaded = true) },
                ),
            )
        }
    }

    @Test
    fun searchIconOpensTheFieldAndTypingReportsTheQuery() {
        show()
        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNodeWithText("Search ideas").assertIsDisplayed()
        compose.onNodeWithText("Source").assertIsDisplayed()
        compose.onNodeWithText("Tags").assertIsDisplayed()
        compose.onNodeWithText("Status").assertIsDisplayed()
        compose.onNodeWithText("Date").assertIsDisplayed()
        compose.onNodeWithText("Search ideas").performTextInput("velo")
        assertEquals(listOf("velo"), queries)
    }

    @Test
    fun resultsShowSnippetMatchedInLabelAndOpenTheCard() {
        state = SearchUiState(
            query = "velo", loaded = true,
            results = listOf(SearchResult(SearchHit("c1", 1, 10, listOf(MatchField.TITLE, MatchField.TRANSCRIPT)), SearchSnippet(MatchField.TITLE, "Vélo du week-end", listOf(0..3)))),
        )
        show()
        compose.onNodeWithText("Found in: title, transcript").assertIsDisplayed()
        compose.onNodeWithText("Courses").assertDoesNotExist()
        compose.onNodeWithText("Clear all").assertIsDisplayed()
        compose.onAllNodesWithText("Vélo du week-end")[0].performClick()
        assertEquals("c1", opened)
    }

    @Test
    fun cardFoundOnlyByMeaningCarriesTheLabel() {
        state = SearchUiState(
            query = "bicyclette", loaded = true, semantic = SemanticPhase.DONE,
            results = listOf(SearchResult(SearchHit("c1", 1, 0, emptyList(), bySense = true), null)),
        )
        show()
        compose.onNodeWithText("Found by meaning").assertIsDisplayed()
    }

    @Test
    fun hintTellsWhereToTurnOnMeaningAndProgressShowsWhileItWorks() {
        state = SearchUiState(query = "velo", loaded = true, semantic = SemanticPhase.UNAVAILABLE)
        show()
        compose.onNodeWithText("Search by meaning is off.", substring = true).assertIsDisplayed()
        state = state.copy(semantic = SemanticPhase.WORKING)
        compose.onNodeWithText("Adding results by meaning\u2026").assertIsDisplayed()
        state = state.copy(semantic = SemanticPhase.DONE)
        compose.onNodeWithText("Adding results by meaning\u2026").assertDoesNotExist()
    }

    @Test
    fun noResultsShowsAdviceAndClearAllResetsEverything() {
        state = SearchUiState(query = "zzz", filters = FilterState(sources = setOf(SearchSource.DRAWING)), loaded = true)
        show()
        compose.onNodeWithText("No results").assertIsDisplayed()
        compose.onNodeWithText("Source (1)").assertIsDisplayed()
        compose.onNodeWithText("Clear all").performClick()
        assertEquals(1, cleared)
        assertTrue(!state.active)
    }

    @Test
    fun sourceMenuOffersDrawingAndAppliesFilterWithoutQuery() {
        show()
        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNodeWithText("Source").performClick()
        compose.onNodeWithText("Drawing").performClick()
        assertEquals(setOf(SearchSource.DRAWING), state.filters.sources)
        assertTrue(state.active)
    }

    @Test
    fun tagPickerListsTagsWithCountsAndSelectsSeveral() {
        show(listOf(TagCount(1, "sport", 4), TagCount(2, "idee", 2)))
        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNodeWithText("Tags").performClick()
        compose.onNodeWithText("#sport").assertIsDisplayed()
        compose.onNodeWithText("4").assertIsDisplayed()
        compose.onNodeWithText("#sport").performClick()
        compose.onNodeWithText("#idee").performClick()
        assertEquals(setOf(1L, 2L), state.filters.tagIds)
    }

    @Test
    fun askChipAppearsOnlyForAQuestionAndOpensAskWithTheQuery() {
        val asked = mutableListOf<String>()
        compose.setContent {
            IdeasTheme {
                LibraryScreen(
                    false, 0, null, cards, emptyList(), null, { QueuedReason.WAITING }, AttachActions({}, {}, {}),
                    {}, {}, {}, {}, {}, {}, {},
                    search = SearchUi(
                        state = state,
                        tagCounts = emptyList(),
                        onQuery = {},
                        onFilters = {},
                        onClearAll = {},
                        onAsk = { asked += it },
                    ),
                )
            }
        }
        state = SearchUiState(query = "velo", loaded = true)
        compose.onAllNodesWithText("Ask my ideas about this question").assertCountEquals(0)
        state = SearchUiState(query = "what did I write about the bike?", loaded = true)
        compose.onNodeWithText("Ask my ideas about this question").performClick()
        assertEquals(listOf("what did I write about the bike?"), asked)
    }
}
