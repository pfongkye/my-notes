package dev.pfongkye.ideas.data

/**
 * Which cards the library and the search leave out by default. A card is hidden when it is archived or completed.
 * Completed is derived, never stored (no migration, and it cannot go stale when a task is toggled, merged or
 * deleted): a to-do with at least one task and no open task. An idea or a note is never completed, and neither
 * is a to-do without tasks.
 */
object CardVisibility {
    fun isCompleted(kind: CardKind, tasksDone: Int, tasksTotal: Int): Boolean =
        kind == CardKind.TODO && tasksTotal > 0 && tasksDone >= tasksTotal

    fun isHidden(status: CardStatus, kind: CardKind, tasksDone: Int, tasksTotal: Int): Boolean =
        status == CardStatus.ARCHIVED || isCompleted(kind, tasksDone, tasksTotal)

    /** SQL twin of [isCompleted] for a query on `card`. */
    const val COMPLETED_SQL: String =
        "(card.kind = 'TODO' AND EXISTS (SELECT 1 FROM card_task WHERE card_task.cardId = card.id) " +
            "AND NOT EXISTS (SELECT 1 FROM card_task WHERE card_task.cardId = card.id AND card_task.done = 0))"

    /**
     * SQL condition for a query on `card`, with the parameters `:includeHidden` and `:archivedChosen` (1 or 0).
     * A card passes when hidden cards are included, or when it is archived and the Archived status was chosen
     * explicitly, or when it is neither archived nor completed.
     */
    const val VISIBLE_SQL: String =
        "(:includeHidden = 1 OR (card.status = 'ARCHIVED' AND :archivedChosen = 1) " +
            "OR (card.status != 'ARCHIVED' AND NOT $COMPLETED_SQL))"
}
