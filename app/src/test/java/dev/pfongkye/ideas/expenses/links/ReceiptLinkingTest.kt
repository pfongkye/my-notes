package dev.pfongkye.ideas.expenses.links

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.data.BankTransactionEntity
import dev.pfongkye.ideas.data.BankTxState
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.ExpenseSource
import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.data.PendingReceiptState
import dev.pfongkye.ideas.expenses.ExpenseDraft
import dev.pfongkye.ideas.expenses.ExpenseRepository
import dev.pfongkye.ideas.expenses.ReceiptLine
import dev.pfongkye.ideas.expenses.ReceiptPayments
import dev.pfongkye.ideas.expenses.ReceiptQuantity
import dev.pfongkye.ideas.expenses.ReceiptStore
import dev.pfongkye.ideas.expenses.ReceiptStoreInfo
import dev.pfongkye.ideas.expenses.bank.BankImporter
import dev.pfongkye.ideas.expenses.bank.BankRepository
import dev.pfongkye.ideas.expenses.bank.BankTx
import dev.pfongkye.ideas.sync.SyncLog
import dev.pfongkye.ideas.sync.SyncTestDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.time.LocalDate

/** Proposals, link, unlink and rejection on a real database with the sync triggers, as the app builds it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReceiptLinkingTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var db: IdeasDatabase
    private lateinit var store: ReceiptStore
    private lateinit var log: SyncLog
    private lateinit var repo: ExpenseRepository
    private lateinit var proposals: ReceiptLinkProposals
    private lateinit var linker: ReceiptLinker
    private lateinit var bank: BankRepository
    private val day = LocalDate.of(2026, 3, 12).toEpochDay()

    @Before
    fun setUp() {
        db = SyncTestDatabase.create(ApplicationProvider.getApplicationContext<Context>())
        store = ReceiptStore(tmp.newFolder("receipts"))
        log = SyncLog(db, db.syncDao(), db.expenseDao())
        repo = ExpenseRepository(db.expenseDao(), store, log) { "EUR" }
        proposals = ReceiptLinkProposals(repo, db.bankDao())
        linker = ReceiptLinker(repo, db.bankDao(), db) { 5_000 }
        bank = BankRepository(db.bankDao(), repo, db)
        runBlocking { repo.ensureSeeded() }
    }

    @After
    fun tearDown() = db.close()

    private fun newFile(): String = store.import(ByteArrayInputStream(byteArrayOf(1, 2, 3)), "jpg")

    private val line = ReceiptLine("Lait", ReceiptQuantity(1000), 120, 120)
    private val line2 = ReceiptLine("Pain", ReceiptQuantity(1000), 200, 200)

    /** A read receipt (state DONE) of Intermarche on [day] for 47.80 with a lunch card part. */
    private suspend fun pending(
        hash: String? = "h1",
        total: Long = 4780,
        voucher: Long? = 1500,
        card: Long? = null,
        lines: List<ReceiptLine> = listOf(line, line2),
        name: String = "Intermarche",
        date: Long = day,
    ): String {
        val p = repo.createPending(newFile(), 1, hash)
        repo.markDone(
            p.id,
            ExpenseDraft(
                amountMinor = total, title = name, date = LocalDate.ofEpochDay(date),
                payments = ReceiptPayments(total, card, voucher, null, null, 300),
                store = ReceiptStoreInfo(name, "1 rue des Tilleuls", "33000", "Exempleville", LocalDate.ofEpochDay(date), 767),
            ),
            lines,
        )
        return p.id
    }

    private suspend fun draft(label: String = "CB ITM SA EXEMPLEVILLE 12/03", amount: Long = 3280, gap: Long = 0, id: String? = null): Long {
        BankImporter(db.bankDao()) { 10 }.import("acc", listOf(BankTx(id ?: "T$label$amount$gap", amount, "EUR", day + gap, label, true, label)))
        return db.bankDao().drafts().first { it.label == label && it.amountMinor == amount && it.dateDay == day + gap }.id
    }

    private suspend fun expenses() = db.expenseDao().allExpenses()

    // Proposals

    @Test
    fun aReadReceiptIsProposedForTheMatchingDraft() = runBlocking {
        val id = pending()
        val tx = draft()
        draft(label = "CB BOULANGERIE", amount = 3280)
        val list = proposals.compute()
        assertEquals(1, list.size)
        assertEquals(ReceiptRef.Pending(id), list.single().receipt.ref)
        assertEquals(listOf(tx), list.single().banks.map { it.tx.id })
        assertEquals(LinkLevel.PROBABLE, list.single().best.proposal.level)
    }

    @Test
    fun aReceiptWithNoDateOrNotYetReadIsNotProposed() = runBlocking {
        draft()
        val running = repo.createPending(newFile(), 1, "r")
        assertTrue(proposals.compute().isEmpty())
        repo.markDone(running.id, ExpenseDraft(amountMinor = 4780, title = "Intermarche"))
        assertTrue(proposals.compute().isEmpty())
    }

    @Test
    fun aBankAmountAboveTheReceiptTotalGivesNoProposal() = runBlocking {
        pending(total = 3000, voucher = null)
        draft(amount = 3280)
        assertTrue(proposals.compute().isEmpty())
    }

    @Test
    fun dismissedAndLinkedMovementsAreNotCandidates() = runBlocking {
        pending()
        val a = draft()
        val b = draft(label = "CB ITM SA EXEMPLEVILLE 12/03", amount = 3000)
        assertTrue(bank.dismiss(a))
        db.bankDao().update(db.bankDao().transaction(b)!!.copy(state = BankTxState.LINKED))
        assertTrue(proposals.compute().isEmpty())
    }

    @Test
    fun aMovementInAnotherCurrencyIsNotProposed() = runBlocking {
        pending()
        val tx = draft()
        db.bankDao().update(db.bankDao().transaction(tx)!!.copy(currency = "USD"))
        assertTrue(proposals.compute().isEmpty())
    }

    @Test
    fun aConfirmedBankExpenseWithoutReceiptIsACandidateButOneWithAReceiptIsNot() = runBlocking {
        pending(hash = "h1")
        val tx = draft()
        assertTrue(bank.confirm(tx, bank.prefill(bank.draft(tx)!!, null)) != null)
        assertEquals(listOf(tx), proposals.compute().single().banks.map { it.tx.id })
        // After the link the movement carries a receipt, a second receipt is not offered for it.
        linker.link(ReceiptRef.Pending(pending(hash = "h2")), tx)
        pending(hash = "h3")
        assertTrue(proposals.compute().isEmpty())
    }

    // Confirm, reject, remembered rejection

    @Test
    fun rejectingAPairRemovesItAndAFreshControllerStillHidesIt() = runBlocking {
        pending()
        val tx = draft()
        val controller = ReceiptLinkController(proposals, linker)
        controller.refresh()
        assertEquals(1, controller.count)
        controller.reject(controller.state.value.single(), tx)
        assertEquals(0, controller.count)
        // Restart: new objects over the same database.
        val restarted = ReceiptLinkController(ReceiptLinkProposals(repo, db.bankDao()), ReceiptLinker(repo, db.bankDao(), db))
        restarted.refresh()
        assertEquals(0, restarted.count)
        // Another movement for the same receipt is still proposed.
        draft(amount = 3100)
        restarted.refresh()
        assertEquals(1, restarted.count)
    }

    @Test
    fun confirmingThroughTheControllerLinksAndEmptiesTheList() = runBlocking {
        pending()
        val tx = draft()
        val controller = ReceiptLinkController(proposals, linker)
        controller.refresh()
        val out = controller.link(controller.state.value.single(), tx)
        assertTrue(out is LinkOutcome.Linked)
        assertEquals(0, controller.count)
    }

    // Link result

    @Test
    fun linkingAReceiptToADraftLeavesOneExpenseWithTheBankAmountAndTheLines() = runBlocking {
        val pid = pending()
        val tx = draft()
        val file = repo.pending(pid)!!.receiptPath
        val out = linker.link(ReceiptRef.Pending(pid), tx) as LinkOutcome.Linked
        val all = expenses()
        assertEquals(1, all.size)
        val e = all.single()
        assertEquals(out.expenseId, e.id)
        assertEquals(3280L, e.amountMinor)
        assertEquals(day, e.dateDay)
        assertEquals(ExpenseSource.BANK, e.source)
        assertEquals("Intermarche", e.title)
        assertEquals(file, e.receiptPath)
        assertNotNull(store.file(file))
        assertEquals(listOf("Lait", "Pain"), repo.linesOf(e.id).map { it.name })
        val info = repo.receiptInfo(e.id)!!
        assertEquals(4780L, info.receiptTotalMinor)
        assertEquals(1500L, info.payVoucherMinor)
        assertEquals(300L, info.discountMinor)
        assertEquals(tx, info.bankTxId)
        assertEquals(5_000L, info.linkedAt)
        assertEquals("h1", info.contentHash)
        val row = db.bankDao().transaction(tx)!!
        assertEquals(BankTxState.CONFIRMED, row.state)
        assertEquals(e.id, row.expenseId)
        assertNull(repo.pending(pid))
    }

    @Test
    fun linkingToAnExpenseThatCameFromTheBankKeepsItsAmountTitleAndCategory() = runBlocking {
        val tx = draft()
        val food = db.expenseDao().categories().first { it.key == "Food" }.id
        val form = bank.prefill(bank.draft(tx)!!, food).copy(title = "My title")
        bank.confirm(tx, form)
        val expenseId = bank.expenseIdOf(tx)!!
        val pid = pending()
        val out = linker.link(ReceiptRef.Pending(pid), tx) as LinkOutcome.Linked
        assertEquals(expenseId, out.expenseId)
        val e = expenses().single()
        assertEquals(3280L, e.amountMinor)
        assertEquals("My title", e.title)
        assertEquals(food, e.categoryId)
        assertEquals(2, repo.linesOf(e.id).size)
        assertNotNull(e.receiptPath)
        assertEquals(tx, repo.receiptInfo(e.id)!!.bankTxId)
        // The movement still points at the surviving expense, and the info row agrees with it.
        assertEquals(expenseId, db.bankDao().transaction(tx)!!.expenseId)
        assertEquals(BankTxState.CONFIRMED, db.bankDao().transaction(tx)!!.state)
        assertEquals(tx, repo.receiptInfo(expenseId)!!.bankTxId)
    }

    @Test
    fun unlinkingAnExpenseThatCameFromTheBankKeepsTheMovementAttachedAndLinkableAgain() = runBlocking {
        val tx = draft()
        bank.confirm(tx, bank.prefill(bank.draft(tx)!!, null))
        val expenseId = bank.expenseIdOf(tx)!!
        linker.link(ReceiptRef.Pending(pending()), tx)
        assertEquals(expenseId, db.bankDao().transaction(tx)!!.expenseId)
        val out = linker.unlink(expenseId) as UnlinkOutcome.Unlinked
        assertEquals(expenseId, db.bankDao().transaction(tx)!!.expenseId)
        assertEquals(BankTxState.CONFIRMED, db.bankDao().transaction(tx)!!.state)
        assertNull(repo.receiptInfo(expenseId))
        // The freed movement is a candidate again, for another receipt.
        val other = pending(hash = "h2")
        assertEquals(listOf(tx), proposals.compute().single { it.receipt.ref == ReceiptRef.Pending(other) }.banks.map { it.tx.id })
        val again = linker.link(ReceiptRef.Pending(other), tx) as LinkOutcome.Linked
        assertEquals(expenseId, again.expenseId)
        assertEquals(expenseId, db.bankDao().transaction(tx)!!.expenseId)
        assertEquals(tx, repo.receiptInfo(expenseId)!!.bankTxId)
        assertNotNull(repo.pending(out.pendingId))
    }

    @Test
    fun aReceiptWithNoLineKeepsTheLinesOfTheBankExpense() = runBlocking {
        val tx = draft()
        bank.confirm(tx, bank.prefill(bank.draft(tx)!!, null))
        val expenseId = bank.expenseIdOf(tx)!!
        repo.save(repo.expense(expenseId)!!, listOf(line))
        val pid = pending(lines = emptyList())
        linker.link(ReceiptRef.Pending(pid), tx)
        assertEquals(listOf("Lait"), repo.linesOf(expenseId).map { it.name })
    }

    @Test
    fun aSavedReceiptExpenseIsTheOneThatDisappearsAndItsFileAndCategoryMoveToTheSurvivor() = runBlocking {
        val pid = pending()
        val groceries = db.expenseDao().categories().first { it.key == "Groceries" }.id
        val file = repo.pending(pid)!!.receiptPath
        val (receiptExpense, _) = repo.completePendingWithId(
            pid,
            ExpenseEntity(amountMinor = 4780, currency = "EUR", categoryId = groceries, title = "Intermarche", dateDay = day, source = ExpenseSource.RECEIPT, createdAt = 1),
            listOf(line, line2),
        )
        val tx = draft()
        bank.confirm(tx, bank.prefill(bank.draft(tx)!!, null))
        val survivor = bank.expenseIdOf(tx)!!
        assertEquals(2, expenses().size)
        val out = linker.link(ReceiptRef.Saved(receiptExpense), tx) as LinkOutcome.Linked
        assertEquals(survivor, out.expenseId)
        val all = expenses()
        assertEquals(1, all.size)
        assertEquals(survivor, all.single().id)
        assertEquals(3280L, all.single().amountMinor)
        assertEquals(file, all.single().receiptPath)
        assertNotNull("the receipt file is preserved", store.file(file))
        assertEquals(groceries, all.single().categoryId)
        assertEquals(2, repo.linesOf(survivor).size)
        assertNull(repo.receiptInfo(receiptExpense))
        assertEquals(tx, repo.receiptInfo(survivor)!!.bankTxId)
    }

    @Test
    fun linkingFailsCleanlyWhenTheReceiptOrTheMovementIsGone() = runBlocking {
        val pid = pending()
        val tx = draft()
        assertEquals(LinkOutcome.BankGone, linker.link(ReceiptRef.Pending(pid), tx + 99))
        bank.dismiss(tx)
        assertEquals(LinkOutcome.BankGone, linker.link(ReceiptRef.Pending(pid), tx))
        repo.discardPending(pid)
        assertEquals(LinkOutcome.ReceiptGone, linker.link(ReceiptRef.Pending(pid), tx))
        assertTrue(expenses().isEmpty())
    }

    @Test
    fun theBankAmountIsWhatTheBudgetsCount() = runBlocking {
        repo.setBudget(null, 10_000, 80)
        val pid = pending()
        val tx = draft()
        linker.link(ReceiptRef.Pending(pid), tx)
        val month = dev.pfongkye.ideas.expenses.MonthRange.ofEpochDay(day)
        val spent = repo.statuses(month, null).values.single().spent
        assertEquals(3280L, spent)
    }

    // Unlink

    @Test
    fun unlinkReturnsAPendingReceiptAndRemembersTheRejection() = runBlocking {
        val pid = pending()
        val tx = draft()
        val file = repo.pending(pid)!!.receiptPath
        val linked = (linker.link(ReceiptRef.Pending(pid), tx) as LinkOutcome.Linked).expenseId
        val out = linker.unlink(linked) as UnlinkOutcome.Unlinked
        assertEquals(linked, db.bankDao().transaction(tx)!!.expenseId)
        val e = expenses().single()
        assertEquals(linked, e.id)
        assertEquals(3280L, e.amountMinor)
        assertNull(e.receiptPath)
        assertTrue(repo.linesOf(linked).isEmpty())
        assertNull(repo.receiptInfo(linked))
        val back = repo.pending(out.pendingId)!!
        assertEquals(PendingReceiptState.DONE, back.state)
        assertEquals(file, back.receiptPath)
        assertEquals("h1", back.contentHash)
        assertEquals(2, back.lines.size)
        assertEquals(4780L, back.draft!!.payments!!.totalMinor)
        assertEquals("Exempleville", back.draft!!.store!!.town)
        assertNotNull(store.file(file))
        // The same pair is not proposed again, the receipt can still be linked to another movement.
        assertTrue(proposals.compute().isEmpty())
        val other = draft(amount = 3100)
        assertEquals(listOf(other), proposals.compute().single().banks.map { it.tx.id })
        assertEquals(LinkOutcome.Linked::class, linker.link(ReceiptRef.Pending(out.pendingId), other)::class)
        assertEquals(UnlinkOutcome.NotLinked, linker.unlink(9999))
    }

    // Coexistence with the older offer

    @Test
    fun anExactAmountPairOfASavedReceiptIsLeftToTheOlderDialog() = runBlocking {
        val pid = pending(voucher = null, card = null)
        val (id, _) = repo.completePendingWithId(
            pid,
            ExpenseEntity(amountMinor = 4780, currency = "EUR", categoryId = null, title = "Intermarche", dateDay = day, source = ExpenseSource.RECEIPT, createdAt = 1),
        )
        val tx = draft(label = "CB INTERMARCHE", amount = 4780)
        // The dialog offers it, the scorer does not.
        assertEquals(listOf(tx), bank.draftsFor(repo.expense(id)!!).map { it.id })
        assertTrue(proposals.compute().isEmpty())
        // The user links through the dialog: the movement is LINKED and stays out.
        assertTrue(bank.link(tx, id))
        assertTrue(proposals.compute().isEmpty())
    }

    @Test
    fun aPendingReceiptOfTheSameAmountIsProposedOnlyByTheScorer() = runBlocking {
        pending(voucher = null)
        val tx = draft(label = "CB INTERMARCHE", amount = 4780)
        assertEquals(listOf(tx), proposals.compute().single().banks.map { it.tx.id })
        // No saved expense, so the older dialog has nothing to offer.
        assertTrue(expenses().isEmpty())
    }

    @Test
    fun aSavedReceiptWithALowerBankAmountIsProposedAndLinked() = runBlocking {
        val pid = pending()
        val (id, _) = repo.completePendingWithId(
            pid,
            ExpenseEntity(amountMinor = 4780, currency = "EUR", categoryId = null, title = "Intermarche", dateDay = day, source = ExpenseSource.RECEIPT, createdAt = 1),
        )
        val tx = draft()
        assertTrue(bank.draftsFor(repo.expense(id)!!).isEmpty())
        val list = proposals.compute().single()
        assertEquals(ReceiptRef.Saved(id), list.receipt.ref)
        assertEquals(listOf(tx), list.banks.map { it.tx.id })
    }

    // Household sync

    @Test
    fun theHouseholdSeesOneLiveRecordAndATombstoneForTheRemovedExpense() = runBlocking {
        val pid = pending()
        val (receiptExpense, _) = repo.completePendingWithId(
            pid,
            ExpenseEntity(amountMinor = 4780, currency = "EUR", categoryId = null, title = "Intermarche", dateDay = day, source = ExpenseSource.RECEIPT, createdAt = 1),
            listOf(line),
        )
        val tx = draft()
        bank.confirm(tx, bank.prefill(bank.draft(tx)!!, null))
        val survivor = bank.expenseIdOf(tx)!!
        log.capture("me", now = 6_000)
        val before = db.syncDao().records()
        assertEquals(2, before.count { !it.deleted })
        linker.link(ReceiptRef.Saved(receiptExpense), tx)
        val after = db.syncDao().records()
        val live = after.filter { !it.deleted }
        assertEquals(1, live.size)
        assertEquals(survivor, live.single().expenseId)
        // The survivor was edited (receipt, lines), so it is dirty and keeps its sync id.
        assertNotNull(live.single().dirtyAt)
        assertEquals(before.first { it.expenseId == survivor }.syncId, live.single().syncId)
        val gone = after.single { it.deleted }
        assertEquals(before.first { it.expenseId == receiptExpense }.syncId, gone.syncId)
    }

    @Test
    fun aLinkedExpenseStillSyncsItsAmountAndLines() = runBlocking {
        val pid = pending()
        val tx = draft()
        val id = (linker.link(ReceiptRef.Pending(pid), tx) as LinkOutcome.Linked).expenseId
        log.capture("me", now = 1000)
        val wire = dev.pfongkye.ideas.sync.SyncWireMapper(db.expenseDao()).toWire(log.changesAfter(0, "peer", 10).single())!!
        assertEquals(3280L, wire.amountMinor)
        assertEquals(2, wire.lines.size)
    }

    // Undo of a delete

    @Test
    fun undoingTheDeleteOfALinkedExpenseBringsItsReceiptInfoBack() = runBlocking {
        val pid = pending()
        val tx = draft()
        val id = (linker.link(ReceiptRef.Pending(pid), tx) as LinkOutcome.Linked).expenseId
        val expense = repo.expense(id)!!
        val info = repo.receiptInfo(id)!!
        val lines = repo.delete(expense)
        assertNull(repo.receiptInfo(id))
        repo.restore(expense, lines, info)
        assertEquals(info, repo.receiptInfo(id))
        assertEquals(2, repo.linesOf(id).size)
    }

    @Test
    fun undoWithoutInfoStillWorks() = runBlocking {
        val id = repo.saveWithId(SyncTestDatabase.expense()).first
        val e = repo.expense(id)!!
        repo.delete(e)
        repo.restore(e)
        assertNotNull(repo.expense(id))
        assertFalse(repo.receiptInfo(id) != null)
    }
}
