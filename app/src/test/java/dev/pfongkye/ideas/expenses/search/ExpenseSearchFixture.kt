package dev.pfongkye.ideas.expenses.search

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.ai.EmbeddingClient
import dev.pfongkye.ideas.ai.EmbeddingResult
import dev.pfongkye.ideas.data.BankTransactionEntity
import dev.pfongkye.ideas.data.BankTxState
import dev.pfongkye.ideas.data.ExpenseCategoryEntity
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.data.ProductEntity
import dev.pfongkye.ideas.data.ReceiptLineEntity
import dev.pfongkye.ideas.data.SearchText

/**
 * A deterministic embedder: words of the same concept (coffee, café, Starbucks; groceries, courses, Carrefour...) add
 * to the same dimension, in English and French, and any other word adds a little to one of 8 noise dimensions. So two
 * texts about the same thing are close and unrelated texts are far, without a model.
 */
class ConceptEmbedder : EmbeddingClient {
    val texts = mutableListOf<String>()
    var batches = 0
    var failWith: Exception? = null
    var onBatch: (suspend (Int) -> Unit)? = null

    override suspend fun embed(texts: List<String>): EmbeddingResult {
        batches++
        onBatch?.invoke(batches)
        failWith?.let { throw it }
        this.texts += texts
        return EmbeddingResult(texts.map(::vectorOf), tokens = null)
    }

    companion object {
        private val concepts = listOf(
            setOf("coffee", "cafe", "starbucks", "espresso", "latte", "cappuccino"),
            setOf("groceries", "grocery", "courses", "carrefour", "supermarket", "supermarche", "bread", "pain", "lait", "milk"),
            setOf("train", "sncf", "taxi", "uber", "transport", "billet"),
            setOf("pharmacy", "pharmacie", "medicine", "doliprane"),
        )
        const val DIM = 4 + 8

        fun vectorOf(text: String): FloatArray {
            val v = FloatArray(DIM)
            for (word in SearchText.tokens(SearchText.fold(text))) {
                val concept = concepts.indexOfFirst { word in it }
                if (concept >= 0) v[concept] += 1f else v[4 + Math.floorMod(word.hashCode(), 8)] += 0.2f
            }
            return v
        }
    }
}

/** An in-memory database and helpers to fill the expense module. */
class ExpenseSearchFixture {
    val db: IdeasDatabase = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), IdeasDatabase::class.java)
        .allowMainThreadQueries().build()
    private val dao = db.expenseDao()

    suspend fun category(name: String, key: String? = null): Long =
        dao.insertCategory(ExpenseCategoryEntity(name = name, iconKey = "x", color = 0, sort = 0, builtin = key != null, key = key))

    suspend fun expense(
        title: String,
        category: Long? = null,
        note: String = "",
        day: Long = 20000,
        amount: Long = 1000,
        lines: List<String> = emptyList(),
        productIds: List<Long?> = emptyList(),
    ): Long {
        val id = dao.upsertExpense(ExpenseEntity(amountMinor = amount, currency = "EUR", categoryId = category, title = title, note = note, dateDay = day, createdAt = 1))
        dao.insertReceiptLines(
            lines.mapIndexed { i, name ->
                ReceiptLineEntity(expenseId = id, position = i, name = name, quantityMilli = 1000, unit = null, unitPriceMinor = 100, totalMinor = 100, productId = productIds.getOrNull(i))
            },
        )
        return id
    }

    suspend fun product(name: String): Long = dao.insertProduct(ProductEntity(displayName = name, normalisedKey = name.lowercase(), createdAt = 1))

    suspend fun update(id: Long, title: String) {
        dao.updateExpense(dao.expense(id)!!.copy(title = title))
    }

    suspend fun draft(label: String, day: Long = 20000, amount: Long = 500, state: BankTxState = BankTxState.PENDING): Long =
        db.bankDao().insert(
            BankTransactionEntity(accountRef = "r", extKey = "k$label$day", fingerprint = "f$label$day", status = "BOOK", state = state, amountMinor = amount, currency = "EUR", dateDay = day, label = label, createdAt = 1, updatedAt = 1),
        )

    fun close() = db.close()
}
