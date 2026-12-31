package dev.pfongkye.ideas.expenses

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.backup.DatabaseSnapshot
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.sync.SyncLog
import dev.pfongkye.ideas.sync.SyncTestDatabase
import dev.pfongkye.ideas.sync.SyncWireMapper
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.descriptors.elementNames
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
import java.io.File
import java.time.LocalDate

/** The payment breakdown and the shop block: the model reply, the merge with the offline reading, storage, backup and sync. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReceiptDataTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var db: IdeasDatabase
    private lateinit var store: ReceiptStore
    private lateinit var repo: ExpenseRepository
    private val today = LocalDate.of(2026, 3, 14)

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), IdeasDatabase::class.java).allowMainThreadQueries().build()
        store = ReceiptStore(tmp.newFolder("receipts"))
        repo = ExpenseRepository(db.expenseDao(), store) { "EUR" }
    }

    @After
    fun tearDown() = db.close()

    private val line = """{"name":"A","quantity":1,"unit":null,"unit_price":300,"total":300,"discount_amount":0,"discount_percent":null}"""

    private fun reply(extra: String) = """{"merchant":"SHOP","date":"2026-03-12","total":1000,$extra"lines":[$line]}"""

    // AI parser

    @Test
    fun validOptionalKeysAreRead() {
        val r = ReceiptAiParser.parse(
            reply(
                """"time":"12:47","payments":{"card":600,"voucher":400,"cash":null,"other":null},"discount_total":90,""" +
                    """"store":{"name":"Intermarche","address":"12 rue des Tilleuls","postcode":"33000","town":"Exempleville"},""",
            ),
        )!!
        assertEquals(ReceiptPayments(1000, 600, 400, null, null, 90), r.payments)
        assertEquals(ReceiptStoreInfo("Intermarche", "12 rue des Tilleuls", "33000", "Exempleville", LocalDate.of(2026, 3, 12), 12 * 60 + 47), r.store)
        assertEquals(1, r.lines.size)
    }

    @Test
    fun invalidOptionalBlocksAreIgnoredAndTheLinesStayAccepted() {
        for (extra in listOf(
            """"payments":{"card":-5,"voucher":400},""",
            """"payments":{"card":"a lot"},""",
            """"payments":"none",""",
            """"payments":{"card":12.5},""",
        )) {
            val r = ReceiptAiParser.parse(reply(extra))
            assertNotNull(extra, r)
            assertNull(extra, r!!.payments)
            assertEquals(1, r.lines.size)
        }
        val badStore = ReceiptAiParser.parse(reply(""""store":{"name":"X","postcode":"ABC"},"time":"25:99","discount_total":"x","""))!!
        assertNull(badStore.store!!.postcode)
        assertNull(badStore.store!!.timeMinuteOfDay)
        assertNull(badStore.payments)
        assertEquals(1, badStore.lines.size)
        // A bad time alone only drops the time.
        val badTime = ReceiptAiParser.parse(reply(""""store":{"name":"X","postcode":"33000"},"time":"noon","""))!!
        assertEquals("33000", badTime.store!!.postcode)
        assertNull(badTime.store!!.timeMinuteOfDay)
    }

    @Test
    fun replyWithoutOptionalKeysStillWorks() {
        val r = ReceiptAiParser.parse(reply(""))!!
        assertNull(r.payments)
        assertEquals("SHOP", r.store!!.name)
    }

    @Test
    fun theModelReadingWinsAndTheOfflineReadingFillsGaps() = runBlocking {
        val text = """
            INTERMARCHE EXEMPLEVILLE
            12 RUE DES TILLEULS
            33000 EXEMPLEVILLE
            Plat 10,00
            MONTANT DU 10,00 EUR
            CB EMV 6,00 EUR
            TITRE RESTAURANT 4,00 EUR
            12/03/2026 12:47
        """.trimIndent()
        val f = tmp.newFile("r.txt").also { it.writeText(text) }
        val whole = """{"name":"Plat","quantity":1,"unit":null,"unit_price":1000,"total":1000,"discount_amount":0,"discount_percent":null}"""
        val model = ReceiptTextModel { _, _ -> reply(""""payments":{"card":650,"voucher":null},"store":{"town":"Autreville"},""").replace(line, whole) }
        val out = ReceiptAnalyser({ error("no reader") }, { null }, lineExtractor = { ReceiptAiExtractor(model, "s") }).analyse(f, today, emptyList(), 2) as ReceiptOutcome.Read
        assertTrue(out.byAi)
        val p = out.draft.payments!!
        assertEquals(650L, p.cardMinor)
        assertEquals(400L, p.voucherMinor)
        assertEquals(1000L, p.totalMinor)
        val s = out.draft.store!!
        assertEquals("Autreville", s.town)
        assertEquals("33000", s.postcode)
        assertEquals(12 * 60 + 47, s.timeMinuteOfDay)
    }

    // Storage

    private fun receiptFile(name: String = "a.jpg"): String {
        File(store.dir, name).writeText("x")
        return name
    }

    private val payments = ReceiptPayments(4780, 3280, 1500, null, null, 90)
    private val shop = ReceiptStoreInfo("Intermarche Exempleville", "12 Rue Des Tilleuls", "33000", "Exempleville", LocalDate.of(2026, 3, 12), 767)

    @Test
    fun markDoneStoresTheDataAndTheDraftReturnsIt_andRetryClearsIt() = runBlocking {
        val p = repo.createPending(receiptFile(), contentHash = "h1")
        repo.markDone(p.id, ExpenseDraft(amountMinor = 4780, title = "Intermarche", date = LocalDate.of(2026, 3, 12), payments = payments, store = shop))
        val read = repo.pending(p.id)!!
        assertEquals(payments, read.draft!!.payments)
        assertEquals(shop, read.draft!!.store)
        assertEquals("h1", read.contentHash)
        assertTrue(repo.markRunning(p.id))
        val again = db.expenseDao().pendingReceipt(p.id)!!
        assertNull(again.payCardMinor)
        assertNull(again.storeTown)
        assertEquals("the hash stays for the next reading", "h1", again.contentHash)
    }

    @Test
    fun completePendingWritesTheReceiptInfoAndKeepsTheUsersAmount() = runBlocking {
        val name = receiptFile()
        val p = repo.createPending(name, contentHash = "h2")
        repo.markDone(p.id, ExpenseDraft(amountMinor = 4780, title = "Shop", date = LocalDate.of(2026, 3, 12), payments = payments, store = shop))
        val (id, _) = repo.completePendingWithId(p.id, ExpenseEntity(amountMinor = 3280, currency = "EUR", categoryId = null, title = "Shop", dateDay = 20000, receiptPath = name, createdAt = 1))
        assertNull(repo.pending(p.id))
        val info = repo.receiptInfo(id)!!
        assertEquals("h2", info.contentHash)
        assertEquals(3280L, info.payCardMinor)
        assertEquals(1500L, info.payVoucherMinor)
        assertEquals(4780L, info.receiptTotalMinor)
        assertEquals(90L, info.discountMinor)
        assertEquals("Exempleville", info.storeTown)
        assertEquals("33000", info.storePostcode)
        assertEquals(LocalDate.of(2026, 3, 12).toEpochDay(), info.receiptDay)
        assertEquals(767, info.receiptMinute)
        assertNull(info.bankTxId)
        assertEquals(3280L, db.expenseDao().expense(id)!!.amountMinor)
    }

    @Test
    fun aDraftWithNothingToKeepWritesNoInfo_andDeletingTheExpenseRemovesIt() = runBlocking {
        val name = receiptFile()
        val p = repo.createPending(name)
        repo.markDone(p.id, ExpenseDraft(amountMinor = 100, title = "Shop"))
        val (id, _) = repo.completePendingWithId(p.id, ExpenseEntity(amountMinor = 100, currency = "EUR", categoryId = null, title = "Shop", dateDay = 20000, receiptPath = name, createdAt = 1))
        assertNull(repo.receiptInfo(id))

        val q = repo.createPending(receiptFile("b.jpg"), contentHash = "h3")
        repo.markDone(q.id, ExpenseDraft(amountMinor = 100, title = "Shop2"))
        val (id2, _) = repo.completePendingWithId(q.id, ExpenseEntity(amountMinor = 100, currency = "EUR", categoryId = null, title = "Shop2", dateDay = 20000, receiptPath = "b.jpg", createdAt = 2))
        assertNotNull(repo.receiptInfo(id2))
        db.expenseDao().deleteExpense(db.expenseDao().expense(id2)!!)
        assertNull(repo.receiptInfo(id2))
    }

    @Test
    fun shareDedupAlsoSeesASavedExpenseReceipt() = runBlocking {
        assertFalse(repo.hasLivePendingHash("h4"))
        val p = repo.createPending(receiptFile(), contentHash = "h4")
        assertTrue(repo.hasLivePendingHash("h4"))
        repo.markDone(p.id, ExpenseDraft(amountMinor = 100, title = "Shop"))
        val (id, _) = repo.completePendingWithId(p.id, ExpenseEntity(amountMinor = 100, currency = "EUR", categoryId = null, title = "Shop", dateDay = 20000, receiptPath = "a.jpg", createdAt = 1))
        assertTrue("saved as an expense", repo.hasLivePendingHash("h4"))
        db.expenseDao().deleteExpense(db.expenseDao().expense(id)!!)
        assertFalse("the expense is gone", repo.hasLivePendingHash("h4"))
    }

    // Backup and sync

    @Test
    fun aBackupSnapshotCarriesThePendingAndSavedReceiptData() = runBlocking {
        val live = File(tmp.newFolder("live"), "ideas.db")
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val file = Room.databaseBuilder(ctx, IdeasDatabase::class.java, live.path).allowMainThreadQueries().build()
        val r = ExpenseRepository(file.expenseDao(), store) { "EUR" }
        val saved = r.createPending(receiptFile("s.jpg"), contentHash = "hs")
        r.markDone(saved.id, ExpenseDraft(amountMinor = 4780, title = "S", payments = payments, store = shop))
        val (id, _) = r.completePendingWithId(saved.id, ExpenseEntity(amountMinor = 3280, currency = "EUR", categoryId = null, title = "S", dateDay = 20000, receiptPath = "s.jpg", createdAt = 1))
        val waiting = r.createPending(receiptFile("w.jpg"), contentHash = "hw")
        r.markDone(waiting.id, ExpenseDraft(amountMinor = 1000, title = "W", date = LocalDate.of(2026, 3, 12), payments = ReceiptPayments(1000, 1000), store = shop))
        val snapshot = File(tmp.newFolder("snap"), "ideas.db")
        assertEquals(IdeasDatabase.VERSION, DatabaseSnapshot.create(live, snapshot))
        file.close()

        val restored = Room.databaseBuilder(ctx, IdeasDatabase::class.java, snapshot.path).allowMainThreadQueries().build()
        try {
            val rr = ExpenseRepository(restored.expenseDao(), store) { "EUR" }
            assertEquals(3280L, rr.receiptInfo(id)!!.payCardMinor)
            assertEquals("Exempleville", rr.receiptInfo(id)!!.storeTown)
            assertEquals(shop, rr.pending(waiting.id)!!.draft!!.store)
            assertEquals(1000L, rr.pending(waiting.id)!!.draft!!.payments!!.cardMinor)
        } finally {
            restored.close()
        }
    }

    @Test
    fun theWireFormatIsUnchanged_andAReceiptExpenseSyncsItsAmountAndLines() = runBlocking {
        val sync = SyncTestDatabase.create(ApplicationProvider.getApplicationContext())
        try {
            val log = SyncLog(sync, sync.syncDao(), sync.expenseDao())
            val r = ExpenseRepository(sync.expenseDao(), store, log) { "EUR" }
            val p = r.createPending(receiptFile("x.jpg"), contentHash = "hx")
            val l = ReceiptLine("Plat", ReceiptQuantity(1000, null), 1000, 1000, emptyList())
            r.markDone(p.id, ExpenseDraft(amountMinor = 4780, title = "Cantine", payments = payments, store = shop), listOf(l))
            val (id, _) = r.completePendingWithId(p.id, ExpenseEntity(amountMinor = 3280, currency = "EUR", categoryId = null, title = "Cantine", dateDay = 20000, receiptPath = "x.jpg", createdAt = 1), listOf(l))
            assertNotNull(r.receiptInfo(id))
            log.capture("me", now = 1000)
            val change = log.changesAfter(0, "peer", 10).single()
            val wire = SyncWireMapper(sync.expenseDao()).toWire(change)!!
            assertEquals(3280L, wire.amountMinor)
            assertEquals(listOf("Plat"), wire.lines.map { it.name })
        } finally {
            sync.close()
        }
        val fields = dev.pfongkye.ideas.sync.WireExpense.serializer().descriptor.elementNames.toList()
        assertEquals(listOf("id", "h", "x", "mi", "a", "cu", "dd", "ti", "no", "so", "qt", "bc", "ca", "cat", "ln"), fields)
    }
}
