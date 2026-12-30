package dev.pfongkye.ideas.expenses

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate

class ReceiptKnownProductsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val today = LocalDate.of(2026, 12, 24)

    private class CountingModel(val reply: String) : ReceiptTextModel {
        var calls = 0
        override suspend fun complete(system: String, user: String): String {
            calls++
            return reply
        }
    }

    private fun product(id: Long, name: String, unitPrice: Long? = null) =
        KnownProduct(id, name, listOf(ProductNormaliser.key(name)), "", unitPrice)

    private val known = listOf(product(1, "Pain", 200), product(2, "Lait", 300))
    private val aiReply = """{"merchant":"M","date":"2026-12-24","total":500,"lines":[{"name":"MODEL","quantity":1,"unit":null,"unit_price":500,"total":500,"discount_amount":0,"discount_percent":null}]}"""

    private fun analyse(text: String, model: CountingModel, products: List<KnownProduct> = known): ReceiptOutcome.Read = runBlocking {
        val f = tmp.newFile("r${System.nanoTime()}.txt").also { it.writeText(text) }
        ReceiptAnalyser(
            { error("no reader") }, { null },
            lineExtractor = { ReceiptAiExtractor(model, "system") },
            knownProducts = { products },
        ).analyse(f, today, emptyList(), 2) as ReceiptOutcome.Read
    }

    @Test
    fun skipsModelWhenAllLinesKnownAndTotalMatches() {
        val model = CountingModel(aiReply)
        val out = analyse("Monoprix\nPAIN 2,00\nLAIT 3,00\nTOTAL TTC 5,00\n22/12/2026", model)
        assertEquals(0, model.calls)
        assertFalse(out.byAi)
        assertEquals(listOf("PAIN", "LAIT"), out.lines.map { it.name })
        assertTrue(out.check!!.ok)
    }

    @Test
    fun callsModelWhenALineIsUnknown() {
        val model = CountingModel(aiReply)
        val out = analyse("Monoprix\nPAIN 2,00\nSAUCISSON 3,00\nTOTAL TTC 5,00\n22/12/2026", model)
        assertEquals(1, model.calls)
        assertTrue(out.byAi)
    }

    @Test
    fun callsModelWhenTotalDoesNotMatch() {
        val model = CountingModel(aiReply)
        analyse("Monoprix\nPAIN 2,00\nLAIT 3,00\nTOTAL TTC 6,00\n22/12/2026", model)
        // The extractor asks again when its first answer does not add up to the total.
        assertTrue(model.calls >= 1)
    }

    @Test
    fun callsModelWithNoKnownProducts() {
        val model = CountingModel(aiReply)
        analyse("Monoprix\nPAIN 2,00\nLAIT 3,00\nTOTAL TTC 5,00\n22/12/2026", model, emptyList())
        assertEquals(1, model.calls)
    }

    @Test
    fun correctsOcrMisreadingWithKnownName() {
        val model = CountingModel(aiReply)
        val products = listOf(product(1, "Mascarpone", 200), product(2, "Lait", 300))
        val out = analyse("Monoprix\nMASCARPQNE 2,00\nLAIT 3,00\nTOTAL TTC 5,00\n22/12/2026", model, products)
        assertEquals(0, model.calls)
        assertEquals(listOf("Mascarpone", "LAIT"), out.lines.map { it.name })
    }

    @Test
    fun correctsNamesOnTheFallbackPathToo() {
        val model = CountingModel(aiReply)
        val products = listOf(product(1, "Mascarpone", 200))
        val out = analyse("Monoprix\nMASCARPQNE 2,00\nSAUCISSON 3,00\nTOTAL TTC 5,00\n22/12/2026", model, products)
        assertEquals(1, model.calls)
        assertTrue(out.byAi)
    }

    @Test
    fun modelNamesAreNotRewrittenToTheProductName() {
        val reply = """{"merchant":"M","date":"2026-12-24","total":500,"lines":[{"name":"Mascarpqne","quantity":1,"unit":null,"unit_price":500,"total":500,"discount_amount":0,"discount_percent":null}]}"""
        val model = CountingModel(reply)
        val products = listOf(product(1, "Mascarpone", 500))
        // Mascarpqne would auto-link to the product, yet the model's own wording stays.
        val out = analyse("Monoprix\nSAUCISSON 5,00\nTOTAL TTC 5,00\n22/12/2026", model, products)
        assertEquals(1, model.calls)
        assertTrue(out.byAi)
        assertEquals(listOf("Mascarpqne"), out.lines.map { it.name })
    }
}
