package dev.pfongkye.ideas.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The household strings exist in English and French with the same placeholders, and none has an em dash. */
class HouseholdStringsTest {
    private fun res(folder: String): String {
        val file = listOf("src/main/res/$folder/strings.xml", "app/src/main/res/$folder/strings.xml").map(::File).first { it.exists() }
        return file.readText()
    }

    private fun entries(xml: String): Map<String, List<String>> {
        val out = mutableMapOf<String, List<String>>()
        Regex("""<string name="(household_[a-z0-9_]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach {
            out[it.groupValues[1]] = placeholders(it.groupValues[2])
        }
        Regex("""<plurals name="(household_[a-z0-9_]+)">(.*?)</plurals>""", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach {
            out[it.groupValues[1]] = placeholders(it.groupValues[2].replace(Regex("<[^>]+>"), " "))
        }
        return out
    }

    private fun placeholders(text: String) = Regex("""%(\d\$)?[sd]""").findAll(text).map { it.value.replace(Regex("^%\\d\\$"), "%") }.toSet().sorted()

    @Test
    fun everyHouseholdStringHasAFrenchTwinWithTheSamePlaceholders() {
        val en = entries(res("values"))
        val fr = entries(res("values-fr"))
        assertTrue("expected the household strings", en.size > 60)
        assertEquals(en.keys, fr.keys)
        for ((name, holders) in en) assertEquals("placeholders of $name", holders, fr.getValue(name))
    }

    @Test
    fun noHouseholdStringHasAnEmDash() {
        for (folder in listOf("values", "values-fr")) {
            val lines = res(folder).lines().filter { it.contains("household_") }
            assertFalse(folder, lines.any { it.contains('\u2014') })
        }
    }
}
