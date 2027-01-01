package dev.pfongkye.ideas.learn

import dev.pfongkye.ideas.learn.settings.LearnRecommended
import dev.pfongkye.ideas.modules.AppModule
import dev.pfongkye.ideas.modules.ModuleTabs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LearnStringsTest {
    private val res = File("src/main/res")

    /** The strings of every `learn_*_strings.xml` file of [dir], so a new Learn step can add its own file. */
    private fun names(dir: String): Map<String, String> {
        val files = File(res, dir).listFiles { f -> Regex("learn_\\w+_strings\\.xml").matches(f.name) }.orEmpty().sortedBy { it.name }
        return files.flatMap { namesOf(it).toList() }.toMap()
    }

    private fun namesOf(file: File): Map<String, String> {
        val text = file.readText()
        return Regex("<string name=\"([^\"]+)\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL).findAll(text)
            .associate { it.groupValues[1] to it.groupValues[2] }
    }

    /** R51.2: a Learn string missing in one language fails this test. */
    @Test
    fun everyLearnStringExistsInEnglishAndFrench() {
        val en = names("values")
        val fr = names("values-fr")
        assertTrue(en.isNotEmpty())
        assertEquals("only in English: ${en.keys - fr.keys}, only in French: ${fr.keys - en.keys}", en.keys, fr.keys)
        assertTrue(en.keys.all { it.startsWith("learn_") })
        assertTrue("empty string", (en.values + fr.values).none { it.isBlank() })
    }

    /** Placeholders must match, so a French string cannot crash with a missing argument. */
    @Test
    fun placeholdersMatchBetweenLanguages() {
        val en = names("values")
        val fr = names("values-fr")
        val token = Regex("%\\d\\$[sd]")
        for ((name, value) in en) {
            assertEquals(name, token.findAll(value).map { it.value }.sorted().toList(), token.findAll(fr.getValue(name)).map { it.value }.sorted().toList())
        }
    }

    /** Every Learn string the code uses is defined, so the build never reads a missing name. */
    @Test
    fun everyLearnStringUsedInCodeIsDefined() {
        val defined = names("values").keys
        val used = File("src/main/java/dev/pfongkye/ideas").walkTopDown().filter { it.extension == "kt" }
            .flatMap { Regex("R\\.string\\.(learn_\\w+)").findAll(it.readText()).map { m -> m.groupValues[1] } }.toSet()
        assertTrue("used but not defined: ${used - defined}", defined.containsAll(used))
    }

    /** The recommended model ids live in `LearnRecommended.kt` only. */
    @Test
    fun noModelIdIsHardCodedOutsideLearnRecommended() {
        val ids = Regex("\"((qwen|google|anthropic|mistralai|meta-llama)/[\\w.:-]+|gemini-[\\w.-]+)\"")
        val offenders = File("src/main/java/dev/pfongkye/ideas/learn").walkTopDown()
            .filter { it.extension == "kt" && it.name != "LearnRecommended.kt" && ids.containsMatchIn(it.readText()) }
            .map { it.name }.toList()
        assertTrue("model ids outside LearnRecommended.kt: $offenders", offenders.isEmpty())
        assertEquals("2027-01-01", LearnRecommended.REVIEWED_ON)
        assertTrue(File("src/main/java/dev/pfongkye/ideas/learn/settings/LearnRecommended.kt").readText().contains("2027-01-01"))
    }

    @Test
    fun learnIsAnOptionalModuleWithItsOwnTab() {
        assertTrue(AppModule.LEARN in AppModule.optional)
        assertEquals("learn", AppModule.LEARN.id)
        assertEquals(emptyList<AppModule>(), ModuleTabs.visible(emptySet()))
        assertEquals(listOf(AppModule.NOTES, AppModule.LEARN), ModuleTabs.visible(setOf("learn")))
        assertEquals(AppModule.NOTES, ModuleTabs.resolveSelected("learn", ModuleTabs.visible(emptySet())))
        assertEquals(AppModule.NOTES, ModuleTabs.backTarget(AppModule.LEARN))
    }

    @Test
    fun theBarShowsOnTheLearnTopLevelOnly() {
        val tabs = ModuleTabs.visible(setOf("learn"))
        assertTrue(ModuleTabs.showBar(tabs, AppModule.LEARN, notesAtTopLevel = false))
        assertFalse(ModuleTabs.showBar(tabs, AppModule.LEARN, notesAtTopLevel = false, learnAtTopLevel = false))
    }
}
