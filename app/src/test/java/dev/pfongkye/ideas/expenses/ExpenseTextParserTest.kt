package dev.pfongkye.ideas.expenses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class ExpenseTextParserTest {
    // A Wednesday.
    private val today = LocalDate.of(2025, 3, 12)

    private fun parse(text: String, history: List<HistoryItem> = emptyList()) = ExpenseTextParser.parse(text, today, history)

    @Test
    fun itemThenAmount() {
        val d = parse("coffee 1.50")
        assertEquals(150L, d.amountMinor)
        assertEquals("Coffee", d.title)
        assertEquals("Food", d.categoryKey)
        assertNull(d.date)
        assertNull(d.quantity)
    }

    @Test
    fun amountWithCommaThenText() {
        val d = parse("12,40 lunch at Lidl")
        assertEquals(1240L, d.amountMinor)
        assertEquals("Lunch at Lidl", d.title)
        assertEquals("Food", d.categoryKey)
    }

    @Test
    fun quantityWithUnitPrice() {
        val d = parse("3 x bread 1.20 each")
        assertEquals(360L, d.amountMinor)
        assertEquals(3, d.quantity)
        assertEquals("Bread", d.title)
        assertEquals("Groceries", d.categoryKey)
    }

    @Test
    fun quantityWithoutEachIsTheTotal() {
        val d = parse("bread x2 2.40")
        assertEquals(240L, d.amountMinor)
        assertEquals(2, d.quantity)
        assertEquals("Bread", d.title)
    }

    @Test
    fun yesterday() {
        val d = parse("yesterday taxi 18")
        assertEquals(1800L, d.amountMinor)
        assertEquals("Taxi", d.title)
        assertEquals("Transport", d.categoryKey)
        assertEquals(today.minusDays(1), d.date)
    }

    @Test
    fun weekdayMeansTheLastOne() {
        assertEquals(LocalDate.of(2025, 3, 10), parse("monday pharmacy 7.20").date)
        assertEquals(LocalDate.of(2025, 3, 7), parse("friday cinema 11").date)
        assertEquals(today, parse("wednesday coffee 2").date)
    }

    @Test
    fun french() {
        val d = parse("hier pain 1,10")
        assertEquals(110L, d.amountMinor)
        assertEquals("Pain", d.title)
        assertEquals("Groceries", d.categoryKey)
        assertEquals(today.minusDays(1), d.date)

        val e = parse("eau 0,85 €")
        assertEquals(85L, e.amountMinor)
        // Water is no longer a default category: no keyword points anywhere.
        assertNull(e.categoryKey)

        val f = parse("3 x yaourt 0,60 chacun")
        assertEquals(180L, f.amountMinor)
        assertEquals(3, f.quantity)

        assertEquals(LocalDate.of(2025, 3, 8), parse("samedi restaurant 32,50").date)
        assertEquals(today.minusDays(2), parse("avant-hier essence 40").date)
    }

    @Test
    fun currencySignPicksTheAmount() {
        val d = parse("table for 4 at the restaurant €56.30")
        assertEquals(5630L, d.amountMinor)
        assertEquals("Food", d.categoryKey)
    }

    @Test
    fun unsureFieldsAreNull() {
        val onlyText = parse("something nice")
        assertNull(onlyText.amountMinor)
        assertNull(onlyText.categoryKey)
        assertEquals("Something nice", onlyText.title)
        val onlyAmount = parse("15")
        assertEquals(1500L, onlyAmount.amountMinor)
        assertNull(onlyAmount.title)
        assertEquals(ExpenseDraft(), parse("   "))
    }

    @Test
    fun historyGivesTheCategory() {
        val d = parse("Kombucha 3.50", listOf(HistoryItem("kombucha", 4L)))
        assertEquals(4L, d.categoryId)
        assertNull(d.categoryKey)
        assertNull(parse("Kombucha 3.50").categoryId)
        assertEquals(4L, parse("café noir 2", listOf(HistoryItem("Cafe noir", 4L))).categoryId)
    }

    @Test
    fun amountUsesTheCurrencyDigits() {
        assertEquals(1500L, ExpenseTextParser.parse("lunch 1500", today, digits = 0).amountMinor)
        assertEquals(1500L, ExpenseTextParser.parse("water 1.5", today, digits = 3).amountMinor)
    }

    private val custom = listOf(
        ParserCategory(1, "Food", null),
        ParserCategory(2, "Groceries", "Supermarché"),
        ParserCategory(3, null, "Pets"),
        ParserCategory(4, null, "Café"),
    )

    @Test
    fun customLabelMatchesIgnoringCaseAccentsAndPlural() {
        assertEquals(3L, ExpenseTextParser.parse("pet food 12", today, categories = custom).categoryId)
        assertEquals(4L, ExpenseTextParser.parse("cafe 3", today, categories = custom).categoryId)
        assertEquals(3L, ExpenseTextParser.parse("12 pets", today, categories = custom).categoryId)
        assertNull(ExpenseTextParser.parse("coffee 3", today, categories = custom).categoryKey)
    }

    @Test
    fun renamedDefaultStillMatchesItsKeywords() {
        assertEquals(2L, ExpenseTextParser.parse("bread 1.20", today, categories = custom).categoryId)
        assertEquals(2L, ExpenseTextParser.parse("supermarche 20", today, categories = custom).categoryId)
    }

    @Test
    fun keywordsOfRemovedDefaultsDoNotMatch() {
        val onlyFood = listOf(ParserCategory(1, "Food", null))
        assertNull(ExpenseTextParser.parse("bread 1.20", today, categories = onlyFood).categoryId)
        assertEquals(1L, ExpenseTextParser.parse("lunch 9", today, categories = onlyFood).categoryId)
    }

    @Test
    fun historyWinsOverLabels() {
        val d = ExpenseTextParser.parse("pets 10", today, history = listOf(HistoryItem("Pets", 1L)), categories = custom)
        assertEquals(1L, d.categoryId)
    }
}
