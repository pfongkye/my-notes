package dev.pfongkye.ideas.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** Total spent in one category ([categoryId] null: no category). */
data class CategoryTotal(val categoryId: Long?, val total: Long)

/** Total spent on one day. */
data class DayTotal(val day: Long, val total: Long)

@Dao
interface ExpenseDao {
    // Categories
    @Query("SELECT COUNT(*) FROM expense_category")
    suspend fun categoryCount(): Int

    @Insert
    suspend fun insertCategories(categories: List<ExpenseCategoryEntity>)

    @Insert
    suspend fun insertCategory(category: ExpenseCategoryEntity): Long

    @Query("SELECT * FROM expense_category WHERE archived = 0 ORDER BY sort, id")
    fun observeActiveCategories(): Flow<List<ExpenseCategoryEntity>>

    @Query("SELECT * FROM expense_category WHERE archived = 0 ORDER BY sort, id")
    suspend fun activeCategories(): List<ExpenseCategoryEntity>

    @Update
    suspend fun updateCategory(category: ExpenseCategoryEntity)

    @Query("DELETE FROM budget WHERE category_id = :categoryId")
    suspend fun deleteBudgetsOfCategory(categoryId: Long)

    /** Every category, removed ones included, so expenses keep their label. */
    @Query("SELECT * FROM expense_category ORDER BY sort, id")
    fun observeCategories(): Flow<List<ExpenseCategoryEntity>>

    @Query("SELECT * FROM expense_category ORDER BY sort, id")
    suspend fun categories(): List<ExpenseCategoryEntity>

    // Expenses
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertExpense(expense: ExpenseEntity): Long

    @Update
    suspend fun updateExpense(expense: ExpenseEntity)

    @Delete
    suspend fun deleteExpense(expense: ExpenseEntity)

    @Query("SELECT * FROM expense WHERE id = :id")
    suspend fun expense(id: Long): ExpenseEntity?

    @Query("SELECT * FROM expense WHERE date_day BETWEEN :fromDay AND :toDay ORDER BY date_day DESC, created_at DESC, id DESC")
    fun observeRange(fromDay: Long, toDay: Long): Flow<List<ExpenseEntity>>

    @Query("SELECT category_id AS categoryId, SUM(amount_minor) AS total FROM expense WHERE date_day BETWEEN :fromDay AND :toDay GROUP BY category_id")
    fun observeTotalsByCategory(fromDay: Long, toDay: Long): Flow<List<CategoryTotal>>

    @Query("SELECT date_day AS day, SUM(amount_minor) AS total FROM expense WHERE date_day BETWEEN :fromDay AND :toDay GROUP BY date_day ORDER BY date_day")
    fun observeTotalsByDay(fromDay: Long, toDay: Long): Flow<List<DayTotal>>

    @Query("SELECT COALESCE(SUM(amount_minor), 0) FROM expense WHERE date_day BETWEEN :fromDay AND :toDay")
    suspend fun sumRange(fromDay: Long, toDay: Long): Long

    @Query("SELECT COALESCE(SUM(amount_minor), 0) FROM expense WHERE category_id = :categoryId AND date_day BETWEEN :fromDay AND :toDay")
    suspend fun sumRangeCategory(fromDay: Long, toDay: Long, categoryId: Long): Long

    @Query("SELECT COUNT(*) FROM expense")
    suspend fun expenseCount(): Int

    @Query("SELECT COUNT(*) FROM expense")
    fun observeExpenseCount(): Flow<Int>

    // Budgets
    @Query("SELECT * FROM budget")
    fun observeBudgets(): Flow<List<BudgetEntity>>

    @Query("SELECT * FROM budget")
    suspend fun budgets(): List<BudgetEntity>

    @Query("SELECT * FROM budget WHERE category_id IS :categoryId AND month IS :month LIMIT 1")
    suspend fun budgetFor(categoryId: Long?, month: String?): BudgetEntity?

    @Insert
    suspend fun insertBudget(budget: BudgetEntity): Long

    @Update
    suspend fun updateBudget(budget: BudgetEntity)

    @Query("DELETE FROM budget WHERE id = :id")
    suspend fun deleteBudget(id: Long)

    @Query("SELECT level FROM budget_alert_state WHERE budget_id = :budgetId AND month = :month")
    suspend fun alertLevel(budgetId: Long, month: String): Int?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putAlertState(state: BudgetAlertStateEntity)

    // Things already bought
    @Query("SELECT * FROM purchased_item ORDER BY times_bought DESC, last_bought_at DESC")
    fun observePurchasedItems(): Flow<List<PurchasedItemEntity>>

    @Query("SELECT * FROM purchased_item ORDER BY times_bought DESC, last_bought_at DESC")
    suspend fun purchasedItems(): List<PurchasedItemEntity>

    @Query("SELECT * FROM purchased_item WHERE `key` = :key")
    suspend fun purchasedItem(key: String): PurchasedItemEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putPurchasedItem(item: PurchasedItemEntity)

    @Query("DELETE FROM purchased_item WHERE `key` = :key")
    suspend fun deletePurchasedItem(key: String)

    // Receipts read in the background
    @Query("SELECT * FROM pending_receipt ORDER BY created_at DESC, id")
    fun observePendingReceipts(): Flow<List<PendingReceiptEntity>>

    @Query("SELECT * FROM pending_receipt WHERE id = :id")
    suspend fun pendingReceipt(id: String): PendingReceiptEntity?

    @Query("SELECT * FROM pending_receipt WHERE state = 'RUNNING'")
    suspend fun runningPendingReceipts(): List<PendingReceiptEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putPendingReceipt(pending: PendingReceiptEntity)

    /** Updates an existing row only. Unlike [putPendingReceipt] it never brings back a row deleted meanwhile. Returns the rows changed. */
    @Update
    suspend fun updatePendingReceipt(pending: PendingReceiptEntity): Int

    @Query("DELETE FROM pending_receipt WHERE id = :id")
    suspend fun deletePendingReceipt(id: String)

    @Query("SELECT receipt_path FROM pending_receipt")
    suspend fun pendingReceiptPaths(): List<String>

    @Query("DELETE FROM pending_receipt")
    suspend fun clearPendingReceipts()

    // Product lines of receipts
    @Query("SELECT * FROM receipt_line WHERE expense_id = :expenseId ORDER BY position, id")
    suspend fun receiptLines(expenseId: Long): List<ReceiptLineEntity>

    @Insert
    suspend fun insertReceiptLines(lines: List<ReceiptLineEntity>)

    @Query("DELETE FROM receipt_line WHERE expense_id = :expenseId")
    suspend fun deleteReceiptLines(expenseId: Long)

    /**
     * Writes the expense and its lines together. [lines] null keeps the lines the expense has: the REPLACE of an existing
     * row deletes it first, which would drop its lines through the cascade.
     */
    @Transaction
    suspend fun saveExpense(expense: ExpenseEntity, lines: List<ReceiptLineEntity>?): Long {
        val kept = lines ?: if (expense.id != 0L) receiptLines(expense.id) else emptyList()
        val id = upsertExpense(expense)
        deleteReceiptLines(id)
        insertReceiptLines(kept.map { it.copy(id = 0, expenseId = id) })
        return id
    }

    @Query("SELECT * FROM pending_receipt_line ORDER BY pending_id, position, id")
    fun observePendingLines(): Flow<List<PendingReceiptLineEntity>>

    @Query("SELECT * FROM pending_receipt_line WHERE pending_id = :pendingId ORDER BY position, id")
    suspend fun pendingLines(pendingId: String): List<PendingReceiptLineEntity>

    @Insert
    suspend fun insertPendingLines(lines: List<PendingReceiptLineEntity>)

    @Query("DELETE FROM pending_receipt_line WHERE pending_id = :pendingId")
    suspend fun deletePendingLines(pendingId: String)

    /** Updates the draft row and replaces its lines in one step. Returns the rows changed, 0 when the draft is gone. */
    @Transaction
    suspend fun updatePendingWithLines(pending: PendingReceiptEntity, lines: List<PendingReceiptLineEntity>): Int {
        val changed = updatePendingReceipt(pending)
        if (changed > 0) {
            deletePendingLines(pending.id)
            insertPendingLines(lines)
        }
        return changed
    }

    // Reset
    @Query("DELETE FROM expense")
    suspend fun clearExpenses()

    @Query("DELETE FROM budget")
    suspend fun clearBudgets()

    @Query("DELETE FROM purchased_item")
    suspend fun clearPurchasedItems()

    @Query("DELETE FROM expense_category")
    suspend fun clearCategories()

    @Query("SELECT receipt_path FROM expense WHERE receipt_path IS NOT NULL")
    suspend fun receiptPaths(): List<String>

    /** Removes every row of the module. Budgets cascade to their alert state. */
    @Transaction
    suspend fun clearAll() {
        clearExpenses()
        clearPurchasedItems()
        clearBudgets()
        clearCategories()
        clearPendingReceipts()
    }
}
