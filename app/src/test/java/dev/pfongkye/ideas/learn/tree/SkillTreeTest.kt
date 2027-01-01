package dev.pfongkye.ideas.learn.tree

import dev.pfongkye.ideas.learn.tree.model.SampleTrees
import dev.pfongkye.ideas.learn.tree.model.SkillNode
import dev.pfongkye.ideas.learn.tree.model.SkillTree
import dev.pfongkye.ideas.learn.tree.model.listItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillTreeTest {
    private val tree = SampleTrees.small()

    @Test
    fun pathAndDepth() {
        assertEquals(listOf("software", "engineering", "ai", "ml"), tree.pathTo("ml").map { it.id })
        assertEquals(3, tree.depth("ml"))
        assertEquals(0, tree.depth("maths"))
        assertTrue(tree.pathTo("nope").isEmpty())
        assertEquals("software", tree.domainOf("ml")?.id)
    }

    @Test
    fun childrenKeepInputOrder() {
        assertEquals(listOf("linear", "factor", "quadratic"), tree.children("algebra").map { it.id })
        assertTrue(tree.isLeaf("linear"))
        assertFalse(tree.isLeaf("algebra"))
    }

    @Test
    fun leafCountsAndHeight() {
        assertEquals(1, tree.leafCount("linear"))
        assertEquals(3, tree.leafCount("algebra"))
        assertEquals(3, tree.height("software"))
        assertEquals(0, tree.height("linear"))
    }

    @Test
    fun orphansBecomeDomainsAndCyclesAreDropped() {
        val t = SkillTree(
            listOf(
                SkillNode("a", "ghost", "A", 0f),
                SkillNode("b", "a", "B", 0f),
                SkillNode("x", "y", "X", 0f),
                SkillNode("y", "x", "Y", 0f),
                SkillNode("a", null, "Duplicate", 0f),
            ),
        )
        assertEquals(listOf("a"), t.domains.map { it.id })
        assertEquals(listOf("a", "b"), t.nodes.map { it.id })
        assertEquals("A", t["a"]?.title)
        assertNull(t["x"])
    }

    @Test
    fun searchIgnoresCaseAndAccents() {
        val t = SkillTree(listOf(SkillNode("e", null, "Équations", 0f), SkillNode("g", null, "Les équilibres", 0f)))
        assertEquals(listOf("e", "g"), t.search("equ").map { it.id })
        assertEquals(listOf("e"), t.search("ÉQUA").map { it.id })
        assertTrue(t.search("  ").isEmpty())
    }

    @Test
    fun searchPutsPrefixMatchesFirstAndHonoursLimit() {
        assertEquals("agents", tree.search("ag").first().id)
        assertEquals(2, tree.search("a", limit = 2).size)
    }

    @Test
    fun listViewHasTheSameNodesAsTheTree() {
        for (t in listOf(tree, SampleTrees.generate(200))) {
            val items = t.listItems()
            assertEquals(t.nodes.map { it.id }, items.map { it.node.id })
            assertEquals(t.size, items.size)
            items.forEach {
                assertEquals(t.depth(it.node.id), it.depth)
                assertEquals(!t.isLeaf(it.node.id), it.hasChildren)
            }
            // A parent is always listed before its children.
            val pos = items.withIndex().associate { it.value.node.id to it.index }
            items.forEach { i -> i.node.parentId?.let { assertTrue(pos.getValue(it) < pos.getValue(i.node.id)) } }
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun masteryOutOfRangeIsRejected() {
        SkillNode("a", null, "A", 1.5f)
    }

    @Test
    fun masteryPercentRounds() {
        assertEquals(56, SkillNode("a", null, "A", 0.555f).masteryPercent)
        assertTrue(SkillNode("a", null, "A", 0f, decay = 0.1f).overdue)
    }
}
