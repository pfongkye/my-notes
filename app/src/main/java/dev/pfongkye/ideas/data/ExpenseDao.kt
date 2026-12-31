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

/**
 * What one product bought in one month adds up to, for one [unit] ("" for pieces, "kg" and so on, never mixed).
 * [month] is "2025-03". [spentMinor] is after the receipt discounts, [discountMinor] is what they took off. [categoryId]
 * is the category of the product, else the one of the expenses.
 */
data class ProductMonthRow(
    val productId: Long,
    val month: String,
    val unit: String,
    val categoryId: Long?,
    val quantityMilli: Long,
    val purchases: Int,
    val spentMinor: Long,
    val discountMinor: Long,
)

/** A product ranked over a period. [unit] is "" for pieces. */
data class ProductRank(val productId: Long, val unit: String, val quantityMilli: Long, val spentMinor: Long, val purchases: Int)

/** The unit price printed on the latest line of a product, with the day of that purchase. */
data class ProductLastPrice(val productId: Long, val unit: String, val unitPriceMinor: Long, val day: Long)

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

    /** The expenses with this amount and currency in a date window: the candidates for "is this received expense one we have". */
    @Query("SELECT * FROM expense WHERE currency = :currency AND amount_minor = :amountMinor AND date_day BETWEEN :fromDay AND :toDay ORDER BY id")
    suspend fun expensesLike(currency: String, amountMinor: Long, fromDay: Long, toDay: Long): List<ExpenseEntity>

    /** Every expense, for finding the ones that look like another. */
    @Query("SELECT * FROM expense")
    suspend fun allExpenses(): List<ExpenseEntity>

    @Query("SELECT * FROM merchant_category WHERE merchant_key = :key")
    suspend fun merchantCategory(key: String): MerchantCategoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putMerchantCategory(row: MerchantCategoryEntity)

    /** Sets the category of these expenses in one statement. */
    @Query("UPDATE expense SET category_id = :categoryId WHERE id IN (:ids)")
    suspend fun setCategory(ids: List<Long>, categoryId: Long)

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

    @Query("SELECT COUNT(*) FROM pending_receipt WHERE content_hash = :hash")
    suspend fun pendingWithHash(hash: String): Int

    @Query("SELECT COUNT(*) FROM expense_receipt_info WHERE content_hash = :hash")
    suspend fun receiptInfoWithHash(hash: String): Int

    @Query("SELECT * FROM expense_receipt_info WHERE expense_id = :expenseId")
    suspend fun receiptInfo(expenseId: Long): ExpenseReceiptInfoEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putReceiptInfo(info: ExpenseReceiptInfoEntity)

    /** Writes the receipt info of a saved expense and removes the draft it came from, in one transaction. */
    @Transaction
    suspend fun putReceiptInfoAndDeletePending(info: ExpenseReceiptInfoEntity?, pendingId: String) {
        if (info != null) putReceiptInfo(info)
        deletePendingReceipt(pendingId)
    }

    @Query("DELETE FROM expense_receipt_info WHERE expense_id = :expenseId")
    suspend fun deleteReceiptInfo(expenseId: Long)

    @Query("SELECT COUNT(*) FROM bank_transaction WHERE id = :id")
    suspend fun bankTransactionCount(id: Long): Int

    /** Read receipts with a date, waiting to be saved: the receipts a bank movement can be linked to. */
    @Query("SELECT * FROM pending_receipt WHERE state = 'DONE' AND date_day IS NOT NULL ORDER BY created_at DESC, id")
    suspend fun linkablePendingReceipts(): List<PendingReceiptEntity>

    /** Saved receipt expenses that carry receipt info but no bank movement, and that no movement was linked to by the older dialog. */
    @Query(
        "SELECT e.* FROM expense e JOIN expense_receipt_info i ON i.expense_id = e.id WHERE e.source = 'RECEIPT' AND i.bank_tx_id IS NULL " +
            "AND e.id NOT IN (SELECT expense_id FROM bank_transaction WHERE state = 'LINKED' AND expense_id IS NOT NULL) ORDER BY e.date_day DESC, e.id DESC",
    )
    suspend fun linkableReceiptExpenses(): List<ExpenseEntity>

    @Query("SELECT COUNT(*) FROM imported_receipt_hash WHERE hash = :hash")
    suspend fun importedHashCount(hash: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun rememberImportedHash(entity: ImportedReceiptHashEntity)

    @Query("DELETE FROM imported_receipt_hash")
    suspend fun clearImportedHashes()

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

    // Product inventory
    @Query("SELECT * FROM product WHERE id = :id")
    suspend fun product(id: Long): ProductEntity?

    @Query("SELECT * FROM product ORDER BY display_name COLLATE NOCASE, id")
    fun observeProducts(): Flow<List<ProductEntity>>

    @Query("SELECT * FROM product ORDER BY display_name COLLATE NOCASE, id")
    suspend fun products(): List<ProductEntity>

    @Query("SELECT * FROM product WHERE barcode = :barcode ORDER BY id LIMIT 1")
    suspend fun productByBarcode(barcode: String): ProductEntity?

    @Query("SELECT * FROM product_alias")
    suspend fun aliases(): List<ProductAliasEntity>

    @Query("SELECT product_id FROM product_alias WHERE alias_key = :key")
    suspend fun aliasTarget(key: String): Long?

    @Insert
    suspend fun insertProduct(product: ProductEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putAlias(alias: ProductAliasEntity)

    @Update
    suspend fun updateProduct(product: ProductEntity)

    @Query("UPDATE product_alias SET product_id = :target WHERE product_id = :source")
    suspend fun repointAliases(source: Long, target: Long)

    @Query("UPDATE receipt_line SET product_id = :target WHERE product_id = :source")
    suspend fun repointLines(source: Long, target: Long)

    /** Removes those of [ids] that no receipt line refers to (their aliases go with them). */
    @Query("DELETE FROM product WHERE id IN (:ids) AND id NOT IN (SELECT product_id FROM receipt_line WHERE product_id IS NOT NULL)")
    suspend fun deleteUnusedProducts(ids: List<Long>)

    @Query("DELETE FROM product WHERE id = :id")
    suspend fun deleteProduct(id: Long)

    /** Moves the lines, the aliases and a missing category or barcode of [source] to [target], then removes [source]. */
    @Transaction
    suspend fun mergeProducts(source: ProductEntity, target: ProductEntity) {
        repointLines(source.id, target.id)
        repointAliases(source.id, target.id)
        putAlias(ProductAliasEntity(source.normalisedKey, target.id))
        val merged = target.copy(categoryId = target.categoryId ?: source.categoryId, barcode = target.barcode ?: source.barcode)
        if (merged != target) updateProduct(merged)
        deleteProduct(source.id)
    }

    /**
     * One row per product, month, unit and category over [fromDay]..[toDay]. Only lines of saved expenses count, so a
     * deleted expense leaves no trace. A month with no purchase has no row, the forecast treats it as zero.
     */
    @Query(
        """
        SELECT rl.product_id AS productId,
               strftime('%Y-%m', e.date_day * 86400, 'unixepoch') AS month,
               COALESCE(rl.unit, '') AS unit,
               COALESCE(p.category_id, e.category_id) AS categoryId,
               SUM(rl.quantity_milli) AS quantityMilli,
               COUNT(DISTINCT rl.expense_id) AS purchases,
               SUM(rl.total_minor - rl.discount_minor) AS spentMinor,
               SUM(rl.discount_minor) AS discountMinor
        FROM receipt_line rl
        JOIN expense e ON e.id = rl.expense_id
        JOIN product p ON p.id = rl.product_id
        WHERE e.date_day BETWEEN :fromDay AND :toDay
        GROUP BY rl.product_id, month, COALESCE(rl.unit, ''), COALESCE(p.category_id, e.category_id)
        ORDER BY month, rl.product_id
        """,
    )
    fun observeProductMonths(fromDay: Long, toDay: Long): Flow<List<ProductMonthRow>>

    @Query(
        """
        SELECT rl.product_id AS productId,
               strftime('%Y-%m', e.date_day * 86400, 'unixepoch') AS month,
               COALESCE(rl.unit, '') AS unit,
               COALESCE(p.category_id, e.category_id) AS categoryId,
               SUM(rl.quantity_milli) AS quantityMilli,
               COUNT(DISTINCT rl.expense_id) AS purchases,
               SUM(rl.total_minor - rl.discount_minor) AS spentMinor,
               SUM(rl.discount_minor) AS discountMinor
        FROM receipt_line rl
        JOIN expense e ON e.id = rl.expense_id
        JOIN product p ON p.id = rl.product_id
        WHERE e.date_day BETWEEN :fromDay AND :toDay
        GROUP BY rl.product_id, month, COALESCE(rl.unit, ''), COALESCE(p.category_id, e.category_id)
        ORDER BY month, rl.product_id
        """,
    )
    suspend fun productMonths(fromDay: Long, toDay: Long): List<ProductMonthRow>

    /** The [limit] products that cost the most over the period, after discounts. */
    @Query(
        """
        SELECT rl.product_id AS productId, COALESCE(rl.unit, '') AS unit, SUM(rl.quantity_milli) AS quantityMilli,
               SUM(rl.total_minor - rl.discount_minor) AS spentMinor, COUNT(DISTINCT rl.expense_id) AS purchases
        FROM receipt_line rl JOIN expense e ON e.id = rl.expense_id
        WHERE rl.product_id IS NOT NULL AND e.date_day BETWEEN :fromDay AND :toDay
        GROUP BY rl.product_id, COALESCE(rl.unit, '')
        ORDER BY spentMinor DESC, rl.product_id
        LIMIT :limit
        """,
    )
    suspend fun topBySpend(fromDay: Long, toDay: Long, limit: Int): List<ProductRank>

    /** The [limit] products bought most over the period in one [unit] ("" for pieces). Units are never added together. */
    @Query(
        """
        SELECT rl.product_id AS productId, COALESCE(rl.unit, '') AS unit, SUM(rl.quantity_milli) AS quantityMilli,
               SUM(rl.total_minor - rl.discount_minor) AS spentMinor, COUNT(DISTINCT rl.expense_id) AS purchases
        FROM receipt_line rl JOIN expense e ON e.id = rl.expense_id
        WHERE rl.product_id IS NOT NULL AND COALESCE(rl.unit, '') = :unit AND e.date_day BETWEEN :fromDay AND :toDay
        GROUP BY rl.product_id
        ORDER BY quantityMilli DESC, rl.product_id
        LIMIT :limit
        """,
    )
    suspend fun topByQuantity(fromDay: Long, toDay: Long, unit: String, limit: Int): List<ProductRank>

    /** The unit price of the latest purchase of each product and unit. */
    @Query(
        """
        SELECT rl.product_id AS productId, COALESCE(rl.unit, '') AS unit, rl.unit_price_minor AS unitPriceMinor, e.date_day AS day
        FROM receipt_line rl JOIN expense e ON e.id = rl.expense_id
        WHERE rl.product_id IS NOT NULL AND rl.id = (
            SELECT rl2.id FROM receipt_line rl2 JOIN expense e2 ON e2.id = rl2.expense_id
            WHERE rl2.product_id = rl.product_id AND COALESCE(rl2.unit, '') = COALESCE(rl.unit, '')
            ORDER BY e2.date_day DESC, rl2.id DESC LIMIT 1)
        """,
    )
    suspend fun lastPrices(): List<ProductLastPrice>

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

    @Query("DELETE FROM product")
    suspend fun clearProducts()

    @Query("SELECT receipt_path FROM expense WHERE receipt_path IS NOT NULL")
    suspend fun receiptPaths(): List<String>

    @Query("DELETE FROM bank_transaction")
    suspend fun clearBankTransactions()

    @Query("DELETE FROM merchant_category")
    suspend fun clearMerchantCategories()

    /** Removes every row of the module. Budgets cascade to their alert state. */
    @Transaction
    suspend fun clearAll() {
        clearBankTransactions()
        clearMerchantCategories()
        clearExpenses()
        clearProducts()
        clearPurchasedItems()
        clearBudgets()
        clearCategories()
        clearPendingReceipts()
        clearImportedHashes()
    }
}
