package dev.pfongkye.ideas.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** How an expense got into the app. Stored as text. */
enum class ExpenseSource { TEXT, VOICE, RECEIPT, BARCODE, BANK }

/**
 * A spending category. A [builtin] one is a default seeded in Kotlin on first use: its label is the translation of
 * [key] ("Food", "Groceries"...). A custom or renamed one shows its [name], the text the user typed. A renamed default
 * keeps its [key] so the default keywords still point to it. A removed category is [archived], never deleted, so the
 * expenses that use it keep their label.
 */
@Entity(tableName = "expense_category")
data class ExpenseCategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    @ColumnInfo(name = "icon_key") val iconKey: String,
    /** ARGB colour of the category in the charts. */
    val color: Int,
    val sort: Int,
    val builtin: Boolean,
    /** Key of the default category this one comes from, null for one the user made. */
    val key: String? = null,
    /** Removed by the user: hidden from the choices but still shown on the expenses that use it. */
    @ColumnInfo(defaultValue = "0") val archived: Boolean = false,
)

/**
 * One purchase. [amountMinor] is the whole amount paid in minor units (cents), so 3 breads at 1.20 is 360 with
 * [quantity] 3. [dateDay] is the epoch day of the purchase in the local time zone.
 */
@Entity(
    tableName = "expense",
    foreignKeys = [
        ForeignKey(
            entity = ExpenseCategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index("date_day"), Index("category_id")],
)
data class ExpenseEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    val currency: String,
    @ColumnInfo(name = "category_id") val categoryId: Long?,
    val title: String,
    val note: String = "",
    @ColumnInfo(name = "date_day") val dateDay: Long,
    val source: ExpenseSource = ExpenseSource.TEXT,
    @ColumnInfo(name = "receipt_path") val receiptPath: String? = null,
    val barcode: String? = null,
    val quantity: Int = 1,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/**
 * What the user decided for one merchant ([merchantKey], see `SimilarExpenses.merchantKey`): new expenses and bank
 * drafts of that merchant get [categoryId]. A [kept] row is the opposite: the user looked at expenses of the merchant
 * with other categories and chose to leave them, so it only silences the same prompt (same [categoryId]) and is never
 * used to pick a category. The row goes with its category (cascade); a removed category is only archived, and an
 * archived one is ignored when read.
 */
@Entity(
    tableName = "merchant_category",
    foreignKeys = [
        ForeignKey(
            entity = ExpenseCategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("category_id")],
)
data class MerchantCategoryEntity(
    @PrimaryKey @ColumnInfo(name = "merchant_key") val merchantKey: String,
    @ColumnInfo(name = "category_id") val categoryId: Long,
    @ColumnInfo(defaultValue = "0") val kept: Boolean = false,
    val updated: Long,
)

/**
 * A monthly limit. A null [categoryId] is the overall budget. A null [month] ("2025-03" otherwise) repeats every
 * month. The warning shows from [warnPercent] of the limit.
 */
@Entity(
    tableName = "budget",
    foreignKeys = [
        ForeignKey(
            entity = ExpenseCategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("category_id")],
)
data class BudgetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "category_id") val categoryId: Long?,
    val month: String?,
    @ColumnInfo(name = "limit_minor") val limitMinor: Long,
    @ColumnInfo(name = "warn_percent", defaultValue = "80") val warnPercent: Int = 80,
)

/** The last alert level (0 warning, 1 over) sent for a budget in a month, so it is not repeated. */
@Entity(
    tableName = "budget_alert_state",
    primaryKeys = ["budget_id", "month"],
    foreignKeys = [
        ForeignKey(
            entity = BudgetEntity::class,
            parentColumns = ["id"],
            childColumns = ["budget_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class BudgetAlertStateEntity(
    @ColumnInfo(name = "budget_id") val budgetId: Long,
    val month: String,
    /** Ordinal of the last notified `BudgetLevel`. */
    val level: Int,
)

/** Something bought before ("things already bought"). [key] is the barcode or the normalised name. */
@Entity(
    tableName = "purchased_item",
    foreignKeys = [
        ForeignKey(
            entity = ExpenseCategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index("category_id")],
)
data class PurchasedItemEntity(
    @PrimaryKey val key: String,
    val name: String,
    @ColumnInfo(name = "last_unit_price") val lastUnitPrice: Long,
    @ColumnInfo(name = "category_id") val categoryId: Long?,
    @ColumnInfo(name = "times_bought") val timesBought: Int,
    @ColumnInfo(name = "last_bought_at") val lastBoughtAt: Long,
    val barcode: String? = null,
)

/**
 * One product of a shop receipt, kept with the expense it was read from. Quantities are thousandths of [unit] (2000 with
 * no unit is two pieces, 80 with "kg" is 0.080 kg). Money is in minor units: [totalMinor] is the line before its
 * discount, [discountMinor] is what the receipt took off (0 when none) and [discountPercent] the printed "-60%" if any.
 * [position] keeps the receipt order. The lines go with the expense when it is deleted.
 */
@Entity(
    tableName = "receipt_line",
    foreignKeys = [
        ForeignKey(
            entity = ExpenseEntity::class,
            parentColumns = ["id"],
            childColumns = ["expense_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = ProductEntity::class,
            parentColumns = ["id"],
            childColumns = ["product_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index("expense_id"), Index("product_id")],
)
data class ReceiptLineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "expense_id") val expenseId: Long,
    val position: Int,
    val name: String,
    @ColumnInfo(name = "quantity_milli") val quantityMilli: Long,
    val unit: String?,
    @ColumnInfo(name = "unit_price_minor") val unitPriceMinor: Long,
    @ColumnInfo(name = "total_minor") val totalMinor: Long,
    @ColumnInfo(name = "discount_minor", defaultValue = "0") val discountMinor: Long = 0,
    @ColumnInfo(name = "discount_percent") val discountPercent: Int? = null,
    /** The product this line counts for in the inventory, null until it is resolved. */
    @ColumnInfo(name = "product_id") val productId: Long? = null,
)

/**
 * A product of the inventory: what receipt lines with the same normalised name are about. [normalisedKey] is the key
 * made when the product was created and never changes, even when the user renames the product ([displayName]). A null
 * [categoryId] means the category of each expense is used. [barcode] is linked when an expense with a barcode has one line.
 */
@Entity(
    tableName = "product",
    foreignKeys = [
        ForeignKey(
            entity = ExpenseCategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index(value = ["normalised_key"], unique = true), Index("category_id"), Index("barcode")],
)
data class ProductEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "normalised_key") val normalisedKey: String,
    @ColumnInfo(name = "category_id") val categoryId: Long? = null,
    val barcode: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/**
 * A normalised name that points to a product. Every product has one for its own key. Merging product A into B points the
 * aliases of A to B, so a later receipt that says A lands on B.
 */
@Entity(
    tableName = "product_alias",
    foreignKeys = [
        ForeignKey(
            entity = ProductEntity::class,
            parentColumns = ["id"],
            childColumns = ["product_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("product_id")],
)
data class ProductAliasEntity(
    @PrimaryKey @ColumnInfo(name = "alias_key") val aliasKey: String,
    @ColumnInfo(name = "product_id") val productId: Long,
)

/** A line of a receipt still waiting in a pending draft. It becomes a [ReceiptLineEntity] when the draft is saved. */
@Entity(
    tableName = "pending_receipt_line",
    foreignKeys = [
        ForeignKey(
            entity = PendingReceiptEntity::class,
            parentColumns = ["id"],
            childColumns = ["pending_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("pending_id")],
)
data class PendingReceiptLineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "pending_id") val pendingId: String,
    val position: Int,
    val name: String,
    @ColumnInfo(name = "quantity_milli") val quantityMilli: Long,
    val unit: String?,
    @ColumnInfo(name = "unit_price_minor") val unitPriceMinor: Long,
    @ColumnInfo(name = "total_minor") val totalMinor: Long,
    @ColumnInfo(name = "discount_minor", defaultValue = "0") val discountMinor: Long = 0,
    @ColumnInfo(name = "discount_percent") val discountPercent: Int? = null,
)

/**
 * What was read from the receipt of an expense: the file hash (so the same receipt is not imported again), the shop block
 * and how it was paid. It is kept next to the expense and not in it so that the household sync, which carries the expense
 * only, is unchanged (see the sync mapping). [bankTxId] is the bank movement the receipt was linked to, null when the
 * user saved the receipt on its own. The amount of the expense stays what the user confirmed or the bank paid, never
 * [receiptTotalMinor]. Removed with the expense (cascade).
 */
@Entity(
    tableName = "expense_receipt_info",
    foreignKeys = [
        ForeignKey(entity = ExpenseEntity::class, parentColumns = ["id"], childColumns = ["expense_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = BankTransactionEntity::class, parentColumns = ["id"], childColumns = ["bank_tx_id"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [Index("content_hash"), Index("bank_tx_id")],
)
data class ExpenseReceiptInfoEntity(
    @PrimaryKey @ColumnInfo(name = "expense_id") val expenseId: Long,
    @ColumnInfo(name = "content_hash") val contentHash: String? = null,
    @ColumnInfo(name = "store_name") val storeName: String? = null,
    @ColumnInfo(name = "store_address") val storeAddress: String? = null,
    @ColumnInfo(name = "store_postcode") val storePostcode: String? = null,
    @ColumnInfo(name = "store_town") val storeTown: String? = null,
    /** Epoch day printed on the receipt. The expense date may differ (a bank booking date). */
    @ColumnInfo(name = "receipt_day") val receiptDay: Long? = null,
    @ColumnInfo(name = "receipt_minute") val receiptMinute: Int? = null,
    @ColumnInfo(name = "receipt_total_minor") val receiptTotalMinor: Long? = null,
    @ColumnInfo(name = "pay_card_minor") val payCardMinor: Long? = null,
    @ColumnInfo(name = "pay_voucher_minor") val payVoucherMinor: Long? = null,
    @ColumnInfo(name = "pay_cash_minor") val payCashMinor: Long? = null,
    @ColumnInfo(name = "pay_other_minor") val payOtherMinor: Long? = null,
    @ColumnInfo(name = "discount_minor") val discountMinor: Long? = null,
    @ColumnInfo(name = "bank_tx_id") val bankTxId: Long? = null,
    @ColumnInfo(name = "linked_at") val linkedAt: Long? = null,
)
