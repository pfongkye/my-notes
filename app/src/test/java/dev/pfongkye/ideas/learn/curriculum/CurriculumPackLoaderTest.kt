package dev.pfongkye.ideas.learn.curriculum

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CurriculumPackLoaderTest {
    private val assetDir = listOf("src/main/assets", "app/src/main/assets").map { File(it) }.first { it.isDirectory }

    private val reader = CurriculumAssetReader { path -> File(assetDir, path).inputStream() }

    private fun french() = CurriculumPackLoader.loadAsset(reader, "fr-education-nationale.json")

    private fun sample() = CurriculumPackLoader.load(
        checkNotNull(javaClass.classLoader.getResourceAsStream("learn/curriculum/sample-en-uk-demo.json")),
    )

    private fun skill(id: String, extra: String = "", title: String = """{"en":"T","fr":"T"}""", subject: String = "s") =
        """{"id":"$id","subject":"$subject","level":"l1","title":$title$extra}"""

    private fun pack(skills: List<String>, version: Int = 1, subjects: String = """[{"id":"s","title":{"en":"S","fr":"S"}}]""") =
        """{"meta":{"note":"n","source":"project-written","attribution":"project-written"},"id":"p","schemaVersion":$version,
            "country":"FR","language":"fr","name":{"fr":"P"},"levels":[{"id":"l1","label":"L1","order":1}],
            "subjects":$subjects,"skills":[${skills.joinToString(",")}]}"""

    private fun errorsOf(text: String): List<String> =
        assertThrows(CurriculumPackException::class.java) { CurriculumPackLoader.parse(text) }.errors

    @Test fun `french pack loads`() {
        val p = french()
        assertEquals("fr-education-nationale", p.id)
        assertEquals("FR", p.country)
        assertEquals("fr", p.language)
        assertEquals(12, p.levels.size)
        assertEquals(7, p.subjects.size)
    }

    @Test fun `french pack states it is project-written and needs review`() {
        val p = french()
        assertEquals("project-written", p.meta.source)
        assertEquals("project-written", p.meta.attribution)
        assertTrue(p.meta.note.contains("not a copy of the official"))
        assertEquals("needs-human-review", p.meta.reviewStatus)
    }

    @Test fun `french pack is labelled as an indicative example`() {
        val p = french()
        assertEquals("indicative-example", p.meta.kind)
        assertTrue(p.meta.isIndicativeExample)
        assertEquals("needs-human-review", p.meta.reviewStatus)
    }

    @Test fun `a pack without a kind loads and is not an indicative example`() {
        val p = CurriculumPackLoader.parse(pack(listOf(skill("a"))))
        assertEquals(null, p.meta.kind)
        assertFalse(p.meta.isIndicativeExample)
        assertFalse(sample().meta.isIndicativeExample)
    }

    @Test fun `french pack size is within range`() {
        assertTrue(french().skills.size in 150..300)
    }

    @Test fun `french pack ids are unique and links resolve`() {
        val p = french()
        val ids = p.skills.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        val subjects = p.subjects.map { it.id }.toSet()
        for (s in p.skills) {
            assertTrue(s.id, s.subjectId in subjects)
            s.prerequisites.forEach { assertNotNull("${s.id} -> $it", p.skill(it)) }
            s.parentId?.let { assertEquals(s.subjectId, p.skill(it)?.subjectId) }
            assertTrue(s.id.startsWith("fr.${s.subjectId}."))
        }
    }

    @Test fun `french pack prerequisites go from a level to the same or a later level never backwards`() {
        val p = french()
        for (s in p.skills) for (pre in s.prerequisites) {
            val a = p.findLevel(p.skill(pre)!!.levelFrom)!!.order
            val b = p.findLevel(s.levelFrom)!!.order
            assertTrue("${s.id} needs $pre from a later level", a <= b)
        }
    }

    @Test fun `every french skill has French and English titles and a difficulty`() {
        for (s in french().skills) {
            assertFalse(s.id, s.titles["fr"].isNullOrBlank())
            assertFalse(s.id, s.titles["en"].isNullOrBlank())
            assertTrue(s.id, s.difficulties.isNotEmpty())
        }
    }

    @Test fun `every level and subject of the french pack has skills`() {
        val p = french()
        for (l in p.levels) assertTrue(l.id, p.skills.any { it.levelFrom == l.id })
        for (s in p.subjects) assertTrue(s.id, p.skills.any { it.subjectId == s.id })
    }

    @Test fun `stable example id exists`() {
        assertNotNull(french().skill("fr.math.c4.equations"))
    }

    @Test fun `fractions come before proportionality and equations before functions`() {
        val p = french()
        assertTrue("fr.math.c3.fractions" in p.skill("fr.math.c3.fractionsmore")!!.prerequisites)
        assertTrue("fr.math.c3.fractionsmore" in p.skill("fr.math.c3.proportion")!!.prerequisites)
        assertTrue("fr.math.c4.eqadvanced" in p.skill("fr.math.c4.funcs")!!.prerequisites)
    }

    @Test fun `level filter returns the skills of a grade by label`() {
        val p = french()
        val flat = p.flatten("5e", setOf("math"))
        val expected = p.skills.filter { it.subjectId == "math" && it.levelFrom == "5e" }.map { it.id }.toSet()
        assertEquals(expected, flat.map { it.id }.toSet())
        assertTrue(flat.all { it.levelId == "5e" && it.subjectId == "math" })
        assertTrue(flat.any { it.id == "fr.math.c4.equations" })
        assertTrue(flat.none { it.id == "fr.math.c4.pythagoras" })
    }

    @Test fun `flatten keeps parents before children and reports outside links`() {
        val flat = french().flatten("5e", setOf("math"))
        val pos = flat.withIndex().associate { it.value.id to it.index }
        val tri = flat.first { it.id == "fr.math.c4.triangles" }
        assertEquals("fr.math.c4.geometry", tri.parentId)
        assertTrue(pos.getValue("fr.math.c4.geometry") < pos.getValue(tri.id))
        val eq = flat.first { it.id == "fr.math.c4.equations" }
        assertEquals(listOf("fr.math.c4.literal"), eq.prerequisiteIds)
        val literal = flat.first { it.id == "fr.math.c4.literal" }
        assertEquals(listOf("fr.math.c4.relative"), literal.prerequisiteIds)
        val relative = flat.first { it.id == "fr.math.c4.relative" }
        assertEquals(listOf("fr.math.c3.decimalops"), relative.outsidePrerequisiteIds)
        assertTrue(relative.prerequisiteIds.isEmpty())
        assertEquals("Nombres relatifs", relative.title)
        assertEquals("Signed numbers", relative.titleEn)
    }

    @Test fun `flatten with a child whose parent is outside the selection has a null parent`() {
        val flat = sample().flatten("y9", setOf("maths"))
        // the group skill spans y8 to y9 so it is present at y9
        assertEquals("gb.maths.y8.algebra-group", flat.first { it.id == "gb.maths.y9.graphs" }.parentId)
        val y7 = sample().flatten("y7")
        assertTrue(y7.all { it.parentId == null })
    }

    @Test fun `flatten rejects an unknown level or subject`() {
        assertThrows(IllegalArgumentException::class.java) { french().flatten("12e") }
        assertThrows(IllegalArgumentException::class.java) { french().flatten("5e", setOf("nope")) }
    }

    @Test fun `flatten without subjects returns every subject`() {
        val flat = french().flatten("Terminale")
        assertTrue(flat.map { it.subjectId }.toSet().size >= 5)
    }

    @Test fun `second sample pack loads with the same loader`() {
        val p = sample()
        assertEquals("sample-en-uk-demo", p.id)
        assertEquals("en", p.language)
        assertEquals(12, p.skills.size)
        assertEquals(2, p.flatten("Year 8", setOf("science")).size)
        assertEquals(setOf("gb.maths.y8.algebra-group", "gb.maths.y8.equations"), p.flatten("y8", setOf("maths")).map { it.id }.toSet())
    }

    @Test fun `missing prerequisite names the skill`() {
        val e = errorsOf(pack(listOf(skill("a", ""","prerequisites":["ghost"]"""))))
        assertTrue(e.toString(), e.contains("Skill 'a': missing prerequisite 'ghost'"))
    }

    @Test fun `prerequisite cycle is reported`() {
        val e = errorsOf(
            pack(listOf(skill("a", ""","prerequisites":["b"]"""), skill("b", ""","prerequisites":["c"]"""), skill("c", ""","prerequisites":["a"]"""))),
        )
        assertTrue(e.toString(), e.any { it.startsWith("Prerequisite cycle:") && it.contains("a") && it.contains("b") && it.contains("c") })
    }

    @Test fun `self prerequisite is a cycle`() {
        val e = errorsOf(pack(listOf(skill("a", ""","prerequisites":["a"]"""))))
        assertTrue(e.toString(), e.contains("Prerequisite cycle: a -> a"))
    }

    @Test fun `duplicate id is reported`() {
        val e = errorsOf(pack(listOf(skill("a"), skill("a"))))
        assertTrue(e.toString(), e.contains("Duplicate skill id 'a'"))
    }

    @Test fun `unknown subject is reported`() {
        val e = errorsOf(pack(listOf(skill("a", subject = "zzz"))))
        assertTrue(e.toString(), e.contains("Skill 'a': unknown subject 'zzz'"))
    }

    @Test fun `unknown parent is reported`() {
        val e = errorsOf(pack(listOf(skill("a", ""","parent":"nope""""))))
        assertTrue(e.toString(), e.contains("Skill 'a': unknown parent 'nope'"))
    }

    @Test fun `parent cycle is reported`() {
        val e = errorsOf(pack(listOf(skill("a", ""","parent":"b""""), skill("b", ""","parent":"a""""))))
        assertTrue(e.toString(), e.any { it.startsWith("Parent cycle:") && it.contains("a -> b -> a") })
    }

    @Test fun `unsupported schema version is reported`() {
        val e = errorsOf(pack(listOf(skill("a")), version = 2))
        assertTrue(e.toString(), e.single().startsWith("Unsupported schema version 2"))
    }

    @Test fun `missing title in pack language is reported`() {
        val e = errorsOf(pack(listOf(skill("a", title = """{"en":"Only English"}"""))))
        assertTrue(e.toString(), e.contains("Skill 'a': missing title in pack language 'fr'"))
    }

    @Test fun `unknown level and bad json are reported`() {
        val e = errorsOf(pack(listOf("""{"id":"a","subject":"s","level":"zz","title":{"fr":"A"}}""")))
        assertTrue(e.toString(), e.contains("Skill 'a': unknown level 'zz'"))
        assertTrue(errorsOf("{ not json").single().startsWith("Invalid JSON"))
    }

    @Test fun `several errors are collected together`() {
        val e = errorsOf(pack(listOf(skill("a", ""","prerequisites":["x"]"""), skill("a", subject = "q"))))
        assertTrue(e.size >= 3)
    }
}
