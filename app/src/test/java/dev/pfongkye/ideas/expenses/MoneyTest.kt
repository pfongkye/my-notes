package dev.pfongkye.ideas.expenses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class MoneyTest {
    @Test
    fun parsesPointAndCommaDecimals() {
        assertEquals(150L, Money.parse("1.50"))
        assertEquals(150L, Money.parse("1,50"))
        assertEquals(1240L, Money.parse("12,40"))
        assertEquals(1210L, Money.parse("12.1"))
        assertEquals(1800L, Money.parse("18"))
        assertEquals(5L, Money.parse("0.05"))
        assertEquals(50L, Money.parse(",5"))
    }

    @Test
    fun threeDigitsAfterAMarkAreThousands() {
        assertEquals(123400L, Money.parse("1,234"))
        assertEquals(123450L, Money.parse("1,234.50"))
        assertEquals(123450L, Money.parse("1.234,50"))
        assertEquals(123450L, Money.parse("1 234,50"))
    }

    @Test
    fun zeroDigitCurrencyHasNoFraction() {
        assertEquals(0, Money.digitsOf("JPY"))
        assertEquals(1500L, Money.parse("1500", 0))
        assertEquals(1500L, Money.parse("1,500", 0))
        assertEquals("1500", Money.plain(1500, 0))
    }

    @Test
    fun threeDigitCurrencyReadsThreeFractionDigits() {
        assertEquals(3, Money.digitsOf("KWD"))
        assertEquals(1234L, Money.parse("1.234", 3))
        assertEquals(1500L, Money.parse("1.5", 3))
        assertEquals("1.500", Money.plain(1500, 3))
    }

    @Test
    fun unknownCurrencyFallsBackToTwoDigits() {
        assertEquals(2, Money.digitsOf("XXXX"))
        assertEquals(2, Money.digitsOf("EUR"))
    }

    @Test
    fun ignoresCurrencySignsAndRejectsText() {
        assertEquals(1999L, Money.parse("€19.99"))
        assertEquals(1999L, Money.parse(" 19,99 EUR "))
        assertNull(Money.parse(""))
        assertNull(Money.parse("abc"))
    }

    @Test
    fun plainRoundTrips() {
        assertEquals("12.40", Money.plain(1240))
        assertEquals("0.05", Money.plain(5))
        assertEquals(1240L, Money.parse(Money.plain(1240)))
    }

    @Test
    fun formatsForTheLocale() {
        assertEquals("$1.50", Money.format(150, "USD", Locale.US))
        val fr = Money.format(150, "EUR", Locale.FRANCE)
        assertEquals("1,50", fr.substringBefore('\u00a0').substringBefore(' '))
        assertEquals(true, fr.contains("€"))
    }
}
