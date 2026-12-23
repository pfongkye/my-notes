package dev.pfongkye.ideas.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** How an expense got into the app. Stored as text. */
enum class ExpenseSource { TEXT, VOICE, RECEIPT, BARCODE }

/**
 * A spending category. [builtin] ones are seeded in Kotlin on first use and their [name] is a stable key
 * ("Food", "Water"...) that the screens translate. A custom category keeps the name the user typed.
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
