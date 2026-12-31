package dev.pfongkye.ideas.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Where a bank movement stands. PENDING is a draft that waits for the user. CONFIRMED became an expense, LINKED was
 * matched to an expense that already existed, DISMISSED was refused. The last three are kept so a later sync does not
 * bring the movement back. Stored as text.
 */
enum class BankTxState { PENDING, CONFIRMED, LINKED, DISMISSED }

/**
 * One debit read from the bank, with what the app did with it. This table lives in the Room database, which is copied
 * into backups, so it holds no credential: no session id, no code, no IBAN. [accountRef] is a short hash of the IBAN
 * (the account uid changes with each consent, the IBAN does not, and a renewed consent must not import twice).
 *
 * [extKey] is the bank's own id (`transaction_id`, else `entry_reference`), null when the bank gave none, which is
 * common for pending movements. [fingerprint] is the content key (amount, currency, date, normalised label) used then.
 * [status] is the bank's `BOOK` or `PDNG`: a pending movement is updated in place when it is booked.
 */
@Entity(
    tableName = "bank_transaction",
    foreignKeys = [
        ForeignKey(entity = ExpenseEntity::class, parentColumns = ["id"], childColumns = ["expense_id"], onDelete = ForeignKey.SET_NULL),
        ForeignKey(entity = ExpenseEntity::class, parentColumns = ["id"], childColumns = ["match_expense_id"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [
        Index(value = ["account_ref", "ext_key"], unique = true),
        Index(value = ["account_ref", "fingerprint"]),
        Index("state"),
        Index("expense_id"),
        Index("match_expense_id"),
    ],
)
data class BankTransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "account_ref") val accountRef: String,
    @ColumnInfo(name = "ext_key") val extKey: String? = null,
    val fingerprint: String,
    val status: String,
    val state: BankTxState = BankTxState.PENDING,
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    val currency: String,
    @ColumnInfo(name = "date_day") val dateDay: Long,
    val label: String,
    /** The expense made (CONFIRMED) or matched (LINKED). */
    @ColumnInfo(name = "expense_id") val expenseId: Long? = null,
    /** An existing expense that looks like the same purchase, offered to the user. Never linked without a tap. */
    @ColumnInfo(name = "match_expense_id") val matchExpenseId: Long? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/**
 * A receipt and a bank movement the user said are not the same purchase, so [ReceiptLinkProposals] never offers the pair
 * again. [receiptKey] is the receipt file hash, or the id of the draft when the receipt has no hash. Removed with the
 * movement (cascade).
 */
@Entity(
    tableName = "receipt_link_rejection",
    primaryKeys = ["receipt_key", "bank_tx_id"],
    foreignKeys = [ForeignKey(entity = BankTransactionEntity::class, parentColumns = ["id"], childColumns = ["bank_tx_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("bank_tx_id")],
)
data class ReceiptLinkRejectionEntity(
    @ColumnInfo(name = "receipt_key") val receiptKey: String,
    @ColumnInfo(name = "bank_tx_id") val bankTxId: Long,
)
