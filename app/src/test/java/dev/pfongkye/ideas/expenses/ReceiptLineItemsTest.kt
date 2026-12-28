package dev.pfongkye.ideas.expenses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ReceiptLineItemsTest {
    private val fixture = javaClass.getResource("/receipts/intermarche-cestas-2026-12-24.txt")!!.readText()
    private val lines = ReceiptLineItems.parse(fixture)

    private fun line(name: String) = lines.single { it.name.startsWith(name) }

    @Test
    fun fixture_totalMerchantAndDate() {
        val draft = ReceiptTextParser.parse(fixture, LocalDate.of(2026, 12, 26))
        assertEquals(14944L, draft.amountMinor)
        assertEquals("Intermarche Cestas", draft.title)
        assertEquals(LocalDate.of(2026, 12, 24), draft.date)
    }

    @Test
    fun repeatedLinesBecomeQuantities() {
        assertEquals(ReceiptQuantity.count(6), line("KIWI JAUNE PIECE").quantity)
        assertEquals(540L, line("KIWI JAUNE PIECE").totalMinor)
        assertEquals(90L, line("KIWI JAUNE PIECE").unitPriceMinor)
        assertEquals(2, line("HERTA ALLUM").quantity.count)
        assertEquals(25, lines.size)
    }

    @Test
    fun weighedLine_overTwoLines() {
        val lime = line("LIME VRAC")
        assertEquals(ReceiptQuantity.weight(80, "kg"), lime.quantity)
        assertEquals(499L, lime.unitPriceMinor)
        assertEquals(40L, lime.totalMinor)
    }

    @Test
    fun discountAttachesToItsProduct() {
        val galbani = line("GALBANI MASCARPONE")
        assertEquals(2, galbani.quantity.count)
        assertEquals(514L, galbani.totalMinor)
        assertEquals(listOf(ReceiptDiscount(155, 60)), galbani.discounts)
        assertTrue(lines.filter { it !== galbani }.all { it.discounts.isEmpty() })
    }

    @Test
    fun stickersAndLoyaltyBlockAreNotProducts() {
        assertTrue(lines.none { it.name.contains("Pochette") || it.name.contains("Vign") || it.name.contains("AVANTAGES") || it.name.contains("SOLDE") })
        // Only the product line counts, not the loyalty advantage that repeats its name.
        assertEquals(2990L, line("POKEMON TRIVIA").totalMinor)
        assertNotNull(lines.firstOrNull { it.name.startsWith("*BIOVIVA") })
    }

    @Test
    fun recapAndArticleCount() {
        assertEquals(14944L, ReceiptLineItems.vatRecapTtcMinor(fixture))
        assertEquals(32, ReceiptLineItems.declaredArticleCount(fixture))
    }

    @Test
    fun euroSignBeforeThePriceAndTrailingVatRateAreAccepted() {
        val parsed = ReceiptLineItems.parse("Pain complet € 1,50\nLait demi 0,95 5,5%\nCafe 2,10 EUR A\nTOTAL TTC 4,55")
        assertEquals(listOf("Pain complet", "Lait demi", "Cafe"), parsed.map { it.name })
        assertEquals(listOf(150L, 95L, 210L), parsed.map { it.totalMinor })
    }
}
