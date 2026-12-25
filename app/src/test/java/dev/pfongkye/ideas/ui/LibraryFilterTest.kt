package dev.pfongkye.ideas.ui

import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.data.CardKind
import dev.pfongkye.ideas.data.CardStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryFilterTest {
    private fun item(id: String, kind: CardKind) = CardListItem(id, id, "", emptyList(), 0, CardStatus.KEPT, kind)

    private val cards = listOf(
        item("idea", CardKind.IDEA),
        item("todo1", CardKind.TODO),
        item("todo2", CardKind.TODO),
        item("note", CardKind.NOTE),
    )
    private val dueSoon = setOf("todo2", "note")

    private fun ids(filter: LibraryFilter) = filterCards(cards, filter, dueSoon).map { it.id }

    @Test
    fun noFilterShowsEverything() {
        assertFalse(LibraryFilter().active)
        assertEquals(listOf("idea", "todo1", "todo2", "note"), ids(LibraryFilter()))
    }

    @Test
    fun kindFilterKeepsOnlyThatKind() {
        assertEquals(listOf("idea"), ids(LibraryFilter(kind = CardKind.IDEA)))
        assertEquals(listOf("todo1", "todo2"), ids(LibraryFilter(kind = CardKind.TODO)))
        assertEquals(listOf("note"), ids(LibraryFilter(kind = CardKind.NOTE)))
    }

    @Test
    fun dueSoonKeepsCardsInTheDueSoonSet() {
        assertTrue(LibraryFilter(dueSoon = true).active)
        assertEquals(listOf("todo2", "note"), ids(LibraryFilter(dueSoon = true)))
    }

    @Test
    fun filtersCombine() {
        assertEquals(listOf("todo2"), ids(LibraryFilter(CardKind.TODO, dueSoon = true)))
        assertEquals(emptyList<String>(), ids(LibraryFilter(CardKind.IDEA, dueSoon = true)))
    }

    private fun full(id: String, kind: CardKind, status: CardStatus = CardStatus.KEPT, done: Int = 0, total: Int = 0) =
        CardListItem(id, id, "", emptyList(), 0, status, kind, done, total)

    private val mixed = listOf(
        full("idea", CardKind.IDEA),
        full("old", CardKind.IDEA, CardStatus.ARCHIVED),
        full("open", CardKind.TODO, done = 1, total = 2),
        full("done", CardKind.TODO, done = 2, total = 2),
        full("empty", CardKind.TODO),
        full("oldTodo", CardKind.TODO, CardStatus.ARCHIVED, 0, 1),
        full("noteDone", CardKind.NOTE, done = 1, total = 1),
    )

    @Test
    fun archivedAndCompletedAreHiddenUnlessShown() {
        assertEquals(listOf("idea", "open", "empty", "noteDone"), filterCards(mixed, LibraryFilter(), emptySet()).map { it.id })
        assertEquals(mixed.map { it.id }, filterCards(mixed, LibraryFilter(showHidden = true), emptySet()).map { it.id })
        assertFalse("showing hidden cards is not a narrowing chip", LibraryFilter(showHidden = true).active)
    }

    @Test
    fun hiddenCardsFollowTheKindAndDueSoonChips() {
        val due = setOf("done", "open", "old")
        assertEquals(listOf("open"), filterCards(mixed, LibraryFilter(CardKind.TODO, dueSoon = true), due).map { it.id })
        assertEquals(listOf("open", "done", "empty", "oldTodo"), filterCards(mixed, LibraryFilter(CardKind.TODO, showHidden = true), emptySet()).map { it.id })
        // The hint counts what showing them would add under the current chips.
        assertEquals(3, hiddenCount(mixed, LibraryFilter(), due))
        assertEquals(2, hiddenCount(mixed, LibraryFilter(CardKind.TODO), due))
        assertEquals(1, hiddenCount(mixed, LibraryFilter(CardKind.TODO, dueSoon = true), due))
        assertEquals(0, hiddenCount(mixed, LibraryFilter(CardKind.NOTE), due))
    }

    @Test
    fun emptyStateDependsOnTheFilter() {
        assertEquals(R.string.library_empty_todos, libraryFilterEmptyText(LibraryFilter(CardKind.TODO)))
        assertEquals(R.string.library_empty_due_soon, libraryFilterEmptyText(LibraryFilter(dueSoon = true)))
        assertEquals(R.string.library_empty_filters, libraryFilterEmptyText(LibraryFilter(CardKind.NOTE, true)))
    }

    @Test
    fun emptyStateSaysEverythingIsHiddenWhenHiddenCardsExplainIt() {
        assertEquals(R.string.library_empty_all_hidden, libraryFilterEmptyText(LibraryFilter(), hiddenCount = 3))
        assertEquals(R.string.library_empty_all_hidden, libraryFilterEmptyText(LibraryFilter(CardKind.TODO), hiddenCount = 1))
        assertEquals(R.string.library_empty_all_hidden, libraryFilterEmptyText(LibraryFilter(dueSoon = true), hiddenCount = 2))
    }

    @Test
    fun emptyStateKeepsTheFilterMessagesWithoutHiddenCards() {
        assertEquals(R.string.library_empty_todos, libraryFilterEmptyText(LibraryFilter(CardKind.TODO), hiddenCount = 0))
        assertEquals(R.string.library_empty_filters, libraryFilterEmptyText(LibraryFilter(), hiddenCount = 0))
        // With the chip on nothing is hidden from view, so the hidden message never applies.
        assertEquals(R.string.library_empty_notes, libraryFilterEmptyText(LibraryFilter(CardKind.NOTE, showHidden = true), hiddenCount = 4))
    }
}
