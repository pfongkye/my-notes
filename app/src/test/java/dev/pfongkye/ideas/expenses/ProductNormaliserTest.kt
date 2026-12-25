package dev.pfongkye.ideas.expenses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductNormaliserTest {
    @Test
    fun realReceiptNames() {
        assertEquals("kiwi jaune piece", ProductNormaliser.key("KIWI JAUNE PIECE"))
        assertEquals("galbani mascarpone", ProductNormaliser.key("GALBANI MASCARPONE 2"))
        assertEquals("herta allum nat csn", ProductNormaliser.key("HERTA ALLUM.NAT.CSN"))
        assertEquals("lime vrac", ProductNormaliser.key("LIME VRAC (kg)"))
    }

    @Test
    fun caseAccentsAndPunctuation() {
        assertEquals("creme fraiche", ProductNormaliser.key("  Crème   Fraîche "))
        assertEquals(ProductNormaliser.key("CREME FRAICHE"), ProductNormaliser.key("crème-fraîche"))
    }

    @Test
    fun trailingSizeTokensGo() {
        assertEquals("lait", ProductNormaliser.key("LAIT 1L"))
        assertEquals("pates", ProductNormaliser.key("Pates 500g"))
        assertEquals("eau", ProductNormaliser.key("Eau 75cl x6"))
        assertEquals("riz", ProductNormaliser.key("Riz 1,5 kg"))
        assertEquals("jus", ProductNormaliser.key("Jus 6x1l"))
    }

    @Test
    fun aSizeInTheMiddleOrAloneStays() {
        assertEquals("coca cola 0 zero", ProductNormaliser.key("Coca Cola 0 Zero"))
        assertEquals("500g", ProductNormaliser.key("500g"))
        assertEquals("", ProductNormaliser.key(" ... "))
    }

    @Test
    fun isDeterministic() {
        val a = ProductNormaliser.key("Galbani Mascarpone 500g")
        assertTrue(a == ProductNormaliser.key("Galbani Mascarpone 500g"))
        assertEquals(a, ProductNormaliser.key("GALBANI MASCARPONE 2"))
    }
}
