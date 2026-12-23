package dev.pfongkye.ideas.expenses

import dev.pfongkye.ideas.data.BudgetAlertStateEntity
import dev.pfongkye.ideas.data.BudgetEntity
import dev.pfongkye.ideas.data.ExpenseCategoryEntity
import dev.pfongkye.ideas.data.ExpenseDao
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.PurchasedItemEntity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Currency
import java.util.Locale

/** A budget that just reached [level]. The screens show it and the notifier posts it. */
data class BudgetAlertEvent(val budget: BudgetEntity, val month: String, val level: BudgetLevel, val status: BudgetStatus)

/** Stores expenses, keeps the items bought before and the budgets, and says which budgets just crossed a threshold. */
class ExpenseRepository(
    val dao: ExpenseDao,
    val receipts: ReceiptStore? = null,
    /** The currency code new expenses use. */
    val currency: () -> String = { defaultCurrency() },
) {
    /** Makes the read, write, read sequence of [save] run one at a time, so two quick saves cannot see the same "before" level. */
    private val saveLock = Mutex()

    /** Adds the default categories the first time. Safe to call again. */
    suspend fun ensureSeeded() {
        if (dao.categoryCount() > 0) return
        dao.insertCategories(
            ExpenseCategories.defaults.mapIndexed { i, c ->
                ExpenseCategoryEntity(name = c.name, iconKey = c.iconKey, color = c.color, sort = i, builtin = true)
            },
        )
    }

    /**
     * Inserts a new expense (id 0) or replaces an existing one, updates the items bought before for a new one, and returns
     * the budgets that crossed a threshold for the first time this month.
     */
    suspend fun save(expense: ExpenseEntity): List<BudgetAlertEvent> = saveLock.withLock {
        val old = if (expense.id != 0L) dao.expense(expense.id) else null
        val scopes = listOfNotNull(MonthRange.ofEpochDay(expense.dateDay) to expense.categoryId, old?.let { MonthRange.ofEpochDay(it.dateDay) to it.categoryId }).distinct()
        val before = scopes.associateWith { statuses(it.first, it.second) }
        val id = dao.upsertExpense(expense)
        if (old == null) rememberItem(expense.copy(id = id))
        // A receipt that was replaced or removed in the edit is no longer needed.
        if (old?.receiptPath != null && old.receiptPath != expense.receiptPath) receipts?.delete(old.receiptPath)
        val events = mutableListOf<BudgetAlertEvent>()
        for (scope in scopes) {
            val after = statuses(scope.first, scope.second)
            val month = scope.first.key
            for ((budget, status) in after) {
                val previous = before.getValue(scope).entries.firstOrNull { it.key.id == budget.id }?.value?.level ?: BudgetLevel.OK
                val last = dao.alertLevel(budget.id, month)?.let { BudgetLevel.entries[it] } ?: BudgetLevel.OK
                val notify = BudgetAlerts.evaluate(previous, status.level, last) ?: continue
                dao.putAlertState(BudgetAlertStateEntity(budget.id, month, notify.ordinal))
                events += BudgetAlertEvent(budget, month, notify, status)
            }
        }
        events
    }

    /** Deletes the row. The receipt file stays until [finalizeDelete], so that undo can bring the expense back whole. */
    suspend fun delete(expense: ExpenseEntity) = dao.deleteExpense(expense)

    /** The undo time of a deleted expense is over: deletes its receipt file. */
    fun finalizeDelete(expense: ExpenseEntity) = receipts?.delete(expense.receiptPath)

    /** What was bought with this barcode, or null. */
    suspend fun itemByBarcode(code: String): PurchasedItemEntity? = dao.purchasedItem(code)

    /** Deletes the receipt files no expense refers to. */
    /** Deletes receipt files no expense refers to. Files younger than [minAgeMs] stay, they may belong to an open sheet. */
    suspend fun sweepReceipts(minAgeMs: Long = RECEIPT_SWEEP_MIN_AGE_MS) = receipts?.sweep(dao.receiptPaths().toSet(), minAgeMs)

    /** Puts back a deleted expense with its id (undo). Does not alert. */
    suspend fun restore(expense: ExpenseEntity) {
        dao.upsertExpense(expense)
    }

    /** Spent against each budget that applies to [month] and [categoryId] (the overall budget and the category one). */
    suspend fun statuses(month: MonthRange, categoryId: Long?): Map<BudgetEntity, BudgetStatus> {
        val applicable = effectiveBudgets(dao.budgets(), month.key).filter { it.categoryId == null || it.categoryId == categoryId }
        return applicable.associateWith { b ->
            val spent = if (b.categoryId == null) dao.sumRange(month.startDay, month.endDay) else dao.sumRangeCategory(month.startDay, month.endDay, b.categoryId)
            BudgetStatus(b.limitMinor, spent, b.warnPercent)
        }
    }

    /** Sets, or removes when [limitMinor] is null or not positive, the repeating monthly limit of a category (null: overall). */
    suspend fun setBudget(categoryId: Long?, limitMinor: Long?, warnPercent: Int) {
        val existing = dao.budgetFor(categoryId, null)
        when {
            limitMinor == null || limitMinor <= 0 -> existing?.let { dao.deleteBudget(it.id) }
            existing == null -> dao.insertBudget(BudgetEntity(categoryId = categoryId, month = null, limitMinor = limitMinor, warnPercent = warnPercent.coerceIn(1, 100)))
            else -> dao.updateBudget(existing.copy(limitMinor = limitMinor, warnPercent = warnPercent.coerceIn(1, 100)))
        }
    }

    /** Remembers what was bought so it can be added again in one tap. The key is the barcode or the normalised name. */
    private suspend fun rememberItem(expense: ExpenseEntity) {
        val name = expense.title.trim()
        if (name.isEmpty()) return
        val key = expense.barcode?.takeIf { it.isNotBlank() } ?: ExpenseTextParser.normalize(name)
        val unit = expense.amountMinor / expense.quantity.coerceAtLeast(1)
        val old = dao.purchasedItem(key)
        dao.putPurchasedItem(
            PurchasedItemEntity(
                key = key,
                name = name,
                lastUnitPrice = unit,
                categoryId = expense.categoryId ?: old?.categoryId,
                timesBought = (old?.timesBought ?: 0) + 1,
                lastBoughtAt = expense.dateDay,
                barcode = expense.barcode ?: old?.barcode,
            ),
        )
    }

    /** Words the parser compares a typed title with. */
    suspend fun history(): List<HistoryItem> = dao.purchasedItems().map { HistoryItem(it.name, it.categoryId) }

    /** Deletes every expense, budget, item and custom category, then restores the default categories. */
    suspend fun deleteAll() {
        dao.clearAll()
        receipts?.clear()
        ensureSeeded()
    }

    companion object {
        const val RECEIPT_SWEEP_MIN_AGE_MS = 24L * 60 * 60 * 1000

        /** The currency of the phone's region, or EUR when there is none. */
        fun defaultCurrency(locale: Locale = Locale.getDefault()): String =
            runCatching { Currency.getInstance(locale).currencyCode }.getOrDefault("EUR")
    }
}
