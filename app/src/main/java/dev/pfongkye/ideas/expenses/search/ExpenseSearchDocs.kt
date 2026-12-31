package dev.pfongkye.ideas.expenses.search

import androidx.room.Dao
import androidx.room.Query
import dev.pfongkye.ideas.data.EmbeddingKind
import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.expenses.bank.BankLabel

/**
 * One thing the expense search can find: an expense, a receipt product or a pending bank draft. [text] is what both
 * the keyword search and the embedding read (see [ExpenseEmbeddingText]). The amount and the date are never in it:
 * they are fields for the filters, because a model has no use for "1250" and a changed amount must not cost a re-embed.
 *
 * [openExpenseId] is the expense to open when the hit is tapped: the expense itself, the latest expense that bought the
 * product, or null for a draft (it opens in the bank drafts list).
 */
class ExpenseDoc(
    val kind: EmbeddingKind,
    val id: Long,
    val title: String,
    /** The category name of an expense, shown under the title. Empty for a product and a draft. */
    val subtitle: String,
    val text: String,
    val dateDay: Long,
    val amountMinor: Long,
    val currency: String,
    val categoryId: Long?,
    val openExpenseId: Long?,
) {
    /** `KIND:id`, the key the vector search and the fusion use. */
    val key: String get() = "${kind.name}:$id"
}

class ExpenseRow(
    val id: Long,
    val title: String,
    val note: String,
    val dateDay: Long,
    val amountMinor: Long,
    val currency: String,
    val categoryId: Long?,
    val categoryName: String?,
)

class LineRow(val id: Long, val expenseId: Long, val productId: Long?, val name: String, val netMinor: Long)

class ProductRow(val id: Long, val displayName: String, val categoryId: Long?, val latestLineId: Long)

class DraftRow(val id: Long, val label: String, val dateDay: Long, val amountMinor: Long, val currency: String)

/** Reads what the expense search needs in a few queries. It does not touch the existing expense queries. */
@Dao
interface ExpenseSearchDao {
    @Query(
        "SELECT e.id AS id, e.title AS title, e.note AS note, e.date_day AS dateDay, e.amount_minor AS amountMinor," +
            " e.currency AS currency, e.category_id AS categoryId, c.name AS categoryName" +
            " FROM expense e LEFT JOIN expense_category c ON c.id = e.category_id ORDER BY e.id",
    )
    suspend fun expenses(): List<ExpenseRow>

    @Query(
        "SELECT id, expense_id AS expenseId, product_id AS productId, name, total_minor - discount_minor AS netMinor" +
            " FROM receipt_line ORDER BY expense_id, position, id",
    )
    suspend fun lines(): List<LineRow>

    /** Products with at least one line, and the line of the most recent expense (date, then id) that bought each. */
    @Query(
        "SELECT p.id AS id, p.display_name AS displayName, p.category_id AS categoryId," +
            " (SELECT l.id FROM receipt_line l JOIN expense e ON e.id = l.expense_id WHERE l.product_id = p.id" +
            " ORDER BY e.date_day DESC, e.id DESC, l.id DESC LIMIT 1) AS latestLineId" +
            " FROM product p WHERE EXISTS (SELECT 1 FROM receipt_line l WHERE l.product_id = p.id) ORDER BY p.id",
    )
    suspend fun products(): List<ProductRow>

    @Query(
        "SELECT id, label, date_day AS dateDay, amount_minor AS amountMinor, currency FROM bank_transaction" +
            " WHERE state = 'PENDING' ORDER BY id",
    )
    suspend fun pendingDrafts(): List<DraftRow>
}

/** Builds the documents of the expense search from the database. */
object ExpenseSearchDocs {
    /** Receipt lines kept in the text of one expense: a long receipt must not push the title out of the model's attention. */
    const val MAX_LINES = 40

    suspend fun load(database: IdeasDatabase): List<ExpenseDoc> {
        val dao = database.expenseSearchDao()
        val expenses = dao.expenses()
        val lines = dao.lines()
        val linesByExpense = lines.groupBy { it.expenseId }
        val docs = ArrayList<ExpenseDoc>(expenses.size)
        for (e in expenses) {
            val names = linesByExpense[e.id].orEmpty().map { it.name }.take(MAX_LINES)
            val category = e.categoryName.orEmpty()
            docs += ExpenseDoc(
                kind = EmbeddingKind.EXPENSE, id = e.id, title = e.title, subtitle = category,
                text = joinParts(listOf(e.title, category, e.note) + names),
                dateDay = e.dateDay, amountMinor = e.amountMinor, currency = e.currency, categoryId = e.categoryId,
                openExpenseId = e.id,
            )
        }
        val byId = expenses.associateBy { it.id }
        val lineById = lines.associateBy { it.id }
        for (p in dao.products()) {
            val line = lineById[p.latestLineId] ?: continue
            val expense = byId[line.expenseId] ?: continue
            docs += ExpenseDoc(
                kind = EmbeddingKind.PRODUCT, id = p.id, title = p.displayName, subtitle = "",
                text = joinParts(listOf(p.displayName)),
                dateDay = expense.dateDay, amountMinor = line.netMinor, currency = expense.currency,
                categoryId = p.categoryId ?: expense.categoryId, openExpenseId = expense.id,
            )
        }
        for (d in dao.pendingDrafts()) {
            val merchant = BankLabel.clean(d.label).ifBlank { d.label.trim() }
            docs += ExpenseDoc(
                kind = EmbeddingKind.BANK, id = d.id, title = merchant, subtitle = "",
                text = joinParts(listOf(merchant)),
                dateDay = d.dateDay, amountMinor = d.amountMinor, currency = d.currency, categoryId = null,
                openExpenseId = null,
            )
        }
        return docs
    }

    /** The non blank parts joined by new lines. */
    private fun joinParts(parts: List<String>): String =
        parts.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
}
