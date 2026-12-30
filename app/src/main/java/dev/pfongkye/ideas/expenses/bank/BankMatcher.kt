package dev.pfongkye.ideas.expenses.bank

import dev.pfongkye.ideas.data.BankDao
import dev.pfongkye.ideas.data.BankTransactionEntity
import dev.pfongkye.ideas.data.ExpenseEntity
import kotlin.math.abs

/**
 * Finds the expense a bank movement is probably the payment of, and the other way round. The rule is deliberately
 * strict, because a wrong guess would hide a real purchase: the amount is exactly the same, the receipt date is at most
 * one day after the bank date or up to three days before it (a card payment is booked a few days later), and the
 * merchant labels are similar ([BankLabel.similar]). Nothing is linked from here, the result is only a suggestion.
 */
object BankMatcher {
    const val DAYS_BEFORE = 3L
    const val DAYS_AFTER = 1L

    /** True when a receipt dated [expenseDay] can be the payment booked or made on [bankDay]. */
    fun dateFits(bankDay: Long, expenseDay: Long): Boolean = expenseDay in (bankDay - DAYS_BEFORE)..(bankDay + DAYS_AFTER)

    /** The saved expense that looks like the movement, not yet attached to another movement. Null when none fits. */
    suspend fun expenseFor(dao: BankDao, amountMinor: Long, currency: String, dateDay: Long, label: String): ExpenseEntity? =
        dao.unattachedExpenses(amountMinor, currency, dateDay - DAYS_BEFORE, dateDay + DAYS_AFTER)
            .filter { BankLabel.similar(label, it.title) }
            .minByOrNull { abs(it.dateDay - dateDay) }

    /** The drafts a just saved expense can answer, closest date first. For a "Link to the bank movement?" offer. */
    suspend fun draftsFor(dao: BankDao, expense: ExpenseEntity): List<BankTransactionEntity> =
        dao.draftsInWindow(expense.amountMinor, expense.currency, expense.dateDay - DAYS_AFTER, expense.dateDay + DAYS_BEFORE)
            .filter { BankLabel.similar(it.label, expense.title) }
            .sortedBy { abs(it.dateDay - expense.dateDay) }
}
