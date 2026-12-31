package dev.pfongkye.ideas.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/** Where a receipt that is read in the background stands. Stored as text. */
enum class PendingReceiptState { RUNNING, DONE, FAILED }

/**
 * The SHA-256 of a receipt file that was imported from a share or the watched folder, remembered forever. The folder
 * scan uses it so a receipt the user discarded does not come back on the next check.
 */
@Entity(tableName = "imported_receipt_hash")
data class ImportedReceiptHashEntity(
    @PrimaryKey val hash: String,
    @ColumnInfo(name = "imported_at") val importedAt: Long,
)

/**
 * A receipt photo that is being read, or was read, and waits for the user to check it. The photo stays in the receipt
 * store under [receiptPath] until the user saves or discards the draft. The draft fields are the ones the reading found,
 * all of them may be null. [problem] is the name of a `ReceiptProblem` when [state] is FAILED.
 */
@Entity(tableName = "pending_receipt")
data class PendingReceiptEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "receipt_path") val receiptPath: String,
    val state: PendingReceiptState,
    val problem: String? = null,
    @ColumnInfo(name = "amount_minor") val amountMinor: Long? = null,
    val title: String? = null,
    @ColumnInfo(name = "category_id") val categoryId: Long? = null,
    @ColumnInfo(name = "category_key") val categoryKey: String? = null,
    @ColumnInfo(name = "date_day") val dateDay: Long? = null,
    val quantity: Int? = null,
    /** SHA-256 (hex) of the receipt file, set by the import paths so the same file is not imported twice. */
    @ColumnInfo(name = "content_hash") val contentHash: String? = null,
    /** The shop block read from the receipt. The date is [dateDay]. */
    @ColumnInfo(name = "store_name") val storeName: String? = null,
    @ColumnInfo(name = "store_address") val storeAddress: String? = null,
    @ColumnInfo(name = "store_postcode") val storePostcode: String? = null,
    @ColumnInfo(name = "store_town") val storeTown: String? = null,
    /** Time of day of the purchase in minutes from midnight. */
    @ColumnInfo(name = "receipt_minute") val receiptMinute: Int? = null,
    /** How the receipt was paid, in minor units. [receiptTotalMinor] is the amount paid in all, see `ReceiptPayments`. */
    @ColumnInfo(name = "receipt_total_minor") val receiptTotalMinor: Long? = null,
    @ColumnInfo(name = "pay_card_minor") val payCardMinor: Long? = null,
    @ColumnInfo(name = "pay_voucher_minor") val payVoucherMinor: Long? = null,
    @ColumnInfo(name = "pay_cash_minor") val payCashMinor: Long? = null,
    @ColumnInfo(name = "pay_other_minor") val payOtherMinor: Long? = null,
    @ColumnInfo(name = "discount_minor") val discountMinor: Long? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)
