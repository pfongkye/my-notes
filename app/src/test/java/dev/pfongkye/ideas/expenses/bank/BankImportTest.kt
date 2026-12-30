package dev.pfongkye.ideas.expenses.bank

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.data.BankTxState
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.ExpenseSource
import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.expenses.ExpenseRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BankImportTest {
    private lateinit var db: IdeasDatabase
    private lateinit var importer: BankImporter
    private lateinit var expenses: ExpenseRepository
    private lateinit var bank: BankRepository
    private val ref = "acc1"
    private val d12 = LocalDate.of(2026, 3, 12).toEpochDay()

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), IdeasDatabase::class.java).allowMainThreadQueries().build()
        importer = BankImporter(db.bankDao()) { 1000 }
        expenses = ExpenseRepository(db.expenseDao()) { "EUR" }
        bank = BankRepository(db.bankDao(), expenses)
    }

    @After
    fun tearDown() = db.close()

    private fun tx(
        amount: Long = 1250,
        day: Long = d12,
        label: String = "CARREFOUR",
        id: String? = null,
        booked: Boolean = true,
    ) = BankTx(id, amount, "EUR", day, label, booked, label)

    private suspend fun drafts() = db.bankDao().drafts()

    private fun expense(title: String, amount: Long = 1250, day: Long = d12) =
        ExpenseEntity(amountMinor = amount, currency = "EUR", categoryId = null, title = title, dateDay = day, createdAt = 1)

    @Test
    fun aDebitBecomesADraftAndNeverAnExpense() = runBlocking {
        val counts = importer.import(ref, listOf(tx(id = "T1")))
        assertEquals(1, counts.created)
        assertEquals(1, drafts().size)
        assertEquals(BankTxState.PENDING, drafts().single().state)
        assertEquals(0, db.expenseDao().observeExpenseCount().first())
    }

    @Test
    fun theSameIdIsImportedOnce() = runBlocking {
        importer.import(ref, listOf(tx(id = "T1")))
        val again = importer.import(ref, listOf(tx(id = "T1")))
        assertEquals(1, again.unchanged)
        assertEquals(1, drafts().size)
        // Another account with the same id is another movement.
        importer.import("acc2", listOf(tx(id = "T1")))
        assertEquals(2, drafts().size)
    }

    @Test
    fun twoPurchasesWithDifferentIdsAreTwoDraftsEvenWithTheSameContent() = runBlocking {
        importer.import(ref, listOf(tx(id = "T1"), tx(id = "T2")))
        assertEquals(2, drafts().size)
    }

    @Test
    fun withoutAnIdTheContentIsTheKey() = runBlocking {
        importer.import(ref, listOf(tx()))
        importer.import(ref, listOf(tx()))
        assertEquals(1, drafts().size)
        importer.import(ref, listOf(tx(amount = 1300)))
        importer.import(ref, listOf(tx(day = d12 + 5)))
        assertEquals(3, drafts().size)
    }

    @Test
    fun pendingThenBookedWithTheSameIdUpdatesTheSameDraft() = runBlocking {
        importer.import(ref, listOf(tx(id = "T1", booked = false)))
        assertEquals("PDNG", drafts().single().status)
        val counts = importer.import(ref, listOf(tx(id = "T1", booked = true)))
        assertEquals(1, counts.updated)
        assertEquals("BOOK", drafts().single().status)
        assertEquals(1, drafts().size)
    }

    @Test
    fun pendingWithoutAnIdThenBookedWithOneUpdatesTheSameDraft() = runBlocking {
        importer.import(ref, listOf(tx(label = "CB CARREFOUR 11/03", booked = false, day = d12 - 1)))
        importer.import(ref, listOf(tx(label = "CARREFOUR MARKET", id = "T9", booked = true)))
        val row = drafts().single()
        assertEquals("BOOK", row.status)
        assertEquals("T9", row.extKey)
        assertEquals(d12, row.dateDay)
        // And the booked one is found by its id afterwards.
        importer.import(ref, listOf(tx(label = "CARREFOUR MARKET", id = "T9")))
        assertEquals(1, drafts().size)
    }

    @Test
    fun aBookedMovementNeverGoesBackToPending() = runBlocking {
        importer.import(ref, listOf(tx(id = "T1", booked = true)))
        importer.import(ref, listOf(tx(id = "T1", booked = false)))
        assertEquals("BOOK", drafts().single().status)
    }

    @Test
    fun aPendingMovementOfAnotherMerchantIsNotTakenForTheBookedOne() = runBlocking {
        importer.import(ref, listOf(tx(label = "BOULANGERIE", booked = false)))
        importer.import(ref, listOf(tx(label = "CARREFOUR", id = "T1")))
        assertEquals(2, drafts().size)
    }

    @Test
    fun dismissedAndConfirmedMovementsAreNotImportedAgain() = runBlocking {
        importer.import(ref, listOf(tx(id = "T1"), tx(id = "T2", amount = 500, label = "BAKERY")))
        val (a, b) = drafts().sortedBy { it.extKey }
        assertTrue(bank.dismiss(a.id))
        assertNotNull(bank.confirm(b.id, bank.prefill(bank.draft(b.id)!!)))
        val counts = importer.import(ref, listOf(tx(id = "T1"), tx(id = "T2", amount = 500, label = "BAKERY")))
        assertEquals(0, counts.created)
        assertTrue(drafts().isEmpty())
        assertEquals(BankTxState.DISMISSED, db.bankDao().transaction(a.id)!!.state)
    }

    @Test
    fun confirmingCreatesOneBankExpenseOnlyOnce() = runBlocking {
        importer.import(ref, listOf(tx(id = "T1")))
        val id = drafts().single().id
        val form = bank.prefill(bank.draft(id)!!).copy(title = "Groceries edited")
        assertNotNull(bank.confirm(id, form))
        assertNull(bank.confirm(id, form))
        val saved = db.expenseDao().observeRange(0, Long.MAX_VALUE / 2).first().single()
        assertEquals("Groceries edited", saved.title)
        assertEquals(ExpenseSource.BANK, saved.source)
        assertEquals(1250L, saved.amountMinor)
        val row = db.bankDao().transaction(id)!!
        assertEquals(BankTxState.CONFIRMED, row.state)
        assertEquals(saved.id, row.expenseId)
    }

    @Test
    fun dismissThenReopenBringsTheDraftBack() = runBlocking {
        importer.import(ref, listOf(tx(id = "T1")))
        val id = drafts().single().id
        assertTrue(bank.dismiss(id))
        assertFalse(bank.dismiss(id))
        assertTrue(drafts().isEmpty())
        assertTrue(bank.reopen(id))
        assertEquals(1, drafts().size)
        assertEquals(0, db.expenseDao().observeExpenseCount().first())
    }

    @Test
    fun anExistingExpenseInTheWindowIsOfferedAsAMatch() = runBlocking {
        expenses.save(expense("Carrefour", day = d12 - 2))
        importer.import(ref, listOf(tx(id = "T1")))
        val draft = bank.observeDrafts().first().single()
        assertNotNull(draft.matchExpenseId)
    }

    @Test
    fun matchWindowAndMerchantAndAmountAreStrict() = runBlocking {
        val inside = expenses.saveWithId(expense("Carrefour", day = d12 + 1)).first
        expenses.save(expense("Carrefour", day = d12 + 2))
        expenses.save(expense("Carrefour", day = d12 - 4))
        expenses.save(expense("Carrefour", amount = 1251, day = d12))
        expenses.save(expense("Boulangerie", day = d12))
        importer.import(ref, listOf(tx(id = "T1")))
        assertEquals(inside, drafts().single().matchExpenseId)
        // Three days after the receipt is the limit.
        assertTrue(BankMatcher.dateFits(d12, d12 - 3))
        assertFalse(BankMatcher.dateFits(d12, d12 - 4))
        assertTrue(BankMatcher.dateFits(d12, d12 + 1))
        assertFalse(BankMatcher.dateFits(d12, d12 + 2))
    }

    @Test
    fun noMatchWhenNothingFits() = runBlocking {
        expenses.save(expense("Boulangerie"))
        importer.import(ref, listOf(tx(id = "T1")))
        assertNull(drafts().single().matchExpenseId)
    }

    @Test
    fun linkingAttachesTheExpenseAndCreatesNoNewOne() = runBlocking {
        val expenseId = expenses.saveWithId(expense("Carrefour")).first
        importer.import(ref, listOf(tx(id = "T1")))
        val id = drafts().single().id
        assertTrue(bank.link(id, expenseId))
        assertEquals(1, db.expenseDao().observeExpenseCount().first())
        val row = db.bankDao().transaction(id)!!
        assertEquals(BankTxState.LINKED, row.state)
        assertEquals(expenseId, row.expenseId)
        // A second movement cannot take the same expense, and is not offered it as a match.
        importer.import(ref, listOf(tx(id = "T2")))
        val second = drafts().single()
        assertNull(second.matchExpenseId)
        assertFalse(bank.link(second.id, expenseId))
        assertFalse(bank.link(second.id, 9999))
        // Linked movements are not imported again.
        importer.import(ref, listOf(tx(id = "T1")))
        assertEquals(1, drafts().size)
    }

    @Test
    fun aReceiptSavedLaterCanBeOfferedTheDraftButIsNeverMergedSilently() = runBlocking {
        importer.import(ref, listOf(tx(id = "T1", label = "CB CARREFOUR MARKET")))
        val receipt = expense("Carrefour", day = d12 - 1)
        expenses.save(receipt)
        val offered = bank.draftsFor(receipt)
        assertEquals(1, offered.size)
        // Still a draft, and still one expense.
        assertEquals(1, drafts().size)
        assertEquals(1, db.expenseDao().observeExpenseCount().first())
        assertTrue(bank.draftsFor(expense("Boulangerie", day = d12)).isEmpty())
        assertTrue(bank.draftsFor(expense("Carrefour", amount = 999, day = d12)).isEmpty())
        assertTrue(bank.draftsFor(expense("Carrefour", day = d12 - 5)).isEmpty())
    }

    @Test
    fun theTableHoldsNoIbanOrCredential() = runBlocking {
        importer.import(ref, listOf(tx(id = "T1")))
        val columns = db.openHelper.readableDatabase.query("PRAGMA table_info(bank_transaction)").use { c ->
            generateSequence { if (c.moveToNext()) c.getString(1) else null }.toList()
        }
        assertTrue(columns.none { it.contains("iban") || it.contains("session") || it.contains("token") || it.contains("code") })
    }

    // Sync

    private val clock = Clock.fixed(Instant.parse("2026-03-20T10:00:00Z"), ZoneOffset.UTC)

    private fun connected(vararg accounts: BankAccount, lastSync: Map<String, Long> = emptyMap(), expires: Long? = null) =
        InMemoryBankConnectionStore(
            BankConnection(
                applicationId = "app", sessionId = "s", accounts = accounts.map(AccountRef::stored),
                consentExpiresAtMillis = expires ?: (clock.millis() + 100_000), lastSyncDay = lastSync,
            ),
        )

    private val current = BankAccount("uid-1", BankAccountId("FR7612345678901234567890123"), "CACC", "EUR")
    private val card = BankAccount("uid-2", BankAccountId("FR7699999999999999999999999"), "CARD", "EUR")

    @Test
    fun firstSyncReadsThirtyDaysAndLaterOnesStartSevenDaysBeforeTheLastSync() = runBlocking {
        val client = FakeEnableBankingClient()
        val store = connected(current)
        val service = BankSyncService(client, store, db.bankDao(), clock, ZoneOffset.UTC)
        service.sync()
        assertEquals(LocalDate.of(2026, 2, 18), client.dateFromByUid["uid-1"])
        assertEquals(LocalDate.of(2026, 3, 20).toEpochDay(), store.load().lastSyncDay[AccountRef.of(current)])
        service.sync()
        assertEquals(LocalDate.of(2026, 3, 13), client.dateFromByUid["uid-1"])
    }

    @Test
    fun syncImportsDebitsOnlyAndReportsCounts() = runBlocking {
        val client = FakeEnableBankingClient()
        client.transactionsByUid["uid-1"] = listOf(
            dto(id = "A", creditor = "CARREFOUR"),
            dto(id = "B", indicator = "CRDT", creditor = "EMPLOYER", amount = "2000.00"),
            dto(id = "C", creditor = "BOULANGERIE", amount = "3.20", status = "PDNG"),
        )
        val service = BankSyncService(client, connected(current), db.bankDao(), clock, ZoneOffset.UTC)
        val first = service.sync()
        assertEquals(2, first.counts.created)
        assertEquals(2, drafts().size)
        assertEquals(0, db.expenseDao().observeExpenseCount().first())
        val second = service.sync()
        assertEquals(0, second.counts.created)
        assertEquals(2, second.counts.unchanged)
    }

    @Test
    fun syncRefusesWithoutAnActiveConsent() = runBlocking {
        val client = FakeEnableBankingClient()
        for (store in listOf(InMemoryBankConnectionStore(), connected(current, expires = clock.millis() - 1))) {
            try {
                BankSyncService(client, store, db.bankDao(), clock, ZoneOffset.UTC).sync()
                org.junit.Assert.fail("expected expiry")
            } catch (_: BankException.ConsentExpired) {
            }
        }
    }

    @Test
    fun renewingTheConsentDoesNotImportTwice() = runBlocking {
        val client = FakeEnableBankingClient()
        client.transactionsByUid["uid-1"] = listOf(dto(id = "A", creditor = "CARREFOUR"))
        BankSyncService(client, connected(current), db.bankDao(), clock, ZoneOffset.UTC).sync()
        // New session: the account has another uid, the IBAN is the same.
        val renewed = BankAccount("uid-NEW", current.accountId, "CACC", "EUR")
        client.transactionsByUid["uid-NEW"] = listOf(dto(id = "A", creditor = "CARREFOUR"))
        val counts = BankSyncService(client, connected(renewed), db.bankDao(), clock, ZoneOffset.UTC).sync().counts
        assertEquals(0, counts.created)
        assertEquals(1, drafts().size)
    }

    @Test
    fun theMonthlyDeferredCardTotalIsSkippedAndTheCardLinesAreImported() = runBlocking {
        val client = FakeEnableBankingClient()
        client.transactionsByUid["uid-2"] = listOf(
            dto(id = "K1", amount = "10.00", booking = "2026-03-05", creditor = "CARREFOUR"),
            dto(id = "K2", amount = "20.50", booking = "2026-03-10", creditor = "BOULANGERIE"),
        )
        client.transactionsByUid["uid-1"] = listOf(
            dto(id = "M1", amount = "30.50", booking = "2026-03-31", remittance = listOf("FACTURE CARTE")),
            dto(id = "M2", amount = "99.00", booking = "2026-03-12", remittance = listOf("CARTE VISA DEBIT DIFFERE")),
            dto(id = "M3", amount = "45.00", booking = "2026-03-12", creditor = "EDF"),
        )
        val result = BankSyncService(client, connected(current, card), db.bankDao(), clock, ZoneOffset.UTC).sync()
        assertEquals(2, result.skippedCardTotals)
        assertEquals(listOf("EDF", "BOULANGERIE", "CARREFOUR").toSet(), drafts().map { it.label }.toSet())
    }

    @Test
    fun withoutACardAccountNothingIsSkipped() = runBlocking {
        val client = FakeEnableBankingClient()
        client.transactionsByUid["uid-1"] = listOf(dto(id = "M2", amount = "99.00", remittance = listOf("CARTE VISA DEBIT DIFFERE")))
        val result = BankSyncService(client, connected(current), db.bankDao(), clock, ZoneOffset.UTC).sync()
        assertEquals(0, result.skippedCardTotals)
        assertEquals(1, drafts().size)
    }

    @Test
    fun aSingleCardPaymentOfTheSameAmountIsNotTakenForASettlement() {
        val line = tx(amount = 5000, label = "SHOP")
        assertFalse(DeferredCard.isMonthlyTotal(tx(amount = 5000, label = "LOYER"), listOf(line)))
        assertTrue(DeferredCard.isMonthlyTotal(tx(amount = 7000, label = "X"), listOf(line, tx(amount = 2000, label = "Y"))))
    }
}
