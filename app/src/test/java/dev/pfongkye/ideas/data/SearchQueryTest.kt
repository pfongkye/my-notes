package dev.pfongkye.ideas.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchQueryTest {
    private fun match(raw: String) = SearchQuery.parse(raw).toMatch()

    @Test
    fun words_becomeFoldedPrefixTerms_joinedByAnd() {
        assertEquals("ecole*", match("école"))
        assertEquals("elena*", match("Eléna"))
        assertEquals("sync* ecole*", match("SYNC école"))
        assertEquals("oeuvre*", match("œuvre"))
        assertEquals("facade*", match("façade"))
        assertEquals("strasse*", match("Straße"))
    }

    @Test
    fun apostrophesAndHyphensSplitWords_andElisionsAreDropped() {
        assertEquals("ete*", match("l'été"))
        assertEquals("ete*", match("l\u2019été"))
        assertEquals("abord*", match("d'abord"))
        assertEquals("peut* etre*", match("peut-être"))
        assertEquals("o* clock*", match("o'clock"))
        assertEquals("rock* roll*", match("rock'n'roll"))
    }

    @Test
    fun elision_onlyForFrenchArticles_andNotInsideAPhrase() {
        assertEquals("o* brien*", match("o'brien"))
        assertEquals("elle* est*", match("qu'elle est"))
        assertEquals("\"l ete\"", match("\"l'été\""))
        assertEquals("\"o brien\"", match("\"o'brien\""))
    }

    @Test
    fun numberCharacters_areWordCharacters() {
        assertEquals("x²*", match("x²"))
        assertEquals("½*", match("½"))
    }

    @Test
    fun quotedPhrase_staysAPhrase() {
        assertEquals("\"fiche sanitaire\"", match("\"fiche sanitaire\""))
        assertEquals("\"fiche sanitaire\" ecole*", match("\"Fiche  sanitaire\" école"))
        assertEquals("\"ete\"", match("\"été\""))
        assertEquals("\"a b\"", match("\"a b"))
        assertNull(match("\"\""))
    }

    @Test
    fun operatorsAndSpecialCharactersAreDropped() {
        assertEquals("a* b*", match("a OR b"))
        assertEquals("a* b*", match("a AND b"))
        assertEquals("a*", match("NOT a"))
        assertEquals("a* b*", match("a NEAR b"))
        assertEquals("a* 3* b*", match("a NEAR/3 b"))
        assertEquals("title*", match("title:"))
        assertEquals("a* b*", match("(a) -b"))
        assertEquals("a*", match("*a*"))
        assertEquals("or* and*", match("or and"))
    }

    @Test
    fun nothingSearchable_givesNoQuery() {
        for (raw in listOf("", " ", "   \t\n", "*", "**", "-", ":", "()", "\"", "\"\"", "OR", "AND NOT", "NEAR", "^", "'", "\u0301", "...", "\\")) {
            assertNull("[$raw]", match(raw))
            assertTrue(SearchQuery.parse(raw).isEmpty)
        }
    }

    @Test
    fun hostileInput_neverThrows_andOnlyYieldsSafeCharacters() {
        val hostile = listOf(
            "\"", "\"\"\"", "'; DROP TABLE card; --", "a\" OR \"b", "col:val", "title:ecole AND (x OR y)", "NEAR/2", "a*b*c*",
            "-a -b", "^start", "{}[]", "\u0000", "\uD83D\uDE00", "\uD83D", "a\u0000b", "%_", "\\\"", "x".repeat(10_000), "a ".repeat(5_000),
            "\"" + "a ".repeat(2000), "\u200b\u200d", "٣٤", "日本語 テスト", "İstanbul", "ǅ",
        )
        for (raw in hostile) {
            val m = match(raw) ?: continue
            for (c in m) assertTrue("$m in [$raw]", Character.isLetterOrDigit(c) || c == ' ' || c == '*' || c == '"')
            assertTrue(SearchQuery.parse(raw).terms.size <= SearchQuery.MAX_TERMS)
        }
    }

    @Test
    fun wordsAreCapped() {
        assertEquals(64, SearchQuery.parse("x".repeat(500)).terms.single().words.single().length)
    }
}
