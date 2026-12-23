package dev.pfongkye.ideas.pdf.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ValueMatchTest {
    private fun same(a: String, b: String) = ValueMatch.same(a, b)

    @Test
    fun caseAccentsAndSpacingAreNotADifference() {
        assertTrue(same("Hélène", "helene"))
        assertTrue(same("HÉLÈNE", "Hélène"))
        assertTrue(same("Jean-Pierre", "jean pierre"))
        assertTrue(same("Lambert  Dupont", "lambert dupont"))
        assertTrue(same("D'Artagnan", "d artagnan"))
        assertTrue(same("François", "Francois"))
    }

    @Test
    fun differentNamesAreADifference() {
        assertFalse(same("Alice", "Alicia"))
        assertFalse(same("Lambert", "Lambart"))
        assertFalse(same("Alice", ""))
    }

    @Test
    fun theSameDateInEveryFormatIsOneValue() {
        assertTrue(same("03/05/2016", "3 mai 2016"))
        assertTrue(same("03/05/2016", "2016-05-03"))
        assertTrue(same("3 mai 2016", "2016-05-03"))
        assertTrue(same("3 May 2016", "03/05/2016"))
        assertTrue(same("1er août 2016", "01/08/2016"))
        assertTrue(same("03-05-2016", "03.05.2016"))
    }

    @Test
    fun anotherDateIsADifference() {
        assertFalse(same("03/05/2016", "13/05/2016"))
        assertFalse(same("03/05/2016", "5 mars 2016"))
        // Not a real date: compared as text.
        assertFalse(same("31 février 2016", "03/05/2016"))
    }

    @Test
    fun phoneNumbersIgnoreSpacesDotsAndTheCountryCode() {
        assertTrue(same("06 12 34 56 78", "0612345678"))
        assertTrue(same("06.12.34.56.78", "06 12 34 56 78"))
        assertTrue(same("+33 6 12 34 56 78", "06 12 34 56 78"))
        assertTrue(same("06-12-34-56-78", "0612345678"))
        assertFalse(same("06 12 34 56 78", "06 12 34 56 79"))
    }
}
