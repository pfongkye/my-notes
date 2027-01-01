package dev.pfongkye.ideas.learn.tree

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** R51.2 for the tree screens: every string exists in English and French, with the same placeholders. */
class LearnTreeStringsTest {
    private fun load(dir: String): Map<String, String> {
        val f = File("src/main/res/$dir/learn_tree_strings.xml")
        assertTrue("missing ${f.path}", f.exists())
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f)
        val out = LinkedHashMap<String, String>()
        val strings = doc.getElementsByTagName("string")
        for (i in 0 until strings.length) out[strings.item(i).attributes.getNamedItem("name").nodeValue] = strings.item(i).textContent
        val plurals = doc.getElementsByTagName("plurals")
        for (i in 0 until plurals.length) {
            val p = plurals.item(i)
            out["plurals:" + p.attributes.getNamedItem("name").nodeValue] = p.textContent
        }
        return out
    }

    private val en = load("values")
    private val fr = load("values-fr")

    @Test
    fun sameKeysInBothLanguages() {
        assertEquals(en.keys, fr.keys)
        assertTrue(en.size > 20)
    }

    @Test
    fun allNamesArePrefixed() {
        assertTrue((en.keys + fr.keys).all { it.removePrefix("plurals:").startsWith("learn_tree_") })
    }

    @Test
    fun placeholdersMatch() {
        val re = Regex("%\\d\\$[sd]")
        for ((k, v) in en) assertEquals(k, re.findAll(v).map { it.value }.toSet(), re.findAll(fr.getValue(k)).map { it.value }.toSet())
    }

    @Test
    fun noValueIsBlank() {
        assertTrue((en.values + fr.values).none { it.isBlank() })
    }
}
