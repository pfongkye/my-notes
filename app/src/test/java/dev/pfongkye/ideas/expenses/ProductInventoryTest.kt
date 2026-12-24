package dev.pfongkye.ideas.expenses

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.backup.DatabaseSnapshot
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.IdeasDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProductInventoryTest {
    private lateinit var db: IdeasDatabase
    private lateinit var repo: ExpenseRepository
    private val dao get() = db.expenseDao()
    private val all = LongRange(0, 100000)

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), IdeasDatabase::class.java).allowMainThreadQueries().build()
        repo = ExpenseRepository(dao) { "EUR" }
    }

    @After
    fun tearDown() = db.close()

    private fun line(name: String, qty: Long = 1000, unit: String? = null, total: Long, discount: Long = 0) =
        ReceiptLine(name, ReceiptQuantity(qty, unit), total * 1000 / qty, total, if (discount > 0) listOf(ReceiptDiscount(discount, null)) else emptyList())

    private fun expense(date: LocalDate, category: Long? = null, barcode: String? = null) =
        ExpenseEntity(amountMinor = 1, currency = "EUR", categoryId = category, title = "Shop", dateDay = date.toEpochDay(), barcode = barcode, createdAt = 1)

    private suspend fun rows() = dao.productMonths(all.first, all.last)

    @Test
    fun sameProductUnderDifferentPrintedNamesIsOne() = runBlocking {
        repo.save(expense(LocalDate.of(2025, 3, 2)), listOf(line("GALBANI MASCARPONE 2", total = 300)))
        repo.save(expense(LocalDate.of(2025, 4, 2)), listOf(line("Galbani Mascarpone 500g", total = 320)))
        assertEquals(1, dao.products().size)
        assertEquals(listOf("2025-03", "2025-04"), rows().map { it.month })
    }

    @Test
    fun countAndWeightStaySeparate_andDiscountsAreNetted() = runBlocking {
        repo.save(expense(LocalDate.of(2025, 3, 2)), listOf(line("LIME VRAC", qty = 3000, total = 150, discount = 30), line("LIME VRAC (kg)", qty = 400, unit = "kg", total = 200)))
        val r = rows().associateBy { it.unit }
        assertEquals(3000L, r.getValue("").quantityMilli)
        assertEquals(120L, r.getValue("").spentMinor)
        assertEquals(30L, r.getValue("").discountMinor)
        assertEquals(400L, r.getValue("kg").quantityMilli)
        assertEquals(1, dao.products().size)
        assertEquals(listOf(r.getValue("kg").productId), dao.topByQuantity(all.first, all.last, "kg", 5).map { it.productId })
        assertEquals(1, dao.topBySpend(all.first, all.last, 5).map { it.unit }.filter { it == "kg" }.size)
    }

    @Test
    fun deletingAnExpenseRemovesItsLinesFromTheStats() = runBlocking {
        val id = repo.save(expense(LocalDate.of(2025, 3, 2)), listOf(line("KIWI JAUNE PIECE", total = 100))).let { dao.receiptPaths(); db.openHelper.readableDatabase.query("SELECT id FROM expense").use { it.moveToFirst(); it.getLong(0) } }
        assertEquals(1, rows().size)
        dao.deleteExpense(dao.expense(id)!!)
        assertTrue(rows().isEmpty())
        assertTrue(dao.lastPrices().isEmpty())
    }

    @Test
    fun renameKeepsTheKey_mergeMovesLinesAndAliases() = runBlocking {
        repo.save(expense(LocalDate.of(2025, 3, 2)), listOf(line("KIWI JAUNE PIECE", total = 100), line("KIWI VERT", total = 80)))
        val (a, b) = dao.products()
        assertTrue(repo.renameProduct(a.id, "Yellow kiwi"))
        assertFalse(repo.renameProduct(a.id, "  "))
        assertEquals("kiwi jaune piece", dao.product(a.id)!!.normalisedKey)
        repo.ensureSeeded()
        val cat = dao.categories().first().id
        repo.setProductCategory(b.id, cat)
        assertTrue(repo.mergeProducts(b.id, a.id))
        assertFalse(repo.mergeProducts(a.id, a.id))
        assertEquals(listOf(a.id), dao.products().map { it.id })
        assertEquals(cat, dao.product(a.id)!!.categoryId)
        // A later receipt with the merged name lands on the target.
        repo.save(expense(LocalDate.of(2025, 4, 2)), listOf(line("KIWI VERT 3", total = 90)))
        assertEquals(1, dao.products().size)
        assertEquals(180L, rows().filter { it.month == "2025-03" }.sumOf { it.spentMinor })
        assertEquals(setOf(a.id), rows().map { it.productId }.toSet())
    }

    @Test
    fun barcodeIsLinkedForASingleLine() = runBlocking {
        repo.save(expense(LocalDate.of(2025, 3, 2), barcode = "3017620422003"), listOf(line("NUTELLA 400G", total = 400)))
        assertEquals("nutella", dao.productByBarcode("3017620422003")!!.normalisedKey)
        repo.save(expense(LocalDate.of(2025, 4, 2), barcode = "3017620422003"), listOf(line("PATE A TARTINER", total = 420)))
        assertEquals(1, dao.products().size)
    }

    @Test
    fun editingWithoutNewLinesKeepsTheirProducts_andArchivedCategoryStaysOnTheRow() = runBlocking {
        repo.ensureSeeded()
        val cat = dao.categories().first()
        repo.save(expense(LocalDate.of(2025, 3, 2), category = cat.id), listOf(line("PAIN", total = 100)))
        val saved = db.openHelper.readableDatabase.query("SELECT id FROM expense").use { it.moveToFirst(); dao.expense(it.getLong(0))!! }
        repo.save(saved.copy(title = "Bakery"), null)
        repo.removeCategory(cat.id)
        val row = rows().single()
        assertEquals(cat.id, row.categoryId)
        assertEquals(100L, row.spentMinor)
        assertNull(dao.products().single().categoryId)
    }

    @Test
    fun barcodeDoesNotStealAnAliasOfAnotherProduct() = runBlocking {
        repo.save(expense(LocalDate.of(2025, 3, 2), barcode = "111"), listOf(line("NUTELLA", total = 400)))
        repo.save(expense(LocalDate.of(2025, 3, 3)), listOf(line("PATE MAISON", total = 300)))
        val maison = dao.products().first { it.normalisedKey == "pate maison" }
        repo.save(expense(LocalDate.of(2025, 4, 2), barcode = "111"), listOf(line("PATE MAISON", total = 420)))
        assertEquals(maison.id, dao.aliasTarget("pate maison"))
    }

    @Test
    fun editingAReceiptDropsProductsNoLineUsesAnymore() = runBlocking {
        repo.save(expense(LocalDate.of(2025, 3, 2)), listOf(line("KIWI", total = 100), line("LIME", total = 50)))
        val saved = db.openHelper.readableDatabase.query("SELECT id FROM expense").use { it.moveToFirst(); dao.expense(it.getLong(0))!! }
        repo.save(saved, listOf(line("KIWI", total = 100)))
        assertEquals(listOf("kiwi"), dao.products().map { it.normalisedKey })
        assertNull(dao.aliasTarget("lime"))
    }

    @Test
    fun aFailedSaveLeavesNoProductBehind() = runBlocking {
        val bad = expense(LocalDate.of(2025, 3, 2), category = 9999)
        runCatching { repo.save(bad, listOf(line("KIWI", total = 100))) }
        assertTrue(dao.products().isEmpty())
    }

    @Test
    fun productsSurviveABackupSnapshot() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = context.getDatabasePath("inventory-src.db").apply { parentFile!!.mkdirs(); delete() }
        val disk = Room.databaseBuilder(context, IdeasDatabase::class.java, file.path).allowMainThreadQueries().build()
        ExpenseRepository(disk.expenseDao()) { "EUR" }.save(expense(LocalDate.of(2025, 3, 2)), listOf(line("KIWI JAUNE PIECE", total = 100)))
        val copy = File(file.parentFile, "inventory-copy.db").apply { delete() }
        assertEquals(IdeasDatabase.VERSION, DatabaseSnapshot.create(file, copy))
        disk.close()
        val restored = Room.databaseBuilder(context, IdeasDatabase::class.java, copy.path).allowMainThreadQueries().build()
        try {
            assertEquals(listOf("kiwi jaune piece"), restored.expenseDao().products().map { it.normalisedKey })
            assertEquals(100L, restored.expenseDao().productMonths(0, 100000).single().spentMinor)
            assertEquals(1, restored.expenseDao().lastPrices().size)
        } finally {
            restored.close()
        }
    }
}
