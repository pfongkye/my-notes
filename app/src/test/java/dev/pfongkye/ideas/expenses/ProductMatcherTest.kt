package dev.pfongkye.ideas.expenses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProductMatcherTest {
    private fun product(id: Long, name: String, unit: String? = "", price: Long? = null, vararg extra: String) =
        KnownProduct(id, name, (listOf(ProductNormaliser.key(name)) + extra).distinct(), unit, price)

    private fun best(name: String, products: List<KnownProduct>, unit: String? = "", price: Long? = null) =
        ProductMatcher.best(ProductNormaliser.key(name), unit, price, products)

    private val mascarpone = product(1, "GALBANI MASCARPONE", price = 300)
    private val demi = product(2, "Lait demi-écrémé", price = 110)
    private val entier = product(3, "Lait entier", price = 105)

    @Test
    fun typoOfSameNameLinks() {
        val m = best("MASCARPQNE GALBANI", listOf(mascarpone, demi))!!
        assertEquals(1L, m.product.id)
        assertEquals(MatchLevel.AUTO, m.level)
    }

    @Test
    fun typoOnSingleWordLinks() {
        val m = best("MASCARPQNE", listOf(product(1, "Mascarpone", price = 300)), price = 310)!!
        assertEquals(MatchLevel.AUTO, m.level)
    }

    @Test
    fun droppedBrandIsOnlySuggested() {
        val m = best("MASCARPONE", listOf(mascarpone), price = 300)!!
        assertEquals(MatchLevel.SUGGEST, m.level)
    }

    @Test
    fun demiEcremeIsNotEntier() {
        assertNull(best("Lait entier", listOf(demi)))
        assertNull(best("Lait demi-écrémé", listOf(entier)))
        val m = best("LAIT 1/2 ECREME", listOf(demi, entier))
        assertEquals(null, m?.takeIf { it.level == MatchLevel.AUTO })
    }

    @Test
    fun extraWordNeverLinksAlone() {
        val ecreme = product(4, "Lait écrémé", price = 100)
        assertEquals(MatchLevel.SUGGEST, best("Lait demi-écrémé", listOf(ecreme))!!.level)
    }

    @Test
    fun differentUnitRulesOut() {
        assertNull(best("Mascarpone galbani", listOf(product(1, "Mascarpone galbani", unit = "kg")), unit = ""))
    }

    @Test
    fun farPriceDemotesToSuggestion() {
        val m = best("MASCARPQNE GALBANI", listOf(mascarpone), price = 600)!!
        assertEquals(MatchLevel.SUGGEST, m.level)
    }

    @Test
    fun digitsAndShortWordsMustBeEqual() {
        assertEquals(MatchLevel.SUGGEST, best("fanta 0 orange", listOf(product(1, "fanta 1 orange")))!!.level)
        assertNull(best("pate ble", listOf(product(1, "pate bio"))))
    }

    @Test
    fun aliasKeysAreCompared() {
        val p = product(1, "Mascarpone Galbani", extra = arrayOf("galbani mascarpone 250"))
        assertEquals(MatchLevel.AUTO, best("GALBANI MASCARPQNE 250", listOf(p))!!.level)
    }

    @Test
    fun emptyAndUnrelated() {
        assertNull(ProductMatcher.best("", "", null, listOf(mascarpone)))
        assertNull(best("Banane", listOf(mascarpone, demi, entier)))
    }

    @Test
    fun fastForAFewHundredProducts() {
        val many = (1L..500L).map { product(it, "produit numero $it marque$it", price = 100) }
        val start = System.nanoTime()
        repeat(20) { best("produit numeru 77 marque77", many) }
        assert((System.nanoTime() - start) / 20 < 200_000_000)
    }
}
