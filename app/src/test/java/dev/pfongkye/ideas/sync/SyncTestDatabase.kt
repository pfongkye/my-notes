package dev.pfongkye.ideas.sync

import android.content.Context
import androidx.room.Room
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.data.ReceiptLineEntity

/** An in-memory [IdeasDatabase] with the sync triggers and rows installed, as the app builds it. */
object SyncTestDatabase {
    fun create(context: Context): IdeasDatabase =
        Room.inMemoryDatabaseBuilder(context, IdeasDatabase::class.java)
            .allowMainThreadQueries()
            .addCallback(SyncTriggers.callback)
            .build()

    fun expense(title: String = "Carrefour", amount: Long = 1250, id: Long = 0, createdAt: Long = 1) =
        ExpenseEntity(id = id, amountMinor = amount, currency = "EUR", categoryId = null, title = title, dateDay = 20000, createdAt = createdAt)

    fun line(expenseId: Long, name: String = "Milk") =
        ReceiptLineEntity(expenseId = expenseId, position = 0, name = name, quantityMilli = 1000, unit = null, unitPriceMinor = 100, totalMinor = 100)
}
