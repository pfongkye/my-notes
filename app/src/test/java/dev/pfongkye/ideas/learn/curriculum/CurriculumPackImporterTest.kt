package dev.pfongkye.ideas.learn.curriculum

import dev.pfongkye.ideas.learn.curriculum.CurriculumTestSupport.packJson
import java.io.ByteArrayInputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CurriculumPackImporterTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun importer(dir: File = File(tmp.root, "user")) = CurriculumPackImporter(dir) { listOf(CurriculumTestSupport.french()) }

    private fun stream(text: String) = ByteArrayInputStream(text.toByteArray(Charsets.UTF_8))

    private fun rejected(r: ImportResult) = (r as ImportResult.Rejected).errors

    @Test fun `accepts a valid user pack and stores it`() {
        val imp = importer()
        val r = imp.import(stream(packJson()))
        val entry = (r as ImportResult.Imported).entry
        assertEquals("tutor-maths", entry.pack.id)
        assertEquals(PackOrigin.USER, entry.origin)
        assertFalse(entry.indicative)
        assertTrue(File(tmp.root, "user/tutor-maths.json").isFile)
    }

    @Test fun `lists the bundled example first with its indicative label then user packs`() {
        val imp = importer()
        imp.import(stream(packJson("b-pack")))
        imp.import(stream(packJson("a-pack")))
        val list = imp.list()
        assertEquals(listOf("fr-education-nationale", "a-pack", "b-pack"), list.map { it.pack.id })
        assertTrue(list[0].indicative)
        assertEquals(PackOrigin.BUNDLED, list[0].origin)
        assertFalse(list[1].indicative)
    }

    @Test fun `a user pack cannot call itself an indicative example`() {
        val r = importer().import(stream(packJson(kind = "indicative-example")))
        assertFalse((r as ImportResult.Imported).entry.indicative)
    }

    @Test fun `list is empty of user packs before any import and a profile can have none`() {
        assertEquals(listOf(PackOrigin.BUNDLED), importer().list().map { it.origin })
    }

    @Test fun `rejects invalid json with a precise message and stores nothing`() {
        val imp = importer()
        val errors = rejected(imp.import(stream("{not json")))
        assertTrue(errors.single(), errors.single().startsWith("Invalid JSON"))
        assertFalse(File(tmp.root, "user").listFiles().orEmpty().any())
    }

    @Test fun `rejects a missing prerequisite a cycle and a duplicate with the skill named`() {
        val skills = """
            {"id":"a","subject":"s","level":"l1","title":{"en":"A"},"prerequisites":["ghost","b"]},
            {"id":"b","subject":"s","level":"l1","title":{"en":"B"},"prerequisites":["a"]},
            {"id":"b","subject":"s","level":"l1","title":{"en":"B2"}}"""
        val errors = rejected(importer().import(stream(packJson(skills = skills))))
        assertTrue(errors.toString(), "Skill 'a': missing prerequisite 'ghost'" in errors)
        assertTrue(errors.toString(), errors.any { it.startsWith("Prerequisite cycle: ") })
        assertTrue(errors.toString(), "Duplicate skill id 'b'" in errors)
    }

    @Test fun `rejects an unsupported schema version`() {
        val errors = rejected(importer().import(stream(packJson().replace("\"schemaVersion\":1", "\"schemaVersion\":2"))))
        assertEquals(listOf("Unsupported schema version 2, supported version is 1"), errors)
    }

    @Test fun `rejects a file over the size limit`() {
        val big = "x".repeat(CurriculumPackImporter.MAX_BYTES + 1)
        val errors = rejected(importer().import(stream(big)))
        assertEquals(listOf("The file is larger than 2 MB"), errors)
    }

    @Test fun `a file at the size limit is read`() {
        val padded = packJson() + " ".repeat(CurriculumPackImporter.MAX_BYTES - packJson().toByteArray().size)
        assertTrue(importer().import(stream(padded)) is ImportResult.Imported)
    }

    @Test fun `rejects the id of a bundled example`() {
        val errors = rejected(importer().import(stream(packJson("fr-education-nationale"))))
        assertEquals(1, errors.size)
        assertTrue(errors[0], errors[0].contains("already used by a bundled example"))
    }

    @Test fun `rejects an id that is already imported and keeps the first file`() {
        val imp = importer()
        imp.import(stream(packJson()))
        val before = File(tmp.root, "user/tutor-maths.json").readText()
        val errors = rejected(imp.import(stream(packJson().replace("Tutor maths", "Other"))))
        assertTrue(errors[0], errors[0].contains("already imported"))
        assertEquals(before, File(tmp.root, "user/tutor-maths.json").readText())
    }

    @Test fun `rejects an id that is not a safe file name`() {
        for (id in listOf("../evil", "A-Upper", "a/b", "", ".hidden", "x".repeat(65))) {
            val r = importer().import(stream(packJson(id)))
            assertTrue("id '$id'", r is ImportResult.Rejected)
        }
        assertFalse(File(tmp.root, "evil.json").exists())
    }

    @Test fun `deletes a user pack and never a bundled one`() {
        val imp = importer()
        imp.import(stream(packJson()))
        assertFalse(imp.delete("fr-education-nationale"))
        assertFalse(imp.delete("../user/tutor-maths"))
        assertFalse(imp.delete("unknown"))
        assertTrue(imp.delete("tutor-maths"))
        assertEquals(listOf("fr-education-nationale"), imp.list().map { it.pack.id })
        // The id can be imported again after a delete.
        assertTrue(imp.import(stream(packJson())) is ImportResult.Imported)
    }

    @Test fun `a damaged stored file is skipped in the list`() {
        val imp = importer()
        imp.import(stream(packJson()))
        File(tmp.root, "user/broken.json").writeText("{")
        assertEquals(listOf("fr-education-nationale", "tutor-maths"), imp.list().map { it.pack.id })
    }

    @Test fun `the bundled loader reads the example from the assets`() {
        val packs = BundledCurriculum.load(CurriculumTestSupport.reader)
        assertEquals(listOf("fr-education-nationale"), packs.map { it.id })
        assertTrue(packs.all { it.meta.isIndicativeExample })
    }
}
