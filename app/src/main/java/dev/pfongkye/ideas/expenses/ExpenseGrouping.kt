package dev.pfongkye.ideas.expenses

import dev.pfongkye.ideas.data.ExpenseCategoryEntity
import dev.pfongkye.ideas.data.ExpenseEntity

/** How the month list of the expenses home is split into sections. */
enum class ExpenseGrouping {
    DATE,
    CATEGORY,
    ;

    companion object {
        /** The grouping stored under [name]; an absent or unknown value (older or newer app version) means [DATE]. */
        fun fromName(name: String?): ExpenseGrouping = entries.firstOrNull { it.name == name } ?: DATE
    }
}

/**
 * One section of the month list. [key] is stable across recompositions and months of data, so it keys the lazy list
 * and the collapsed state. [categoryId] is set for a category section (null for the one without category), [day] for a day section.
 */
data class ExpenseGroup(
    val key: String,
    val categoryId: Long?,
    val day: Long?,
    val expenses: List<ExpenseEntity>,
    val total: Long,
)

private val newestFirst = compareByDescending<ExpenseEntity> { it.dateDay }.thenByDescending { it.createdAt }.thenByDescending { it.id }

/**
 * Splits [expenses] into sections. By date: one per day, newest day first, expenses kept in the given order (the
 * query already sorts them). By category: one per category, biggest total first (ties by [nameOf], ignoring case), with
 * the expenses of no or an unknown category in a last section whatever their total; expenses inside are newest first.
 * An empty section is never produced.
 */
fun groupExpenses(
    expenses: List<ExpenseEntity>,
    grouping: ExpenseGrouping,
    categories: List<ExpenseCategoryEntity>,
    nameOf: (ExpenseCategoryEntity) -> String,
): List<ExpenseGroup> = when (grouping) {
    ExpenseGrouping.DATE -> expenses.groupBy { it.dateDay }.entries
        .sortedByDescending { it.key }
        .map { (day, list) -> ExpenseGroup("day-$day", null, day, list, list.sumOf { it.amountMinor }) }
    ExpenseGrouping.CATEGORY -> {
        val byId = categories.associateBy { it.id }
        val known = expenses.groupBy { e -> e.categoryId?.takeIf { it in byId } }
        val named = known.filterKeys { it != null }.entries
            .map { (id, list) -> Triple(byId.getValue(id!!), list, list.sumOf { it.amountMinor }) }
            .sortedWith(compareByDescending<Triple<ExpenseCategoryEntity, List<ExpenseEntity>, Long>> { it.third }.thenBy { nameOf(it.first).lowercase() })
            .map { (category, list, total) -> ExpenseGroup("cat-${category.id}", category.id, null, list.sortedWith(newestFirst), total) }
        val none = known[null]?.let { list -> ExpenseGroup("cat-none", null, null, list.sortedWith(newestFirst), list.sumOf { it.amountMinor }) }
        named + listOfNotNull(none)
    }
}
