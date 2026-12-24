package dev.pfongkye.ideas.expenses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiptCheckTest {
    private val fixture = javaClass.getResource("/receipts/intermarche-cestas-2026-12-24.txt")!!.readText()
    private val lines = ReceiptLineItems.parse(fixture)

    @Test
    fun fixturePasses() {
        val result = ReceiptCheck.check(lines, 14944, fixture)
        assertTrue(result.findings.toString(), result.ok)
        assertEquals(0L, result.differenceMinor)
        assertEquals(15099L, lines.sumOf { it.totalMinor })
    }

    @Test
    fun mismatch_reportsSignedDifference() {
        val tampered = lines.map { if (it.name.startsWith("HERTA KNACKI")) it.copy(totalMinor = 273, unitPriceMinor = 273) else it }
        val result = ReceiptCheck.check(tampered, 14944)
        assertEquals(100L, result.differenceMinor)
        assertTrue(result.findings.any { it is ReceiptFinding.SumMismatch && it.differenceMinor == 100L })
        assertEquals(-100L, ReceiptCheck.check(tampered, 15144).differenceMinor)
    }

    @Test
    fun roundingWithinToleranceOfDiscountAndWeighedLine() {
        val one = listOf(ReceiptLine("A", ReceiptQuantity.count(2), 257, 514, listOf(ReceiptDiscount(155, 60))))
        assertTrue(ReceiptCheck.check(one, 359).ok)
        // 1 minor unit off is allowed with one discount, 2 is not.
        assertTrue(ReceiptCheck.check(one, 358).ok)
        assertEquals(-2L, ReceiptCheck.check(one, 361).differenceMinor)
        assertTrue(!ReceiptCheck.check(one, 361).ok)
    }

    @Test
    fun quantityTimesUnitMismatch() {
        val bad = listOf(ReceiptLine("Kiwi", ReceiptQuantity.count(6), 90, 500))
        val result = ReceiptCheck.check(bad, 500)
        assertEquals(listOf<ReceiptFinding>(ReceiptFinding.QuantityTimesUnitMismatch("Kiwi", 540, 500)), result.findings)
    }

    @Test
    fun discountPercentMismatch() {
        val bad = listOf(ReceiptLine("A", ReceiptQuantity.count(1), 257, 257, listOf(ReceiptDiscount(100, 60))))
        assertTrue(ReceiptCheck.check(bad, 157).findings.any { it is ReceiptFinding.DiscountMismatch })
    }

    @Test
    fun vatRecapMismatch() {
        val result = ReceiptCheck.check(lines, 14944, vatRecapTtcMinor = 14900)
        assertEquals(listOf<ReceiptFinding>(ReceiptFinding.VatMismatch(14900, 14944)), result.findings)
    }

    @Test
    fun articleCountMismatch() {
        val result = ReceiptCheck.check(lines, 14944, declaredArticleCount = 31)
        assertEquals(listOf<ReceiptFinding>(ReceiptFinding.ArticleCountMismatch(32, 31)), result.findings)
    }
}
