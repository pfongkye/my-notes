package dev.pfongkye.ideas.expenses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReceiptLineFormTest {
    @Test
    fun roundTripsALineWithADiscountAndAWeight() {
        val mascarpone = ReceiptLine("GALBANI MASCARPONE", ReceiptQuantity.count(2), 257, 514, listOf(ReceiptDiscount(155, 60)))
        val lime = ReceiptLine("LIME VRAC", ReceiptQuantity.weight(80, "kg"), 499, 40)
        for (line in listOf(mascarpone, lime)) assertEquals(line, ReceiptLineForm.of(line, 2).toLine(2))
        assertEquals("0.08", ReceiptLineForm.of(lime, 2).quantity)
        assertEquals(60, ReceiptLineForm.of(mascarpone, 2).percent)
    }

    @Test
    fun acceptsACommaAndRejectsBadFields() {
        val form = ReceiptLineForm(name = "Milk", quantity = "1,5", unit = "l", unitPrice = "1,20", total = "1,80")
        assertEquals(1500L, form.toLine(2)?.quantity?.milli)
        assertNull(form.copy(name = " ").toLine(2))
        assertNull(form.copy(quantity = "abc").toLine(2))
        assertNull(form.copy(total = "").toLine(2))
        assertNull(form.copy(quantity = "0").toLine(2))
    }

    @Test
    fun invalidCountIgnoresEmptyRowsAndCountsUnreadableOnes() {
        val ok = ReceiptLineForm(name = "Milk", unitPrice = "1,20", total = "1,20")
        val forms = listOf(ok, ReceiptLineForm(), ok.copy(total = "x"), ok.copy(name = ""))
        assertEquals(2, ReceiptLineForm.invalidCount(forms, 2))
        assertEquals(0, ReceiptLineForm.invalidCount(listOf(ok, ReceiptLineForm()), 2))
    }
}
