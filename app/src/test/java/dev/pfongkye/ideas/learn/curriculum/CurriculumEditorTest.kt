package dev.pfongkye.ideas.learn.curriculum

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CurriculumEditorTest {
    private fun editor(): CurriculumEditor {
        val e = CurriculumEditor(CurriculumDraft.empty("mine", "My maths", "en", "Year 5"))
        e.addSubject("Maths")
        return e
    }

    private fun CurriculumEditor.add(title: String, parent: String? = null) = addSkill(title, parent).id!!

    @Test fun `start empty has one level and no subject or skill`() {
        val d = CurriculumDraft.empty("mine", "My maths", "en", "Year 5")
        assertEquals(listOf("Year 5"), d.levels.map { it.label })
        assertTrue(d.subjects.isEmpty() && d.skills.isEmpty())
        assertEquals(emptyList<String>(), d.problems())
    }

    @Test fun `a skill needs a subject`() {
        val e = CurriculumEditor(CurriculumDraft.empty("mine", "M", "en", "Y5"))
        assertEquals(EditError.NO_SUBJECT, e.addSkill("Fractions").error)
        assertEquals(EditError.BLANK_TITLE, e.addSubject(" ").error)
    }

    @Test fun `add creates unique ids and children take the subject of the parent`() {
        val e = editor()
        val a = e.add("Fractions")
        val b = e.add("Fractions")
        assertEquals("maths.fractions", a)
        assertEquals("maths.fractions-2", b)
        val c = e.add("Halves", a)
        assertEquals(a, e.draft.skill(c)!!.parentId)
        assertEquals("maths", e.draft.skill(c)!!.subjectId)
        assertEquals(EditError.BLANK_TITLE, e.addSkill("").error)
        assertEquals(EditError.UNKNOWN_SKILL, e.addSkill("X", "nope").error)
    }

    @Test fun `rename keeps the id and drops titles in other languages`() {
        val e = CurriculumEditor(CurriculumDraft.fromPack(CurriculumTestSupport.french()), "5e")
        val id = "fr.math.c4.equations"
        assertNotNull(e.draft.skill(id)!!.titles["en"])
        assertTrue(e.rename(id, "Équations").ok)
        assertEquals(mapOf("fr" to "Équations"), e.draft.skill(id)!!.titles)
        assertEquals(EditError.BLANK_TITLE, e.rename(id, " ").error)
        assertEquals(EditError.UNKNOWN_SKILL, e.rename("nope", "x").error)
    }

    @Test fun `move changes the parent and refuses a loop or another subject`() {
        val e = editor()
        val a = e.add("A")
        val b = e.add("B", a)
        val c = e.add("C", b)
        val d = e.add("D")
        assertTrue(e.move(c, d).ok)
        assertEquals(d, e.draft.skill(c)!!.parentId)
        assertTrue(e.move(c, null).ok)
        assertNull(e.draft.skill(c)!!.parentId)
        assertEquals(EditError.CYCLE, e.move(a, b).error)
        assertEquals(EditError.CYCLE, e.move(a, a).error)
        e.addSubject("Science")
        val s = e.addSkill("Cells", subjectId = "science").id!!
        assertEquals(EditError.OTHER_SUBJECT, e.move(s, a).error)
    }

    @Test fun `delete removes the branch and the links to it`() {
        val e = editor()
        val a = e.add("A")
        val b = e.add("B", a)
        val c = e.add("C")
        e.addPrerequisite(c, b)
        assertTrue(e.delete(a).ok)
        assertEquals(listOf(c), e.draft.skills.map { it.id })
        assertTrue(e.draft.skill(c)!!.prerequisites.isEmpty())
        assertEquals(EditError.UNKNOWN_SKILL, e.delete(a).error)
    }

    @Test fun `prerequisites refuse a self link a duplicate and a cycle`() {
        val e = editor()
        val a = e.add("A")
        val b = e.add("B")
        val c = e.add("C")
        assertTrue(e.addPrerequisite(b, a).ok)
        assertTrue(e.addPrerequisite(c, b).ok)
        assertEquals(EditError.SELF_LINK, e.addPrerequisite(a, a).error)
        assertEquals(EditError.ALREADY_LINKED, e.addPrerequisite(b, a).error)
        assertEquals(EditError.CYCLE, e.addPrerequisite(a, c).error)
        assertEquals(EditError.CYCLE, e.addPrerequisite(a, b).error)
        assertEquals(EditError.UNKNOWN_SKILL, e.addPrerequisite(a, "ghost").error)
        assertTrue(e.addPrerequisite(c, a).ok)
        assertTrue(e.removePrerequisite(c, b).ok)
        assertEquals(listOf(a), e.draft.skill(c)!!.prerequisites)
        assertEquals(emptyList<String>(), e.problems())
    }

    @Test fun `level and difficulty suggestions`() {
        val e = editor()
        val l2 = e.addLevel("Year 6").id!!
        val a = e.add("A")
        assertTrue(e.setLevel(a, "year-5", l2).ok)
        assertEquals(l2, e.draft.skill(a)!!.levelTo)
        assertEquals(EditError.LEVEL_RANGE, e.setLevel(a, l2, "year-5").error)
        assertEquals(EditError.UNKNOWN_LEVEL, e.setLevel(a, "nope").error)
        assertTrue(e.setDifficulties(a, listOf(Difficulty.APPLY, Difficulty.RECALL, Difficulty.APPLY)).ok)
        assertEquals(listOf(Difficulty.RECALL, Difficulty.APPLY), e.draft.skill(a)!!.difficulties)
    }

    @Test fun `reject hides the branch accept all brings it back and accept fixes the ancestors`() {
        val e = editor()
        val a = e.add("A")
        val b = e.add("B", a)
        val c = e.add("C")
        e.addPrerequisite(c, b)
        e.setAccepted(a, false)
        assertFalse(e.draft.isAccepted(a))
        assertFalse(e.draft.isAccepted(b))
        assertEquals(listOf(c), e.draft.accepted().map { it.id })
        assertTrue(e.draft.accepted().single().prerequisites.isEmpty())
        e.setAccepted(b, true)
        assertTrue(e.draft.isAccepted(a) && e.draft.isAccepted(b))
        e.setAccepted(b, false)
        e.acceptAll()
        assertTrue(e.draft.rejected.isEmpty())
    }

    @Test fun `undo and redo walk the history and a new edit clears redo`() {
        val e = editor()
        assertTrue(e.canUndo)
        val before = e.draft
        val a = e.add("A")
        e.rename(a, "A2")
        assertTrue(e.undo())
        assertEquals("A", e.draft.skill(a)!!.titles["en"])
        assertTrue(e.canRedo)
        assertTrue(e.redo())
        assertEquals("A2", e.draft.skill(a)!!.titles["en"])
        e.undo(); e.undo(); e.undo()
        assertEquals(before.copy(subjects = emptyList()), e.draft)
        assertFalse(e.undo())
        e.redo()
        e.add("B")
        assertFalse(e.canRedo)
        assertFalse(e.redo())
    }

    @Test fun `a refused edit and a no-op do not enter the history`() {
        val e = editor()
        val a = e.add("A")
        val b = e.add("B")
        e.addPrerequisite(b, a)
        val d = e.draft
        e.addPrerequisite(a, b)
        e.setAccepted(a, true)
        assertEquals(d, e.draft)
        e.undo()
        assertTrue(e.draft.skill(b)!!.prerequisites.isEmpty())
    }

    @Test fun `export then import gives the same accepted skills`() {
        val e = editor()
        val a = e.add("Fractions")
        val b = e.add("Halves", a)
        val c = e.add("Decimals")
        e.addPrerequisite(c, b)
        e.setDifficulties(c, listOf(Difficulty.RECALL))
        val rejected = e.add("Dropped")
        e.setAccepted(rejected, false)
        val dir = java.nio.file.Files.createTempDirectory("imp").toFile()
        val imported = (CurriculumPackImporter(dir) { emptyList() }.import(e.export().byteInputStream()) as ImportResult.Imported).entry.pack
        assertEquals(e.draft.accepted().map { it.id }, imported.skills.map { it.id })
        assertEquals(e.draft.accepted(), imported.skills)
        assertEquals(e.draft.subjects, imported.subjects)
        assertEquals(e.draft.levels, imported.levels)
        assertNull(imported.skill(rejected))
        dir.deleteRecursively()
    }

    @Test fun `approve returns exactly the flatten of the accepted tree`() {
        val e = editor()
        val a = e.add("A")
        val b = e.add("B", a)
        e.addPrerequisite(b, a)
        e.add("C")
        val r = e.approve() as Approval.Approved
        assertEquals(e.draft.toPack().flatten(e.levelId), r.skills)
        assertEquals(listOf(a, b, "maths.c"), r.skills.map { it.id })
        assertEquals(listOf(a), r.skills[1].prerequisiteIds)
    }

    @Test fun `approve of an edited copy of the example keeps the level filter`() {
        val pack = CurriculumTestSupport.french()
        val e = CurriculumEditor(CurriculumDraft.copyOf(pack, "my-copy", "Copy"), "5e")
        assertNull(e.draft.meta.kind)
        assertEquals("my-copy", e.draft.id)
        e.delete("fr.math.c4.equations")
        val r = e.approve() as Approval.Approved
        assertEquals(e.draft.toPack().flatten("5e"), r.skills)
        assertTrue(r.skills.none { it.id == "fr.math.c4.equations" })
        assertTrue(r.skills.isNotEmpty())
    }

    @Test fun `approve reports problems and an empty tree`() {
        val e = editor()
        val empty = e.approve() as Approval.Invalid
        assertTrue(empty.problems.single(), empty.problems.single().contains("No skill is left"))
        val a = e.add("A")
        e.setAccepted(a, false)
        assertTrue(e.approve() is Approval.Invalid)
        assertTrue((e.approve("nope") as Approval.Invalid).problems.isNotEmpty())
    }

    @Test fun `problems lists what an import would reject`() {
        val d = CurriculumDraft.empty("mine", "M", "en", "Y5")
            .copy(subjects = listOf(CurriculumSubject("s", mapOf("en" to "S"))))
        val bad = d.copy(
            skills = listOf(
                CurriculumSkill("a", "s", null, "y5", "y5", mapOf("en" to "A"), listOf("ghost"), emptyList(), emptyList()),
            ),
        )
        assertEquals(listOf("Skill 'a': missing prerequisite 'ghost'"), CurriculumEditor(bad).problems())
        assertTrue(CurriculumEditor(bad).approve() is Approval.Invalid)
    }
}
