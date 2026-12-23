package dev.pfongkye.ideas.expenses

import dev.pfongkye.ideas.data.BudgetEntity

/** OK below the warning percent, WARNING from it, OVER at 100% and more. The order is the severity. */
enum class BudgetLevel { OK, WARNING, OVER }

/** Where [spent] stands against a [limit] with a warning at [warnPercent]. Amounts are minor units. */
data class BudgetStatus(val limit: Long, val spent: Long, val warnPercent: Int = 80) {
    val remaining: Long get() = limit - spent

    /** Whole percent of the limit spent, 0 when there is no limit. May exceed 100. */
    val percent: Int get() = if (limit <= 0) 0 else (spent * 100 / limit).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    val level: BudgetLevel
        get() = when {
            limit <= 0 -> BudgetLevel.OK
            spent >= limit -> BudgetLevel.OVER
            spent * 100 >= limit * warnPercent.coerceIn(1, 100) -> BudgetLevel.WARNING
            else -> BudgetLevel.OK
        }
}

/** When to tell the user. */
object BudgetAlerts {
    /**
     * The level to notify now, or null. A level is sent when spending rises to it ([after] above [before]) and it
     * was not sent before in the month ([lastNotified], OK when nothing was sent). So crossing the warning sends
     * one alert, crossing the limit sends one more, and going down and up again sends nothing new.
     */
    fun evaluate(before: BudgetLevel, after: BudgetLevel, lastNotified: BudgetLevel = BudgetLevel.OK): BudgetLevel? =
        if (after > before && after > lastNotified) after else null
}

/** The budgets that apply to a month: the one set for that month replaces the repeating one of the same scope. */
fun effectiveBudgets(budgets: List<BudgetEntity>, monthKey: String): List<BudgetEntity> =
    budgets.filter { it.month == null || it.month == monthKey }
        .groupBy { it.categoryId }
        .map { (_, group) -> group.firstOrNull { it.month == monthKey } ?: group.first() }
