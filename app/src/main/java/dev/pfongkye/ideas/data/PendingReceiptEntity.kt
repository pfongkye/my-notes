package dev.pfongkye.ideas.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/** Where a receipt that is read in the background stands. Stored as text. */
enum class PendingReceiptState { RUNNING, DONE, FAILED }

/**
 * A receipt photo that is being read, or was read, and waits for the user to check it. The photo stays in the receipt
 * store under [receiptPath] until the user saves or discards the draft. The draft fields are the ones the reading found,
 * all of them may be null. [problem] is the name of a `ReceiptProblem` when [state] is FAILED.
 */
/**
 * The SHA-256 of a receipt file that was imported from a share or the watched folder, remembered forever. The folder
 * scan uses it so a receipt the user discarded does not come back on the next check.
 */
@Entity(tableName = "imported_receipt_hash")
data class ImportedReceiptHashEntity(
    @PrimaryKey val hash: String,
    @ColumnInfo(name = "imported_at") val importedAt: Long,
)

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
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)
