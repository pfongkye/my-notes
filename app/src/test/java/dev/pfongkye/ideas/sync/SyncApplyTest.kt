package dev.pfongkye.ideas.sync

import dev.pfongkye.ideas.data.EmbeddingKind
import dev.pfongkye.ideas.data.ExpenseCategoryEntity
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.ProductAliasEntity
import dev.pfongkye.ideas.data.ProductEntity
import dev.pfongkye.ideas.expenses.BudgetLevel
import dev.pfongkye.ideas.expenses.search.ConceptEmbedder
import dev.pfongkye.ideas.expenses.search.ExpenseEmbeddingRunner
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What a received expense becomes on the receiving phone: categories, products, bank hint, alerts, search index. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SyncApplyTest {
    private lateinit var world: SyncWorld
    private lateinit var a: SyncDevice
    private lateinit var b: SyncDevice
    private lateinit var c: SyncDevice

    @Before
    fun setUp() {
        world = SyncWorld()
        a = world.device("A")
        b = world.device("B")
        c = world.device("C")
    }

    @After
    fun tearDown() = world.close()

    private suspend fun category(p: SyncDevice, name: String, key: String? = null, icon: String = "x", color: Int = 0, archived: Boolean = false, sort: Int = 0): Long =
        p.dao.insertCategory(ExpenseCategoryEntity(name = name, iconKey = icon, color = color, sort = sort, builtin = key != null, key = key, archived = archived))

    private suspend fun categoryOf(p: SyncDevice, syncId: String) = p.dao.categories().first { it.id == p.expense(syncId)!!.categoryId }

    @Test
    fun aBuiltinCategoryIsFoundByItsKeyEvenWhenRenamed() = runBlocking {
        a.repo.ensureSeeded()
        b.repo.ensureSeeded()
        val bFood = b.categoryNamed("Food")
        b.dao.updateCategory(bFood.copy(name = "Repas"))
        val id = a.add("Bistro", category = a.categoryNamed("Food").id)
        val before = b.dao.categories().size
        val (_, report) = world.syncOk(a, b)
        assertEquals(bFood.id, categoryOf(b, id).id)
        assertEquals(0, report.categoriesCreated)
        assertEquals(before, b.dao.categories().size)
    }

    @Test
    fun aCategoryIsFoundByItsNameWithoutCaseAccentsOrPlural() = runBlocking {
        val mine = category(b, "cafe creme", sort = 3)
        val id = a.add("Bar", category = category(a, "Cafés Crèmes", icon = "cup", color = 7))
        val (_, report) = world.syncOk(a, b)
        assertEquals(mine, categoryOf(b, id).id)
        assertEquals("cafe creme", categoryOf(b, id).name)
        assertEquals(0, report.categoriesCreated)
    }

    @Test
    fun anActiveCategoryIsPreferredAndAnArchivedMatchIsUsedWithoutBringingItBack() = runBlocking {
        val archived = category(b, "Pets", archived = true)
        val id1 = a.add("Vet", category = category(a, "Pets"))
        world.syncOk(a, b)
        assertEquals(archived, categoryOf(b, id1).id)
        assertTrue(b.dao.categories().first { it.id == archived }.archived)
        val active = category(b, "pet")
        val id2 = a.add("Pet shop", amount = 3000, day = 20100, category = a.categoryNamed("Pets").id)
        world.syncOk(a, b)
        assertEquals(active, categoryOf(b, id2).id)
    }

    @Test
    fun aMissingCategoryIsCreatedWithTheSendersIconAndColourOnceAndTravelsOn() = runBlocking {
        category(b, "Other things", sort = 4)
        val gifts = category(a, "Gifts", icon = "gift", color = 0x123456)
        val id1 = a.add("Present", category = gifts)
        val id2 = a.add("Flowers", amount = 2000, day = 20050, category = gifts)
        val (_, report) = world.syncOk(a, b)
        assertEquals(1, report.categoriesCreated)
        val created = categoryOf(b, id1)
        assertEquals(listOf("Gifts", "gift", 0x123456, false, null, 5), listOf(created.name, created.iconKey, created.color, created.builtin, created.key, created.sort))
        assertEquals(created.id, categoryOf(b, id2).id)
        world.syncOk(b, c)
        assertEquals("Gifts", categoryOf(c, id1).name)
    }

    @Test
    fun productLinesReuseAProductThroughItsAliasOrTheMatcherAndCreateOneOtherwise() = runBlocking {
        val milk = b.dao.insertProduct(ProductEntity(displayName = "Milk on B", normalisedKey = "lait demi ecreme", createdAt = 1))
        b.dao.putAlias(ProductAliasEntity("lait demi ecreme", milk))
        val mascarpone = b.dao.insertProduct(ProductEntity(displayName = "Mascarpone on B", normalisedKey = "mascarpone galbani", createdAt = 1))
        b.dao.putAlias(ProductAliasEntity("mascarpone galbani", mascarpone))
        val productsBefore = b.dao.products().size
        val id = a.add("Carrefour", lines = listOf("LAIT DEMI ECREME 1L", "MASCARPQNE GALBANI", "Chocolat noir"))
        // A names the chocolate product itself and knows its barcode: B uses them for the product it creates.
        val chocolate = a.dao.receiptLines(a.expense(id)!!.id)[2].productId!!
        a.dao.updateProduct(a.dao.product(chocolate)!!.copy(displayName = "Dark chocolate 70%", barcode = "3017620422003"))
        world.syncOk(a, b)
        val lines = b.dao.receiptLines(b.expense(id)!!.id)
        assertEquals(listOf("LAIT DEMI ECREME 1L", "MASCARPQNE GALBANI", "Chocolat noir"), lines.map { it.name })
        assertEquals(milk, lines[0].productId)
        assertEquals(mascarpone, lines[1].productId)
        assertEquals("the typo is now an alias", mascarpone, b.dao.aliasTarget("mascarpqne galbani"))
        val made = b.dao.product(lines[2].productId!!)!!
        assertEquals(listOf("Dark chocolate 70%", "3017620422003", "chocolat noir"), listOf(made.displayName, made.barcode, made.normalisedKey))
        assertEquals(productsBefore + 1, b.dao.products().size)
        // Nothing "already bought" or merchant memory is learned from someone else's purchase.
        assertEquals(emptyList<Any>(), b.dao.purchasedItems())
        assertNull(b.dao.merchantCategory("carrefour"))
    }

    @Test
    fun anEditWithNewLinesReplacesTheLinesAndDropsProductsNoLongerUsed() = runBlocking {
        val id = a.add("Shop", lines = listOf("Pommes", "Poires"))
        world.syncOk(a, b)
        a.edit { a.repo.saveWithId(a.expense(id)!!.copy(amountMinor = 2000), listOf(a.line("Pommes", 200))) }
        world.syncOk(a, b)
        val lines = b.dao.receiptLines(b.expense(id)!!.id)
        assertEquals(listOf("Pommes:200"), lines.map { "${it.name}:${it.totalMinor}" })
        assertEquals(listOf("pommes"), b.dao.products().map { it.normalisedKey })
        assertEquals(2000L, b.expense(id)!!.amountMinor)
    }

    @Test
    fun theReceiptFileIsNeverSyncedAndALocalOneIsKeptOnUpdate() = runBlocking {
        val id = a.edit {
            val e = a.repo.saveWithId(ExpenseEntity(amountMinor = 900, currency = "EUR", categoryId = null, title = "Receipt", dateDay = 20000, receiptPath = "receipts/a.jpg", createdAt = a.now)).first
            a.sync.recordForExpense(e)!!.syncId
        }
        world.syncOk(a, b)
        assertNull(b.expense(id)!!.receiptPath)
        // B attaches its own photo, A edits the title: B keeps its photo.
        b.edit { b.repo.saveWithId(b.expense(id)!!.copy(receiptPath = "receipts/b.jpg")) }
        world.syncOk(a, b)
        a.now += 60_000
        a.retitle(id, "Receipt edited")
        world.syncOk(a, b)
        assertEquals("Receipt edited", b.expense(id)!!.title)
        assertEquals("receipts/b.jpg", b.expense(id)!!.receiptPath)
        assertEquals("receipts/a.jpg", a.expense(id)!!.receiptPath)
    }

    @Test
    fun aReceivedExpenseIsOfferedToAMatchingBankDraftButNotLinked() = runBlocking {
        val draft = b.draft("CB CARREFOUR MARKET 12/03", amount = 4570, day = 20001)
        val other = b.draft("CB PHARMACIE", amount = 4570, day = 20001)
        val id = a.add("Carrefour Market", amount = 4570, day = 20000)
        world.syncOk(a, b)
        val row = b.db.bankDao().transaction(draft)!!
        assertEquals(b.expense(id)!!.id, row.matchExpenseId)
        assertNull("never linked without a tap", row.expenseId)
        assertEquals(dev.pfongkye.ideas.data.BankTxState.PENDING, row.state)
        assertNull(b.db.bankDao().transaction(other)!!.matchExpenseId)
    }

    @Test
    fun aSyncedExpenseRaisesTheBudgetAlertsOfThisPhone() = runBlocking {
        b.repo.setBudget(null, 2000, 80)
        b.add("Mine", amount = 1000, day = 20000)
        a.add("Theirs", amount = 700, day = 20001)
        val (_, report) = world.syncOk(a, b)
        val alert = report.alerts.single()
        assertEquals(BudgetLevel.WARNING, alert.level)
        assertEquals(1700L, alert.status.spent)
        // The same level is not sent twice in the month; the next level is.
        a.add("Again", amount = 50, day = 20002)
        assertEquals(emptyList<Any>(), world.syncOk(a, b).second.alerts)
        a.add("Over", amount = 500, day = 20003)
        assertEquals(BudgetLevel.OVER, world.syncOk(a, b).second.alerts.single().level)
        // A has no budget, so it never alerts.
        assertEquals(emptyList<Any>(), world.syncOk(a, b).first.alerts)
    }

    @Test
    fun aDeleteBySyncLowersTheBudgetWithoutAlertingAndAnEditThatRaisesItAlerts() = runBlocking {
        b.repo.setBudget(null, 1000, 80)
        val id = a.add("Big", amount = 500, day = 20000)
        world.syncOk(a, b)
        a.now += 60_000
        a.edit { a.repo.saveWithId(a.expense(id)!!.copy(amountMinor = 1200)) }
        assertEquals(BudgetLevel.OVER, world.syncOk(a, b).second.alerts.single().level)
        a.remove(id)
        assertEquals(emptyList<Any>(), world.syncOk(a, b).second.alerts)
    }

    @Test
    fun theSearchIndexFollowsSyncedInsertsEditsAndDeletesLikeLocalOnes() = runBlocking {
        val embedder = ConceptEmbedder()
        val model = "device|m1"
        val runner = ExpenseEmbeddingRunner(b.db, now = { 1 })
        val embeddings = b.db.expenseEmbeddingDao()
        val id = a.add("Starbucks", lines = listOf("Latte"))
        world.syncOk(a, b)
        runner.run(model, embedder, { false })
        val expenseId = b.expense(id)!!.id
        assertTrue(embeddings.hashes(model).any { it.kind == EmbeddingKind.EXPENSE && it.refId == expenseId })
        val hash = embeddings.hashes(model).first { it.kind == EmbeddingKind.EXPENSE && it.refId == expenseId }.textHash
        a.retitle(id, "Espresso bar")
        world.syncOk(a, b)
        assertEquals(expenseId, b.expense(id)!!.id)
        embedder.texts.clear()
        runner.run(model, embedder, { false })
        assertTrue(embedder.texts.toString(), embedder.texts.any { it.contains("Espresso bar") })
        assertNotEquals(hash, embeddings.hashes(model).first { it.kind == EmbeddingKind.EXPENSE && it.refId == expenseId }.textHash)
        a.remove(id)
        world.syncOk(a, b)
        runner.run(model, embedder, { false })
        assertTrue("no vector is left for the deleted expense or its product", embeddings.hashes(model).isEmpty())
    }
}
