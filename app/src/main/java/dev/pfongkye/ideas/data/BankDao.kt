package dev.pfongkye.ideas.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface BankDao {
    @Insert
    suspend fun insert(tx: BankTransactionEntity): Long

    @Update
    suspend fun update(tx: BankTransactionEntity)

    @Query("SELECT * FROM bank_transaction WHERE id = :id")
    suspend fun transaction(id: Long): BankTransactionEntity?

    @Query("SELECT * FROM bank_transaction WHERE account_ref = :ref AND ext_key = :key")
    suspend fun byExtKey(ref: String, key: String): BankTransactionEntity?

    @Query("SELECT * FROM bank_transaction WHERE account_ref = :ref AND fingerprint = :fingerprint ORDER BY id LIMIT 1")
    suspend fun byFingerprint(ref: String, fingerprint: String): BankTransactionEntity?

    /** Movements the bank still calls pending with this amount, the candidates for "the same movement, now booked". */
    @Query("SELECT * FROM bank_transaction WHERE account_ref = :ref AND status = 'PDNG' AND amount_minor = :amountMinor AND currency = :currency ORDER BY id")
    suspend fun pendingByAmount(ref: String, amountMinor: Long, currency: String): List<BankTransactionEntity>

    @Query("SELECT * FROM bank_transaction WHERE state = 'PENDING' ORDER BY date_day DESC, id DESC")
    fun observeDrafts(): Flow<List<BankTransactionEntity>>

    @Query("SELECT * FROM bank_transaction WHERE state = 'PENDING' ORDER BY date_day DESC, id DESC")
    suspend fun drafts(): List<BankTransactionEntity>

    /**
     * Expenses with exactly this amount in a date window that no bank movement is attached to yet, so one expense never
     * answers two movements.
     */
    @Query(
        "SELECT * FROM expense WHERE amount_minor = :amountMinor AND currency = :currency AND date_day BETWEEN :fromDay AND :toDay " +
            "AND id NOT IN (SELECT expense_id FROM bank_transaction WHERE expense_id IS NOT NULL) ORDER BY date_day DESC, id DESC",
    )
    suspend fun unattachedExpenses(amountMinor: Long, currency: String, fromDay: Long, toDay: Long): List<ExpenseEntity>

    /** Drafts waiting for the user with this amount in a date window. */
    @Query(
        "SELECT * FROM bank_transaction WHERE state = 'PENDING' AND amount_minor = :amountMinor AND currency = :currency " +
            "AND date_day BETWEEN :fromDay AND :toDay ORDER BY date_day DESC, id DESC",
    )
    suspend fun draftsInWindow(amountMinor: Long, currency: String, fromDay: Long, toDay: Long): List<BankTransactionEntity>

    /** How many bank movements already point at this expense (made from it or linked to it). */
    @Query("SELECT COUNT(*) FROM bank_transaction WHERE expense_id = :expenseId")
    suspend fun attachedCount(expenseId: Long): Int

    /**
     * The movements a receipt can be linked to: drafts, and confirmed ones whose expense came from the bank and has no
     * receipt yet. Linked and dismissed movements are never candidates.
     */
    @Query(
        "SELECT * FROM bank_transaction WHERE state = 'PENDING' OR (state = 'CONFIRMED' AND expense_id IN " +
            "(SELECT id FROM expense WHERE source = 'BANK' AND id NOT IN (SELECT expense_id FROM expense_receipt_info))) " +
            "ORDER BY date_day DESC, id DESC",
    )
    suspend fun receiptLinkCandidates(): List<BankTransactionEntity>

    @Query("SELECT * FROM receipt_link_rejection")
    suspend fun linkRejections(): List<ReceiptLinkRejectionEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun rejectLink(rejection: ReceiptLinkRejectionEntity)

    @Query("DELETE FROM bank_transaction")
    suspend fun clear()
}
