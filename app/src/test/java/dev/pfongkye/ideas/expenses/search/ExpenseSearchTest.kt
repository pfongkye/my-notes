package dev.pfongkye.ideas.expenses.search

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.EmbeddingReadiness
import dev.pfongkye.ideas.data.EmbeddingKind
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExpenseSearchTest {
    private val f = ExpenseSearchFixture()
    private val embedder = ConceptEmbedder()
    private val model = "device|m1"
    private var readiness = EmbeddingReadiness.READY
    private var cloud = false
    private var cloudAllowed = true

    @After
    fun tearDown() = f.close()

    private val search = ExpenseSearch(
        f.db, { readiness }, { model }, { embedder }, { cloudAllowed }, { cloud },
    )

    private suspend fun index() {
        ExpenseEmbeddingRunner(f.db).run(model, embedder)
        embedder.texts.clear()
        embedder.batches = 0
    }

    private fun ExpenseSearchResult.titles() = hits.map { it.title }

    @Test
    fun coffee_findsStarbucksAndCafe_byMeaning() = runBlocking {
        f.expense("Starbucks")
        f.expense("Café de Flore")
        f.expense("Carrefour")
        f.draft("CB STARBUCKS PARIS 12/03")
        index()
        val result = search.search("coffee")
        assertEquals(SearchMode.HYBRID, result.mode)
        assertEquals(setOf("Starbucks", "Café de Flore", "STARBUCKS PARIS"), result.titles().toSet())
        assertTrue(result.hits.all { it.why == MatchReason.MEANING })
    }

    @Test
    fun groceries_inFrenchAndEnglish() = runBlocking {
        f.expense("Carrefour Market")
        f.expense("Boulangerie", lines = listOf("pain"))
        f.expense("SNCF")
        index()
        assertEquals(setOf("Carrefour Market", "Boulangerie"), search.search("courses").titles().toSet())
        assertEquals(setOf("Carrefour Market", "Boulangerie"), search.search("groceries").titles().toSet())
    }

    @Test
    fun aDocFoundByBoth_ranksAboveOneFoundByOneList_andReasonsAreLabelled() = runBlocking {
        f.expense("Coffee machine repair", day = 100) // keyword and meaning
        f.expense("Starbucks", day = 300) // meaning only
        f.expense("Coffee house", day = 200, note = "zzz") // keyword and meaning too
        f.expense("Bank coffeexyz", day = 50) // keyword
        index()
        val result = search.search("coffee")
        val by = result.hits.associate { it.title to it.why }
        assertEquals(MatchReason.BOTH, by["Coffee machine repair"])
        assertEquals(MatchReason.MEANING, by["Starbucks"])
        assertEquals(MatchReason.BOTH, by.getValue("Coffee house"))
        val order = result.titles()
        assertTrue(order.indexOf("Coffee machine repair") < order.indexOf("Starbucks"))
        assertTrue(order.indexOf("Coffee house") < order.indexOf("Starbucks"))
    }

    @Test
    fun aKeywordOnlyHit_isLabelledKeyword() = runBlocking {
        // The word holds "coffee" but is not one of the embedder's coffee words, so its vector is far from the query's.
        f.expense("Coffeexyz")
        f.expense("Carrefour")
        index()
        val result = search.search("coffee")
        assertEquals(listOf("Coffeexyz"), result.titles())
        assertEquals(MatchReason.KEYWORD, result.hits.single().why)
    }

    @Test
    fun keywordIgnoresCaseAndAccents_andNeedsEveryWord() = runBlocking {
        f.expense("Café de Flore")
        f.expense("Café Procope")
        assertEquals(listOf("Café de Flore"), search.search("CAFE flo").titles())
    }

    @Test
    fun filters_applyToBothSides() = runBlocking {
        val food = f.category("food")
        val other = f.category("leisure")
        f.expense("Starbucks", category = food, day = 100, amount = 400)
        f.expense("Starbucks Lyon", category = other, day = 200, amount = 900)
        f.expense("Coffee beans", category = food, day = 300, amount = 1500)
        index()
        fun titles(filter: ExpenseSearchFilter) = runBlocking { search.search("coffee", filter).titles().toSet() }
        assertEquals(setOf("Starbucks", "Starbucks Lyon", "Coffee beans"), titles(ExpenseSearchFilter()))
        assertEquals(setOf("Starbucks Lyon", "Coffee beans"), titles(ExpenseSearchFilter(fromDay = 150)))
        assertEquals(setOf("Starbucks", "Starbucks Lyon"), titles(ExpenseSearchFilter(toDay = 250)))
        assertEquals(setOf("Starbucks Lyon"), titles(ExpenseSearchFilter(minAmountMinor = 500, maxAmountMinor = 1000)))
        assertEquals(setOf("Starbucks", "Coffee beans"), titles(ExpenseSearchFilter(categoryIds = setOf(food))))
    }

    @Test
    fun categoryFilter_singleMultipleAndNone() = runBlocking {
        val food = f.category("food")
        val leisure = f.category("leisure")
        val bills = f.category("bills")
        f.expense("Coffee one", category = food)
        f.expense("Coffee two", category = leisure)
        f.expense("Coffee three", category = bills)
        f.expense("Coffee four")
        index()
        fun titles(ids: Set<Long>) = runBlocking { search.search("coffee", ExpenseSearchFilter(categoryIds = ids)).titles().toSet() }
        assertEquals(setOf("Coffee one", "Coffee two", "Coffee three", "Coffee four"), titles(emptySet()))
        assertEquals(setOf("Coffee two"), titles(setOf(leisure)))
        assertEquals(setOf("Coffee one", "Coffee three"), titles(setOf(food, bills)))
    }

    @Test
    fun categoryFilter_productsFollowTheParentExpense_andDraftsWithoutCategoryAreLeftOut() = runBlocking {
        val food = f.category("food")
        val leisure = f.category("leisure")
        val beans = f.product("Coffee beans")
        f.expense("Market", category = food, lines = listOf("Coffee beans"), productIds = listOf(beans))
        f.expense("Coffee shop", category = leisure)
        f.draft("Coffee Corner")
        index()
        fun hits(ids: Set<Long>) = runBlocking { search.search("coffee", ExpenseSearchFilter(categoryIds = ids)).hits.map { it.kind to it.title }.toSet() }
        assertEquals(
            setOf(
                EmbeddingKind.PRODUCT to "Coffee beans", EmbeddingKind.EXPENSE to "Coffee shop",
                EmbeddingKind.BANK to "Coffee Corner", EmbeddingKind.EXPENSE to "Market",
            ),
            hits(emptySet()),
        )
        assertEquals(setOf(EmbeddingKind.PRODUCT to "Coffee beans", EmbeddingKind.EXPENSE to "Market"), hits(setOf(food)))
        assertEquals(setOf(EmbeddingKind.EXPENSE to "Coffee shop"), hits(setOf(leisure)))
    }

    @Test
    fun categoryFilter_appliesToTheMeaningHitsToo() = runBlocking {
        val food = f.category("food")
        val leisure = f.category("leisure")
        f.expense("Starbucks", category = food)
        f.expense("Starbucks Lyon", category = leisure)
        index()
        val titles = search.search("coffee", ExpenseSearchFilter(categoryIds = setOf(leisure))).titles()
        assertEquals(listOf("Starbucks Lyon"), titles)
    }

    @Test
    fun withoutAReadyEmbedder_returnsKeywordHits_andNeverCallsTheClient() = runBlocking {
        f.expense("Coffee shop")
        f.expense("Starbucks")
        index()
        readiness = EmbeddingReadiness.NEEDS_CHOICE
        val result = search.search("coffee")
        assertEquals(SearchMode.KEYWORD_ONLY_OFF, result.mode)
        assertEquals(listOf("Coffee shop"), result.titles())
        assertEquals(0, embedder.batches)
    }

    @Test
    fun cloudWithoutTheExpenseConsent_staysOnKeywords_andNeverCallsTheClient() = runBlocking {
        f.expense("Coffee shop")
        f.expense("Starbucks")
        index()
        cloud = true
        cloudAllowed = false
        val result = search.search("coffee")
        assertEquals(SearchMode.KEYWORD_NEEDS_CLOUD_CONSENT, result.mode)
        assertEquals(listOf("Coffee shop"), result.titles())
        assertEquals(0, embedder.batches)
        cloudAllowed = true
        assertEquals(SearchMode.HYBRID, search.search("coffee").mode)
    }

    @Test
    fun withoutVectors_modeIsBuilding_withCounts() = runBlocking {
        f.expense("Coffee shop")
        f.expense("Starbucks")
        val result = search.search("coffee")
        assertEquals(SearchMode.KEYWORD_ONLY_BUILDING, result.mode)
        assertEquals(listOf("Coffee shop"), result.titles())
        assertEquals(0, result.indexed)
        assertEquals(2, result.total)
        assertEquals(0, embedder.batches)
        assertEquals(0 to 2, search.indexStatus())
        index()
        assertEquals(2 to 2, search.indexStatus())
    }

    @Test
    fun anEmbedderFailure_givesKeywordHitsAndAnErrorMode() = runBlocking {
        f.expense("Coffee shop")
        f.expense("Starbucks")
        index()
        embedder.failWith = AiException.Network(IOException("down"))
        val result = search.search("coffee")
        assertEquals(SearchMode.KEYWORD_ONLY_ERROR, result.mode)
        assertEquals(listOf("Coffee shop"), result.titles())
    }

    @Test
    fun shortQueries_stayOnKeywords() = runBlocking {
        f.expense("Co-op")
        f.expense("Starbucks")
        index()
        val result = search.search("co")
        assertEquals(SearchMode.KEYWORD_ONLY_SHORT, result.mode)
        assertEquals(listOf("Co-op"), result.titles())
        assertEquals(0, embedder.batches)
    }

    @Test
    fun theQueryVector_isCachedForTheSameQuery() = runBlocking {
        f.expense("Starbucks")
        index()
        search.search("coffee")
        search.search("coffee", ExpenseSearchFilter(fromDay = 1))
        assertEquals(1, embedder.batches)
    }

    @Test
    fun aBlankQuery_findsNothing() = runBlocking {
        f.expense("Starbucks")
        index()
        assertTrue(search.search("   ").hits.isEmpty())
    }

    @Test
    fun hitsCarryWhatTheListNeeds() = runBlocking {
        val milk = f.product("Whole milk")
        val e = f.expense("Carrefour", day = 123, amount = 777, lines = listOf("LAIT"), productIds = listOf(milk))
        f.draft("CB SNCF", day = 5, amount = 1500)
        index()
        val product = search.search("milk").hits.single { it.kind == dev.pfongkye.ideas.data.EmbeddingKind.PRODUCT }
        assertEquals(e, product.openExpenseId)
        assertEquals(123L, product.dateDay)
        val bank = search.search("train").hits.single()
        assertEquals(null, bank.openExpenseId)
        assertEquals(1500L, bank.amountMinor)
        assertEquals("EUR", bank.currency)
    }
}
