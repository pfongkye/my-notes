package dev.pfongkye.ideas.data

import org.junit.Assert.assertEquals
import org.junit.Test

class LanguageChoiceTest {
    @Test
    fun fromName_knownNames() {
        assertEquals(LanguageChoice.FR, LanguageChoice.fromName("FR"))
        assertEquals(LanguageChoice.EN, LanguageChoice.fromName("EN"))
    }

    @Test
    fun fromName_unknownOrNullFallsBackToAuto() {
        assertEquals(LanguageChoice.AUTO, LanguageChoice.fromName("xx"))
        assertEquals(LanguageChoice.AUTO, LanguageChoice.fromName(null))
    }

    @Test
    fun fromTag_matchesPrefix() {
        assertEquals(LanguageChoice.FR, LanguageChoice.fromTag("fr-CA"))
        assertEquals(LanguageChoice.EN, LanguageChoice.fromTag("en"))
        assertEquals(LanguageChoice.AUTO, LanguageChoice.fromTag("de"))
        assertEquals(LanguageChoice.AUTO, LanguageChoice.fromTag(null))
    }
}
