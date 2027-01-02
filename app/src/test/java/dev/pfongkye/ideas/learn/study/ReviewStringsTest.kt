package dev.pfongkye.ideas.learn.study

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** R51.2 for the review strings: same names and placeholders in English and French, all prefixed `learn_review_`. */
class ReviewStringsTest {
    private val res = File("src/main/res")

    private fun names(dir: String): Map<String, String> {
        val text = File(res, "$dir/learn_review_strings.xml").readText()
        return Regex("<string name=\"([^\"]+)\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL).findAll(text)
            .associate { it.groupValues[1] to it.groupValues[2] }
    }

    @Test
    fun everyReviewStringExistsInEnglishAndFrench() {
        val en = names("values")
        val fr = names("values-fr")
        assertTrue(en.size > 50)
        assertEquals("only in English: ${en.keys - fr.keys}, only in French: ${fr.keys - en.keys}", en.keys, fr.keys)
        assertTrue(en.keys.all { it.startsWith("learn_review_") })
        assertTrue((en.values + fr.values).none { it.isBlank() })
    }

    @Test
    fun placeholdersMatchBetweenLanguages() {
        val en = names("values")
        val fr = names("values-fr")
        val token = Regex("%\\d\\$[sd]")
        for ((name, value) in en) {
            assertEquals(name, token.findAll(value).map { it.value }.sorted().toList(), token.findAll(fr.getValue(name)).map { it.value }.sorted().toList())
        }
    }

    @Test
    fun noReviewStringNameClashesWithOtherLearnFiles() {
        val others = File(res, "values").listFiles { f -> f.name.startsWith("learn_") && f.name != "learn_review_strings.xml" }!!
            .flatMap { f -> Regex("<string name=\"([^\"]+)\"").findAll(f.readText()).map { it.groupValues[1] }.toList() }.toSet()
        assertTrue((names("values").keys intersect others).isEmpty())
    }
}
