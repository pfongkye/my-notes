package dev.pfongkye.ideas.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The bank sync strings exist in English and French with the same placeholders (lint also flags a missing translation). */
class BankStringsTest {
    private fun res(folder: String): String {
        val file = listOf("src/main/res/$folder/strings.xml", "app/src/main/res/$folder/strings.xml").map(::File).first { it.exists() }
        return file.readText()
    }

    /** name to the sequence of placeholders of its text, for every `bank_` string and plural item. */
    private fun bankEntries(xml: String): Map<String, List<String>> {
        val out = mutableMapOf<String, List<String>>()
        Regex("""<string name="(bank_[a-z0-9_]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach {
            out[it.groupValues[1]] = placeholders(it.groupValues[2])
        }
        Regex("""<plurals name="(bank_[a-z0-9_]+)">(.*?)</plurals>""", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach {
            out[it.groupValues[1]] = placeholders(it.groupValues[2].replace(Regex("<[^>]+>"), " "))
        }
        return out
    }

    private fun placeholders(text: String) = Regex("""%(\d\$)?[sd]""").findAll(text).map { it.value.replace(Regex("^%\\d\\$"), "%") }.toSet().sorted()

    @Test
    fun everyBankStringHasAFrenchTwinWithTheSamePlaceholders() {
        val en = bankEntries(res("values"))
        val fr = bankEntries(res("values-fr"))
        assertTrue("expected the bank strings", en.size > 60)
        assertEquals(en.keys, fr.keys)
        for ((name, holders) in en) assertEquals("placeholders of $name", holders, fr.getValue(name))
    }

    @Test
    fun theSetupStepsMentionTheRedirectAddressAndTheCertificateChoice() {
        val en = res("values")
        assertTrue(en.contains("Generate outside the browser and import public certificate"))
        assertTrue(en.contains("""<string name="bank_step_3">Set the redirect URL of the application to %1${'$'}s</string>"""))
    }
}
