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

    @Test
    fun emptyStateDependsOnTheFilter() {
        assertEquals(R.string.library_empty_todos, libraryFilterEmptyText(LibraryFilter(CardKind.TODO)))
        assertEquals(R.string.library_empty_due_soon, libraryFilterEmptyText(LibraryFilter(dueSoon = true)))
        assertEquals(R.string.library_empty_filters, libraryFilterEmptyText(LibraryFilter(CardKind.NOTE, true)))
    }
}
