package dev.pfongkye.ideas.ui

import dev.pfongkye.ideas.data.CardKind

/**
 * The home list filters: a kind (null = all) and "Due soon". They combine, and they are separate from the card
 * status and from the search filters. Archived and completed cards are left out unless [showHidden]. That is not
 * counted in [active], which means a kind or Due soon narrows the list.
 */
data class LibraryFilter(val kind: CardKind? = null, val dueSoon: Boolean = false, val showHidden: Boolean = false) {
    val active: Boolean get() = kind != null || dueSoon
}

/** [dueSoonIds] are the cards with an open task due within 7 days or overdue, archived cards left out. */
fun filterCards(cards: List<CardListItem>, filter: LibraryFilter, dueSoonIds: Set<String>): List<CardListItem> =
    cards.filter { matchesChips(it, filter, dueSoonIds) && (filter.showHidden || !it.hidden) }

/** How many hidden cards pass the kind and Due soon chips, for the "N hidden" hint: what the user would get by showing them. */
fun hiddenCount(cards: List<CardListItem>, filter: LibraryFilter, dueSoonIds: Set<String>): Int =
    cards.count { it.hidden && matchesChips(it, filter, dueSoonIds) }

private fun matchesChips(card: CardListItem, filter: LibraryFilter, dueSoonIds: Set<String>) =
    (filter.kind == null || card.kind == filter.kind) && (!filter.dueSoon || card.id in dueSoonIds)
