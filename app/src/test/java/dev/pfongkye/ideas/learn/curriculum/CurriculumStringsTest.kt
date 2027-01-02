package dev.pfongkye.ideas.learn.curriculum

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CurriculumStringsTest {
    private fun names(dir: String): Map<String, String> {
        val text = File("src/main/res/$dir/learn_curr_strings.xml").readText()
        return Regex("<string name=\"([^\"]+)\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL).findAll(text)
            .associate { it.groupValues[1] to it.groupValues[2] }
    }

    @Test fun `every curriculum string exists in English and French with the same placeholders`() {
        val en = names("values")
        val fr = names("values-fr")
        assertTrue(en.isNotEmpty())
        assertEquals("EN only: ${en.keys - fr.keys}, FR only: ${fr.keys - en.keys}", en.keys, fr.keys)
        assertTrue((en.keys).all { it.startsWith("learn_curr_") })
        assertTrue((en.values + fr.values).none { it.isBlank() })
        val token = Regex("%\\d\\$[sd]")
        for ((k, v) in en) {
            assertEquals(k, token.findAll(v).map { it.value }.sorted().toList(), token.findAll(fr.getValue(k)).map { it.value }.sorted().toList())
        }
    }

    @Test fun `every curriculum string used in code is defined and none is unused`() {
        val defined = names("values").keys
        val used = File("src/main/java/dev/pfongkye/ideas/learn").walkTopDown().filter { it.extension == "kt" }
            .flatMap { Regex("R\\.string\\.(learn_curr_\\w+)").findAll(it.readText()).map { m -> m.groupValues[1] } }.toSet()
        assertTrue("used but not defined: ${used - defined}", defined.containsAll(used))
        assertTrue("defined but not used: ${defined - used}", used.containsAll(defined))
    }

    @Test fun `the indicative label is in both languages and says example`() {
        assertEquals("Indicative example", names("values").getValue("learn_curr_indicative"))
        assertEquals("Exemple indicatif", names("values-fr").getValue("learn_curr_indicative"))
    }
}
