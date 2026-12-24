package dev.pfongkye.ideas.expenses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class ReceiptTextParserTest {
    private val today = LocalDate.of(2026, 12, 23)

    private val frenchSupermarket = """
        LIDL
        12 rue des Lilas
        75011 PARIS
        Tel 01.23.45.67.89
        Pain complet            1,45
        Lait demi-écrémé        0,99
        Fromage                 3,20
        SOUS-TOTAL              5,64
        TVA 5,5%                0,29
        TOTAL TTC               5,64 EUR
        Carte bancaire          5,64
        Rendu                   0,00
        22/12/2026 18:42
        Merci de votre visite
    """.trimIndent()

    @Test
    fun frenchReceipt_totalMerchantDateAndCategory() {
        val draft = ReceiptTextParser.parse(frenchSupermarket, today)
        assertEquals(564L, draft.amountMinor)
        assertEquals("Lidl", draft.title)
        assertEquals(LocalDate.of(2026, 12, 22), draft.date)
        assertEquals("Groceries", draft.categoryKey)
    }

    @Test
    fun netAPayer_winsOverSubtotalAndTax() {
        val text = """
            Boulangerie du Port
            Baguette 1,10
            Sous-total 12,00
            Remise 2,00
            NET A PAYER 10,00
            TVA 0,55
        """.trimIndent()
        val draft = ReceiptTextParser.parse(text, today)
        assertEquals(1000L, draft.amountMinor)
        assertEquals("Boulangerie du Port", draft.title)
    }

    @Test
    fun englishReceipt_totalAndWrittenDate() {
        val text = """
            COFFEE HOUSE
            Latte 4.50
            Muffin 3.25
            Subtotal 7.75
            Tax 0.62
            Total 8.37
            Dec 20, 2026
        """.trimIndent()
        val draft = ReceiptTextParser.parse(text, today)
        assertEquals(837L, draft.amountMinor)
        assertEquals("Coffee House", draft.title)
        assertEquals(LocalDate.of(2026, 12, 20), draft.date)
        assertEquals("Food", draft.categoryKey)
    }

    @Test
    fun amountOnTheLineUnderTheKeyword() {
        val text = "Pharmacie Centrale\nTOTAL\n23,40 €\n"
        val draft = ReceiptTextParser.parse(text, today)
        assertEquals(2340L, draft.amountMinor)
        assertEquals("Health", draft.categoryKey)
    }

    @Test
    fun thousandsSeparators_andFrenchMonthName() {
        val text = "Garage Martin\nTotal à payer 1 234,50 €\n3 décembre 2026"
        val draft = ReceiptTextParser.parse(text, today)
        assertEquals(123450L, draft.amountMinor)
        assertEquals(LocalDate.of(2026, 12, 3), draft.date)
    }

    @Test
    fun noKeyword_usesTheLargestAmountWithoutTaxLines() {
        val text = "Chez Paul\nCafé 2,50\nSandwich 6,00\nTVA 1,20\n"
        assertEquals(600L, ReceiptTextParser.parse(text, today).amountMinor)
    }

    @Test
    fun futureAndTooOldDatesAreIgnored() {
        assertNull(ReceiptTextParser.parse("Shop\nTotal 5,00\n01/01/2030", today).date)
        assertNull(ReceiptTextParser.parse("Shop\nTotal 5,00\n01/01/2015", today).date)
    }

    @Test
    fun slashDateIsDayFirst_andMonthFirstOnlyWhenDayFirstIsImpossible() {
        assertEquals(LocalDate.of(2026, 3, 4), ReceiptTextParser.parse("Shop\nTotal 5,00\n04/03/2026", today).date)
        assertEquals(LocalDate.of(2026, 3, 14), ReceiptTextParser.parse("Shop\nTotal 5,00\n03/14/2026", today).date)
    }

    @Test
    fun currencyWithoutDecimals() {
        val draft = ReceiptTextParser.parse("Ramen Shop\nTotal 1,250 JPY", today, digits = 0)
        assertEquals(1250L, draft.amountMinor)
    }

    @Test
    fun historyGivesTheCategoryOfAKnownMerchant() {
        val draft = ReceiptTextParser.parse("Chez Zoe\nTotal 9,00", today, history = listOf(HistoryItem("Chez Zoe", 42L)))
        assertEquals(42L, draft.categoryId)
    }

    @Test
    fun garbageGivesAnEmptyDraft() {
        val draft = ReceiptTextParser.parse("   \n\n", today)
        assertNull(draft.amountMinor)
        assertNull(draft.title)
        assertNull(draft.date)
    }

    @Test
    fun receiptUsesLabelsAndActiveDefaultsOnly() {
        val cats = listOf(ParserCategory(1, "Food", null), ParserCategory(2, null, "Vet"))
        assertEquals(2L, ReceiptTextParser.parse("Vet Clinic\nTotal 40,00", today, categories = cats).categoryId)
        // Groceries is not active: its keywords do not match.
        assertNull(ReceiptTextParser.parse("Lidl\nbread\nmilk\nTotal 5,00", today, categories = cats).categoryId)
        assertEquals(1L, ReceiptTextParser.parse("Pizza Roma\nTotal 12,00", today, categories = cats).categoryId)
    }

    @Test
    fun totalTvaLineWithoutMontantDuIsNotTheTotal() {
        val text = "Shop\nPain 3,00\nLait 1,20\nTOTAL TVA 0,23\nTOTAL 4,20"
        assertEquals(420L, ReceiptTextParser.parse(text, today).amountMinor)
        // With only a VAT line and no total, the VAT is still not returned as the total.
        assertEquals(300L, ReceiptTextParser.parse("Shop\nPain 3,00\nTOTAL TVA 0,20", today).amountMinor)
    }

    @Test
    fun splitPaymentGivesTheReceiptTotalNotTheCardPart() {
        val text = "Shop\nArticle 50,00\nTOTAL 50,00\nCB EMV 30,00\nBON ACHAT 20,00"
        assertEquals(5000L, ReceiptTextParser.parse(text, today).amountMinor)
        val du = "Shop\nArticle 50,00\nMONTANT DU 50,00\nCARTE BANCAIRE 30,00\nBON ACHAT 20,00"
        assertEquals(5000L, ReceiptTextParser.parse(du, today).amountMinor)
    }
}
