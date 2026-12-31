package dev.pfongkye.ideas.ui

import androidx.lifecycle.SavedStateHandle
import dev.pfongkye.ideas.data.EmbeddingKind
import dev.pfongkye.ideas.expenses.search.ExpenseSearchFilter
import dev.pfongkye.ideas.expenses.search.ExpenseSearchHit
import dev.pfongkye.ideas.expenses.search.ExpenseSearchResult
import dev.pfongkye.ideas.expenses.search.MatchReason
import dev.pfongkye.ideas.expenses.search.SearchMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class ExpenseSearchControllerTest {
    private val today = LocalDate.of(2026, 5, 15)
    private val calls = mutableListOf<Triple<String, ExpenseSearchFilter, Boolean>>()
    private var meaningResult: ExpenseSearchResult? = null
    private var keywordMode = SearchMode.HYBRID
    private var allowed = 0
    private var reindexed = 0
    private var revoked = 0

    private fun hit(kind: EmbeddingKind, id: Long, why: MatchReason) =
        ExpenseSearchHit(kind, id, "t$id", "text", today.toEpochDay(), 100, "EUR", if (kind == EmbeddingKind.BANK) null else id, why)

    private val keywordHits = listOf(hit(EmbeddingKind.BANK, 3, MatchReason.KEYWORD), hit(EmbeddingKind.EXPENSE, 1, MatchReason.KEYWORD))

    private fun TestScope.settle(ms: Long = 2_000) {
        advanceTimeBy(ms)
        runCurrent()
    }

    private fun TestScope.controller(
        handle: SavedStateHandle = SavedStateHandle(),
        changes: MutableSharedFlow<Any?>? = null,
        cloud: CloudTarget? = null,
    ) = ExpenseSearchController(
        handle, backgroundScope,
        find = { q, f, meaning ->
            calls += Triple(q, f, meaning)
            if (!meaning || keywordMode != SearchMode.HYBRID) ExpenseSearchResult(keywordHits, keywordMode, 2, 5)
            else meaningResult ?: ExpenseSearchResult(keywordHits, SearchMode.HYBRID, 5, 5)
        },
        cloud = { cloud },
        onAllowCloud = { allowed++ },
        onReindex = { reindexed++ },
        onRevokeCloud = { revoked++ },
        changes = changes ?: kotlinx.coroutines.flow.emptyFlow(),
        today = { today },
    )

    @Test
    fun noQueryRunsNothing() = runTest {
        val c = controller()
        settle()
        assertTrue(calls.isEmpty())
        assertTrue(c.state.value.loaded)
        assertNull(c.state.value.mode)
        assertTrue(c.state.value.groups.isEmpty())
    }

    @Test
    fun keywordResultsComeFirstThenTheFusedOnes() = runTest {
        meaningResult = ExpenseSearchResult(
            listOf(hit(EmbeddingKind.EXPENSE, 1, MatchReason.BOTH), hit(EmbeddingKind.PRODUCT, 2, MatchReason.MEANING)),
            SearchMode.HYBRID, 5, 5,
        )
        val c = controller()
        c.setQuery("coffee")
        settle(200)
        assertTrue(c.state.value.working)
        assertEquals(listOf(false), calls.map { it.third })
        // Groups are in the fixed order expenses, products, bank drafts, hits keep their rank inside a group.
        assertEquals(listOf(EmbeddingKind.EXPENSE, EmbeddingKind.BANK), c.state.value.groups.map { it.kind })
        settle()
        assertFalse(c.state.value.working)
        assertEquals(listOf(false, true), calls.map { it.third })
        assertEquals(listOf(EmbeddingKind.EXPENSE, EmbeddingKind.PRODUCT), c.state.value.groups.map { it.kind })
        assertEquals(MatchReason.BOTH, c.state.value.groups.first().hits.first().why)
    }

    @Test
    fun aModeWithoutMeaningNeverAsksForIt() = runTest {
        for (mode in listOf(SearchMode.KEYWORD_ONLY_OFF, SearchMode.KEYWORD_NEEDS_CLOUD_CONSENT, SearchMode.KEYWORD_ONLY_BUILDING, SearchMode.KEYWORD_ONLY_SHORT)) {
            calls.clear()
            keywordMode = mode
            val c = controller()
            c.setQuery("coffee")
            settle()
            assertEquals(mode, c.state.value.mode)
            assertFalse(c.state.value.working)
            assertEquals(listOf(false), calls.map { it.third })
        }
    }

    @Test
    fun buildingModeKeepsTheCounts() = runTest {
        keywordMode = SearchMode.KEYWORD_ONLY_BUILDING
        val c = controller()
        c.setQuery("coffee")
        settle()
        assertEquals(2, c.state.value.indexed)
        assertEquals(5, c.state.value.total)
    }

    @Test
    fun aFailingMeaningStepFallsBackToTheKeywordHitsWithAnErrorMode() = runTest {
        val c = ExpenseSearchController(
            SavedStateHandle(), backgroundScope,
            find = { _, _, meaning -> if (meaning) error("boom") else ExpenseSearchResult(keywordHits, SearchMode.HYBRID) },
        )
        c.setQuery("coffee")
        settle()
        assertEquals(SearchMode.KEYWORD_ONLY_ERROR, c.state.value.mode)
        assertEquals(2, c.state.value.groups.sumOf { it.hits.size })
    }

    @Test
    fun aDateFilterChangeSearchesAgainWithTheResolvedDay() = runTest {
        val c = controller()
        c.setQuery("coffee")
        settle()
        calls.clear()
        c.setDate(ExpenseDatePreset.DAYS_30)
        settle()
        assertEquals(today.minusDays(29).toEpochDay(), calls.first().second.fromDay)
        c.setDate(ExpenseDatePreset.THIS_YEAR)
        settle()
        assertEquals(LocalDate.of(2026, 1, 1).toEpochDay(), calls.last().second.fromDay)
    }

    @Test
    fun categoriesToggleAndClear_andReachTheSearch() = runTest {
        val c = controller()
        c.setQuery("coffee")
        settle()
        assertEquals(emptySet<Long>(), c.state.value.filter.categoryIds)
        c.toggleCategory(7)
        settle()
        assertEquals(setOf(7L), calls.last().second.categoryIds)
        c.toggleCategory(9)
        settle()
        assertEquals(setOf(7L, 9L), calls.last().second.categoryIds)
        assertEquals(setOf(7L, 9L), c.state.value.filter.categoryIds)
        c.toggleCategory(7)
        settle()
        assertEquals(setOf(9L), calls.last().second.categoryIds)
        c.clearCategories()
        settle()
        assertEquals(emptySet<Long>(), calls.last().second.categoryIds)
    }

    @Test
    fun theCategoriesSurviveARecreatedController() = runTest {
        val handle = SavedStateHandle()
        controller(handle).apply { toggleCategory(3); toggleCategory(5) }
        assertEquals(setOf(3L, 5L), controller(handle).state.value.filter.categoryIds)
    }

    @Test
    fun theInputSurvivesARecreatedController() = runTest {
        val handle = SavedStateHandle()
        controller(handle).apply { setQuery("coffee"); setDate(ExpenseDatePreset.DAYS_30) }
        val again = controller(handle)
        assertEquals("coffee", again.state.value.query)
        assertEquals(ExpenseDatePreset.DAYS_30, again.state.value.filter.date)
    }

    @Test
    fun changedExpensesRunTheSearchAgain() = runTest {
        val changes = MutableSharedFlow<Any?>()
        val c = controller(changes = changes)
        c.setQuery("coffee")
        settle()
        val before = calls.size
        changes.emit(Unit)
        settle()
        assertTrue(calls.size > before)
    }

    @Test
    fun allowingCloudCallsBackAndSearchesAgain() = runTest {
        keywordMode = SearchMode.KEYWORD_NEEDS_CLOUD_CONSENT
        val c = controller(cloud = CloudTarget("Gemini", "m"))
        c.setQuery("coffee")
        settle()
        c.keepKeywordOnly()
        runCurrent()
        assertTrue(c.state.value.consentDismissed)
        assertEquals(CloudTarget("Gemini", "m"), c.state.value.cloud)
        val before = calls.size
        c.allowCloud()
        settle()
        assertEquals(1, allowed)
        assertFalse(c.state.value.consentDismissed)
        assertTrue(calls.size > before)
    }

    @Test
    fun reindexCallsBackAndSearchesAgain() = runTest {
        val c = controller()
        c.setQuery("coffee")
        settle()
        val before = calls.size
        c.reindex()
        settle()
        assertEquals(1, reindexed)
        assertTrue(calls.size > before)
    }

    @Test
    fun revokeCallsBackHidesTheCardAndSearchesAgain() = runTest {
        val c = controller(cloud = CloudTarget("OpenAI", "m"))
        c.setQuery("coffee")
        settle()
        val before = calls.size
        c.revokeCloud()
        settle()
        assertEquals(1, revoked)
        assertTrue(c.state.value.consentDismissed)
        assertTrue(calls.size > before)
    }
}
