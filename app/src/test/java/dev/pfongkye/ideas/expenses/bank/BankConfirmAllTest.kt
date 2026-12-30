package dev.pfongkye.ideas.expenses.bank

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.data.BankTxState
import dev.pfongkye.ideas.data.ExpenseSource
import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.expenses.ExpenseRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/** "Confirm all" of the bank drafts: skips the ones that look like an existing expense, runs once, and can be undone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BankConfirmAllTest {
    private lateinit var db: IdeasDatabase
    private lateinit var expenses: ExpenseRepository
    private lateinit var bank: BankRepository
    private val day = LocalDate.of(2026, 3, 12).toEpochDay()

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), IdeasDatabase::class.java).allowMainThreadQueries().build()
        expenses = ExpenseRepository(db.expenseDao()) { "EUR" }
        bank = BankRepository(db.bankDao(), expenses, db)
    }

    @After
    fun tearDown() = db.close()

    private suspend fun drafts(vararg amounts: Long): List<Long> {
        BankImporter(db.bankDao()) { 1 }.import("acc", amounts.map { BankTx("K$it", it, "EUR", day, "SHOP $it", true, "SHOP $it") })
        return db.bankDao().drafts().sortedBy { it.amountMinor }.map { it.id }
    }

    private suspend fun expenseCount() = db.expenseDao().observeExpenseCount().first()

    @Test
    fun confirmsDraftsWithoutMatchAndSkipsTheOnesWithAMatch() = runBlocking {
        val (a, b, c) = drafts(100, 200, 300)
        val existing = expenses.saveWithId(bank.prefill(BankDraft.of(db.bankDao().transaction(b)!!)).copy(source = ExpenseSource.TEXT)).first
        db.bankDao().update(db.bankDao().transaction(b)!!.copy(matchExpenseId = existing))

        val result = bank.confirmAll(listOf(a, b, c))

        assertEquals(listOf(a, c), result.confirmed.map { it.first })
        assertEquals(1, result.skipped)
        assertEquals(BankTxState.PENDING, db.bankDao().transaction(b)!!.state)
        assertEquals(BankTxState.CONFIRMED, db.bankDao().transaction(a)!!.state)
        assertEquals(3, expenseCount())
        assertTrue(result.confirmed.all { (_, e) -> expenses.expense(e)!!.source == ExpenseSource.BANK })
    }

    @Test
    fun runningTwiceCreatesNoDuplicate() = runBlocking {
        val ids = drafts(100, 200)
        bank.confirm(ids[0], bank.prefill(BankDraft.of(db.bankDao().transaction(ids[0])!!)))

        val first = bank.confirmAll(ids)
        val second = bank.confirmAll(ids)

        assertEquals(1, first.confirmed.size)
        assertEquals(1, first.skipped)
        assertEquals(0, second.confirmed.size)
        assertEquals(2, expenseCount())
    }

    @Test
    fun undoRemovesTheExpensesAndPutsTheDraftsBack() = runBlocking {
        val ids = drafts(100, 200)
        val result = bank.confirmAll(ids)

        bank.undoConfirmAll(result.confirmed)

        assertEquals(0, expenseCount())
        assertEquals(ids, db.bankDao().drafts().map { it.id }.sorted())
        assertNull(db.bankDao().transaction(ids[0])!!.expenseId)
        // The restored drafts can be confirmed again.
        assertEquals(2, bank.confirmAll(ids).confirmed.size)
        assertEquals(2, expenseCount())
    }

    @Test
    fun failureInTheMiddleRollsTheWholeBatchBack() = runBlocking {
        val ids = drafts(100, 200, 300)
        db.openHelper.writableDatabase.execSQL("CREATE TRIGGER fail_on_300 BEFORE INSERT ON expense WHEN NEW.amount_minor = 300 BEGIN SELECT RAISE(ABORT, 'boom'); END")

        val failure = runCatching { bank.confirmAll(ids) }.exceptionOrNull()

        assertTrue(failure != null)
        assertEquals(0, expenseCount())
        assertTrue(db.bankDao().drafts().map { it.state }.all { it == BankTxState.PENDING })
        assertEquals(3, db.bankDao().drafts().size)
    }

    @Test
    fun emptyListDoesNothing() = runBlocking {
        val result = bank.confirmAll(emptyList())
        assertEquals(ConfirmAllResult(emptyList(), 0, emptyList()), result)
        assertEquals(0, expenseCount())
    }
}
