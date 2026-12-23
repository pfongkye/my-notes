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
        first.update { it.copy(statuses = setOf(CardStatus.ARCHIVED), tagIds = setOf(1L, 2L), sources = setOf(SearchSource.PHOTO), date = DatePreset.CUSTOM, customFrom = 10, customTo = 20) }
        first.setScroll(7, 33)
        settle()

        // A new controller over the same handle is what a recreated process or activity sees.
        val restored = SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) })
        calls.clear()
        val second = controller(restored)
        settle()
        val state = second.state.value
        assertEquals("école", state.query)
        assertEquals(FilterState(setOf(CardStatus.ARCHIVED), setOf(1L, 2L), setOf(SearchSource.PHOTO), DatePreset.CUSTOM, 10, 20), state.filters)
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
}
