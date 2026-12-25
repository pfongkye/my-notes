package dev.pfongkye.ideas.ui

import dev.pfongkye.ideas.data.CardKind

/**
 * The home list filters: a kind (null = all) and "Due soon". They combine, and they are separate from the card
 * status and from the search filters.
 */
data class LibraryFilter(val kind: CardKind? = null, val dueSoon: Boolean = false) {
    val active: Boolean get() = kind != null || dueSoon
}

/** [dueSoonIds] are the cards with an open task due within 7 days or overdue, archived cards left out. */
fun filterCards(cards: List<CardListItem>, filter: LibraryFilter, dueSoonIds: Set<String>): List<CardListItem> =
    cards.filter { (filter.kind == null || it.kind == filter.kind) && (!filter.dueSoon || it.id in dueSoonIds) }
