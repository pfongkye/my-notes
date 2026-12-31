package dev.pfongkye.ideas.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The expense search strings exist in English and French with the same placeholders (lint also flags a missing translation). */
class ExpenseSearchStringsTest {
    private fun res(folder: String): String {
        val file = listOf("src/main/res/$folder/strings.xml", "app/src/main/res/$folder/strings.xml").map(::File).first { it.exists() }
        return file.readText()
    }

    private fun entries(xml: String): Map<String, List<String>> =
        Regex("""<string name="(expense_search_[a-z0-9_]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).findAll(xml).associate {
            it.groupValues[1] to Regex("""%(\d\$)?[sd]""").findAll(it.groupValues[2]).map { m -> m.value }.sorted().toList()
        }

    @Test
    fun everyExpenseSearchStringHasAFrenchTwinWithTheSamePlaceholders() {
        val en = entries(res("values"))
        val fr = entries(res("values-fr"))
        assertTrue("expected the expense search strings", en.size >= 25)
        assertEquals(en.keys, fr.keys)
        for ((name, holders) in en) assertEquals("placeholders of $name", holders, fr.getValue(name))
    }

    @Test
    fun theEmbeddingDisclosureMentionsTheSeparateConfirmationForExpenses() {
        assertTrue(res("values").contains("Expense text is only sent after a separate confirmation"))
        assertTrue(res("values-fr").contains("Le texte des dépenses n"))
    }
}
