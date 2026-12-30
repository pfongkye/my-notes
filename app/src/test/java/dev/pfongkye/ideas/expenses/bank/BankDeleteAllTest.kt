package dev.pfongkye.ideas.expenses.bank

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.expenses.ExpenseRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * "Delete all data" of the Expenses module (Settings > Modules) must also empty the bank rows: a confirmed or dismissed
 * movement that stayed would hide that purchase from every later sync, with no expense left to show for it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BankDeleteAllTest {
    private lateinit var db: IdeasDatabase
    private lateinit var expenses: ExpenseRepository
    private lateinit var bank: BankRepository
    private val day = LocalDate.of(2026, 3, 12).toEpochDay()

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), IdeasDatabase::class.java).allowMainThreadQueries().build()
        expenses = ExpenseRepository(db.expenseDao()) { "EUR" }
        bank = BankRepository(db.bankDao(), expenses)
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun deleteAllRemovesDraftsConfirmedAndDismissedMovementsSoTheyCanComeBack() = runBlocking {
        val importer = BankImporter(db.bankDao()) { 1 }
        importer.import("acc", listOf(tx("A", 100), tx("B", 200), tx("C", 300)))
        val (a, b) = db.bankDao().drafts().sortedBy { it.amountMinor }.take(2)
        bank.confirm(a.id, bank.prefill(BankDraft.of(a)))
        bank.dismiss(b.id)

        expenses.deleteAll()

        assertEquals(0, db.bankDao().drafts().size)
        assertNull(db.bankDao().byExtKey("acc", "A"))
        assertNull(db.bankDao().byExtKey("acc", "B"))
        // The same movements are new again at the next sync, as drafts waiting for confirmation.
        importer.import("acc", listOf(tx("A", 100), tx("B", 200), tx("C", 300)))
        assertEquals(3, db.bankDao().drafts().size)
    }

    private fun tx(id: String, amount: Long) = BankTx(id, amount, "EUR", day, "SHOP $id", true, "SHOP $id")
}
