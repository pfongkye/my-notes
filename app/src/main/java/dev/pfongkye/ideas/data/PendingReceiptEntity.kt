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
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)
