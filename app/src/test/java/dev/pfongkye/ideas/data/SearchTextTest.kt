package dev.pfongkye.ideas.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchTextTest {
    @Test
    fun fold_removesCaseAccentsAndLigatures() {
        assertEquals("elena", SearchText.fold("Eléna"))
        assertEquals("ecole", SearchText.fold("école"))
        assertEquals("l'ete", SearchText.fold("l'été"))
        assertEquals("oeuvre", SearchText.fold("œuvre"))
        assertEquals("oeuvre", SearchText.fold("ŒUVRE"))
        assertEquals("ca", SearchText.fold("ça"))
        assertEquals("strasse", SearchText.fold("Straße"))
        assertEquals("caesar", SearchText.fold("Cæsar"))
        assertEquals("ete", SearchText.fold("e\u0301te\u0301"))
        assertEquals("istanbul", SearchText.fold("İstanbul"))
    }

    @Test
    fun foldWithMap_mapsFoldedRangesBackToTheOriginal() {
        val text = "Une œuvre à l'école"
        val folded = SearchText.foldWithMap(text)
        assertEquals("une oeuvre a l'ecole", folded.text)
        val at = folded.text.indexOf("oeuvre")
        assertEquals("œuvre", text.substring(folded.originalRange(at, at + 6)))
        val ecole = folded.text.indexOf("ecole")
        assertEquals("école", text.substring(folded.originalRange(ecole, ecole + 5)))
    }

    @Test
    fun stripMarkdown_keepsTheWords() {
        val md = "# Title\n\n- **bold** and *italic* and `code`\n1. [link text](http://x.y/z) ![alt](p.png)\n> quote\n```kotlin\nval a = 1\n```\n---\n| a | b |"
        assertEquals(
            "Title bold and italic and code link text alt quote val a = 1 a b",
            SearchText.plain(md),
        )
        assertEquals("snake_case_name", SearchText.plain("snake_case_name"))
        assertEquals("2 * 3 * 4", SearchText.plain("2 * 3 * 4"))
    }

    @Test
    fun tokens_splitOnNonLettersAndDigits() {
        assertEquals(listOf("l", "ete", "2024", "ok"), SearchText.tokens("l'ete, 2024-ok!"))
    }
}
