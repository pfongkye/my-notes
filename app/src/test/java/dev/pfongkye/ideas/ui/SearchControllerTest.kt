package dev.pfongkye.ideas.ui

import androidx.lifecycle.SavedStateHandle
import dev.pfongkye.ideas.data.CardStatus
import dev.pfongkye.ideas.data.MatchField
import dev.pfongkye.ideas.data.SearchFilters
import dev.pfongkye.ideas.data.SearchHit
import dev.pfongkye.ideas.data.SearchSnippet
import dev.pfongkye.ideas.data.SearchSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

@OptIn(ExperimentalCoroutinesApi::class)
class SearchControllerTest {
    private val zone = ZoneId.of("Europe/Paris")
    private val now = ZonedDateTime.of(2026, 5, 15, 14, 0, 0, 0, zone).toInstant().toEpochMilli()
    private val calls = mutableListOf<Pair<String, SearchFilters>>()

    /** advanceUntilIdle ignores the background scope the controller runs in, so move the clock past the debounce. */
    private fun TestScope.settle() {
        advanceTimeBy(500)
        runCurrent()
    }

    private fun hit(id: String) = SearchHit(id, 1, 1, listOf(MatchField.TITLE))

    private fun TestScope.controller(
        handle: SavedStateHandle = SavedStateHandle(),
        changes: MutableSharedFlow<Any?>? = null,
    ) = SearchController(
        handle, backgroundScope,
        find = { q, f -> calls += q to f; listOf(hit("a:$q"), hit("b")) },
        snippetsOf = { hs, q -> hs.map { h -> if (q.isBlank()) null else SearchSnippet(MatchField.TITLE, h.cardId, emptyList()) } },
        changes = changes ?: kotlinx.coroutines.flow.emptyFlow(),
        now = { now },
        zone = { zone },
        work = StandardTestDispatcher(testScheduler),
    )

    @Test
    fun nothingRunsWithoutQueryOrFilter() = runTest {
        val c = controller()
        settle()
        assertTrue(calls.isEmpty())
        assertFalse(c.state.value.active)
        assertTrue(c.state.value.results.isEmpty())
    }

    @Test
    fun typingIsDebouncedAndOnlyTheLastQueryRuns() = runTest {
        val c = controller()
        runCurrent()
        c.setQuery("s")
        advanceTimeBy(100)
        c.setQuery("sy")
        advanceTimeBy(100)
        c.setQuery("sync")
        runCurrent()
        assertTrue("nothing before the pause", calls.isEmpty())
        assertEquals("sync", c.state.value.query)
        advanceTimeBy(149)
        assertTrue(calls.isEmpty())
        advanceTimeBy(2)
        runCurrent()
        assertEquals(listOf("sync"), calls.map { it.first })
        assertTrue(c.state.value.loaded)
        assertEquals(listOf("a:sync", "b"), c.state.value.results.map { it.hit.cardId })
        assertEquals("a:sync", c.state.value.results.first().snippet?.text)
    }

    @Test
    fun filtersRunAtOnceAndWorkWithoutAQuery() = runTest {
        val c = controller()
        runCurrent()
        c.update { it.copy(statuses = setOf(CardStatus.KEPT), tagIds = setOf(3L), sources = setOf(SearchSource.DRAWING)) }
        runCurrent()
        assertEquals(1, calls.size)
        assertEquals("", calls[0].first)
        assertEquals(SearchFilters(setOf(CardStatus.KEPT), setOf(3L), setOf(SearchSource.DRAWING)), calls[0].second)
        assertTrue(c.state.value.active)
        assertNull(c.state.value.results.first().snippet)
    }

    @Test
    fun filtersAndQueryCombine() = runTest {
        val c = controller()
        c.setQuery("velo")
        c.update { it.copy(sources = setOf(SearchSource.VOICE, SearchSource.PDF)) }
        settle()
        assertEquals("velo", calls.last().first)
        assertEquals(setOf(SearchSource.VOICE, SearchSource.PDF), calls.last().second.sources)
    }

    @Test
    fun clearAllEmptiesQueryAndFilters() = runTest {
        val c = controller()
        c.setQuery("velo")
        c.update { it.copy(statuses = setOf(CardStatus.INBOX), date = DatePreset.TODAY) }
        settle()
        c.clearAll()
        settle()
        assertEquals(SearchUiState(loaded = true), c.state.value)
        assertFalse(c.state.value.active)
    }

    @Test
    fun unsearchableTextWithoutFiltersMatchesNothing() = runTest {
        val c = controller()
        c.setQuery("* OR")
        settle()
        assertTrue(calls.isEmpty())
        assertTrue(c.state.value.results.isEmpty())
        assertTrue(c.state.value.loaded)
    }

    @Test
    fun datePresetsAreResolvedWhenTheSearchRuns() {
        fun day(y: Int, m: Int, d: Int) = ZonedDateTime.of(y, m, d, 0, 0, 0, 0, zone).toInstant().toEpochMilli()
        fun range(p: DatePreset) = FilterState(date = p).toFilters(now, zone).let { it.from to it.to }
        assertEquals(day(2026, 5, 15) to null, range(DatePreset.TODAY))
        assertEquals(day(2026, 5, 9) to null, range(DatePreset.DAYS_7))
        assertEquals(day(2026, 4, 16) to null, range(DatePreset.DAYS_30))
        assertEquals(day(2026, 1, 1) to null, range(DatePreset.THIS_YEAR))
        assertEquals(null to null, range(DatePreset.ANY))
    }

    @Test
    fun customRangeCoversWholeDaysInTheLocalZone() {
        val utc = { y: Int, m: Int, d: Int -> ZonedDateTime.of(y, m, d, 0, 0, 0, 0, ZoneId.of("UTC")).toInstant().toEpochMilli() }
        val filters = FilterState(date = DatePreset.CUSTOM, customFrom = utc(2026, 3, 10), customTo = utc(2026, 3, 12)).toFilters(now, zone)
        assertEquals(ZonedDateTime.of(2026, 3, 10, 0, 0, 0, 0, zone).toInstant().toEpochMilli(), filters.from)
        assertEquals(ZonedDateTime.of(2026, 3, 13, 0, 0, 0, 0, zone).toInstant().toEpochMilli() - 1, filters.to)
    }

    @Test
    fun stateIsRestoredFromTheSavedStateHandle() = runTest {
        val handle = SavedStateHandle()
        val first = controller(handle)
        first.setQuery("école")
        first.update { it.copy(statuses = setOf(CardStatus.ARCHIVED), tagIds = setOf(1L, 2L), sources = setOf(SearchSource.PHOTO), date = DatePreset.CUSTOM, customFrom = 10, customTo = 20, includeHidden = true) }
        first.setScroll(7, 33)
        settle()

        // A new controller over the same handle is what a recreated process or activity sees.
        val restored = SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) })
        calls.clear()
        val second = controller(restored)
        settle()
        val state = second.state.value
        assertEquals("école", state.query)
        assertEquals(FilterState(setOf(CardStatus.ARCHIVED), setOf(1L, 2L), setOf(SearchSource.PHOTO), DatePreset.CUSTOM, 10, 20, includeHidden = true), state.filters)
        assertEquals(7 to 33, second.scroll)
        assertTrue(state.loaded)
        assertEquals("école", calls.last().first)
    }

    @Test
    fun resultsFollowChangesToTheCards() = runTest {
        val changes = MutableSharedFlow<Any?>()
        val c = controller(changes = changes)
        c.setQuery("velo")
        settle()
        assertEquals(1, calls.size)
        changes.emit(Unit)
        settle()
        assertEquals(2, calls.size)
    }

    @Test
    fun includeHiddenIsAFilterThatListsCardsWithoutAQueryAndClearsWithTheRest() = runTest {
        assertFalse("off by default", FilterState().any)
        assertFalse(FilterState().toFilters(now, zone).includeHidden)
        assertTrue(FilterState(includeHidden = true).any)
        assertTrue(FilterState(includeHidden = true).toFilters(now, zone).includeHidden)
        val c = controller()
        settle()
        assertTrue("the default alone is not a search", calls.isEmpty())
        c.update { it.copy(includeHidden = true) }
        settle()
        assertEquals(1, calls.size)
        assertTrue(calls.last().second.includeHidden)
        assertTrue(c.state.value.active)
        c.clearAll()
        settle()
        assertFalse(c.state.value.filters.includeHidden)
        assertFalse(c.state.value.active)
    }

    @Test
    fun customDateWithoutDatesIsNoFilter() = runTest {
        assertFalse(FilterState(date = DatePreset.CUSTOM).any)
        assertTrue(FilterState(date = DatePreset.CUSTOM, customFrom = 1).any)
        val c = controller()
        c.update { it.copy(date = DatePreset.CUSTOM) }
        settle()
        assertTrue(calls.isEmpty())
        assertTrue(c.state.value.results.isEmpty())
    }

    @Test
    fun chosenTagsThatAreNoLongerInUseAreDropped() = runTest {
        val c = controller()
        c.update { it.copy(tagIds = setOf(1L, 2L)) }
        c.retainTags(setOf(2L, 3L))
        settle()
        assertEquals(setOf(2L), c.state.value.filters.tagIds)
        c.retainTags(setOf(2L))
        settle()
        assertEquals(setOf(2L), c.state.value.filters.tagIds)
    }

    @Test
    fun snippetsAreReadInOneCallForTheShownHits() = runTest {
        var batches = 0
        val c = SearchController(
            SavedStateHandle(mapOf("search.query" to "x")), backgroundScope,
            find = { _, _ -> List(SearchController.SNIPPET_LIMIT + 5) { hit("h$it") } },
            snippetsOf = { hs, _ -> batches++; hs.map { SearchSnippet(MatchField.TITLE, it.cardId, emptyList()) } },
            now = { now }, zone = { zone }, work = StandardTestDispatcher(testScheduler),
        )
        settle()
        assertEquals(1, batches)
        assertEquals(SearchController.SNIPPET_LIMIT + 5, c.state.value.results.size)
        assertNull(c.state.value.results.last().snippet)
        assertEquals("h0", c.state.value.results.first().snippet?.text)
    }

    private fun TestScope.semanticController(
        handle: SavedStateHandle = SavedStateHandle(mapOf("search.query" to "bicyclette")),
        ready: Boolean = true,
        delay: Long = 900,
        fused: suspend (String, SearchFilters, List<SearchHit>) -> List<SearchHit>? = { _, _, keyword -> keyword + SearchHit("m", 1, 0, emptyList(), bySense = true) },
    ) = SearchController(
        handle, backgroundScope,
        find = { q, f -> calls += q to f; listOf(hit("k")) },
        snippetsOf = { hs, _ -> hs.map { null } },
        semanticOf = fused,
        semanticReady = { ready },
        semanticDelayMs = { delay },
        now = { now }, zone = { zone }, work = StandardTestDispatcher(testScheduler),
    )

    @Test
    fun keywordResultsComeFirstThenMeaningIsAddedAfterTheLongerPause() = runTest {
        val c = semanticController()
        advanceTimeBy(200)
        runCurrent()
        assertEquals(listOf("k"), c.state.value.results.map { it.hit.cardId })
        assertEquals(SemanticPhase.WORKING, c.state.value.semantic)
        advanceTimeBy(600)
        runCurrent()
        assertEquals(SemanticPhase.WORKING, c.state.value.semantic)
        advanceTimeBy(200)
        runCurrent()
        assertEquals(listOf("k", "m"), c.state.value.results.map { it.hit.cardId })
        assertTrue(c.state.value.results.last().hit.bySense)
        assertEquals(SemanticPhase.DONE, c.state.value.semantic)
    }

    @Test
    fun typingAgainCancelsTheMeaningStepAndNeverBlocks() = runTest {
        var started = 0
        val c = semanticController { _, _, keyword -> started++; keyword }
        advanceTimeBy(500)
        runCurrent()
        c.setQuery("bicyclettes")
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals("only the last query reaches the embedding step", 1, started)
        assertEquals("bicyclettes", calls.last().first)
    }

    @Test
    fun withoutMeaningSearchStaysKeywordOnlyAndSaysWhere() = runTest {
        var called = false
        val c = semanticController(ready = false) { _, _, k -> called = true; k }
        settle()
        assertEquals(SemanticPhase.UNAVAILABLE, c.state.value.semantic)
        assertEquals(listOf("k"), c.state.value.results.map { it.hit.cardId })
        assertFalse(called)
    }

    @Test
    fun aNullAnswerFallsBackToKeywordWithTheHint() = runTest {
        val c = semanticController { _, _, _ -> null }
        advanceTimeBy(1_500)
        runCurrent()
        assertEquals(SemanticPhase.UNAVAILABLE, c.state.value.semantic)
        assertEquals(listOf("k"), c.state.value.results.map { it.hit.cardId })
    }

    @Test
    fun aThrowingMeaningStepKeepsTheKeywordResults() = runTest {
        val c = semanticController { _, _, _ -> throw java.io.IOException("offline") }
        advanceTimeBy(1_500)
        runCurrent()
        assertEquals(SemanticPhase.UNAVAILABLE, c.state.value.semantic)
        assertEquals(listOf("k"), c.state.value.results.map { it.hit.cardId })
    }

    @Test
    fun noQueryOrNothingSearchableUsesNoMeaning() = runTest {
        var called = false
        val c = semanticController(SavedStateHandle(mapOf("search.query" to "OR"))) { _, _, k -> called = true; k }
        c.update { it.copy(statuses = setOf(CardStatus.INBOX)) }
        advanceTimeBy(1_500)
        runCurrent()
        assertEquals(SemanticPhase.IDLE, c.state.value.semantic)
        assertFalse(called)
        c.setQuery("")
        advanceTimeBy(1_500)
        runCurrent()
        assertEquals(SemanticPhase.IDLE, c.state.value.semantic)
    }

    @Test
    fun filtersAreHandedToTheMeaningStepAndQueryAndFiltersStayInTheSavedState() = runTest {
        val handle = SavedStateHandle(mapOf("search.query" to "holiday"))
        var seen: SearchFilters? = null
        val c = semanticController(handle) { _, f, k -> seen = f; k }
        c.update { it.copy(statuses = setOf(CardStatus.KEPT), sources = setOf(SearchSource.PDF), date = DatePreset.DAYS_7) }
        advanceTimeBy(1_500)
        runCurrent()
        assertEquals(setOf(CardStatus.KEPT), seen?.statuses)
        assertEquals(setOf(SearchSource.PDF), seen?.sources)
        assertTrue(seen?.from != null)
        // The meaning phase is not saved, only the input: a restored screen starts from the keyword step again.
        val restored = semanticController(handle)
        assertEquals("holiday", restored.state.value.query)
        assertEquals(setOf(CardStatus.KEPT), restored.state.value.filters.statuses)
        assertEquals(setOf(SearchSource.PDF), restored.state.value.filters.sources)
        advanceTimeBy(200)
        runCurrent()
        assertEquals(SemanticPhase.WORKING, restored.state.value.semantic)
    }
}
