package dev.pfongkye.ideas.learn.tree

import androidx.compose.runtime.saveable.SaverScope
import dev.pfongkye.ideas.learn.tree.model.SampleTrees
import dev.pfongkye.ideas.learn.tree.model.SkillNode
import dev.pfongkye.ideas.learn.tree.model.SkillState
import dev.pfongkye.ideas.learn.tree.model.SkillTree
import dev.pfongkye.ideas.learn.tree.model.TreeFilter
import dev.pfongkye.ideas.learn.tree.model.TreeFilterIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TreeFilterTest {
    private val tree = SampleTrees.small()

    private fun ids(f: TreeFilter): Set<String> {
        val idx = TreeFilterIndex(tree, f)
        return tree.nodes.filter { idx.isMatch(it.id) }.map { it.id }.toSet()
    }

    @Test
    fun emptyFilterMatchesEverythingAndIsNotActive() {
        val f = TreeFilter()
        assertFalse(f.isActive)
        val idx = TreeFilterIndex(tree, f)
        assertEquals(tree.size, idx.matchCount)
        assertEquals(tree.size, idx.total)
        assertSame(tree, idx.displayTree())
    }

    @Test
    fun domainFilterIsMultiSelect() {
        val one = ids(TreeFilter(domains = setOf("maths")))
        assertTrue("maths" in one && "pythagoras" in one && "history" !in one && "kotlin" !in one)
        val two = ids(TreeFilter(domains = setOf("maths", "french")))
        assertEquals(tree.nodes.filter { tree.domainOf(it.id)!!.id in setOf("maths", "french") }.map { it.id }.toSet(), two)
    }

    @Test
    fun stateFiltersFollowTheNodeFields() {
        assertEquals(tree.nodes.filter { it.dueCount > 0 }.map { it.id }.toSet(), ids(TreeFilter(states = setOf(SkillState.DUE))))
        assertEquals(tree.nodes.filter { it.decay > 0f }.map { it.id }.toSet(), ids(TreeFilter(states = setOf(SkillState.OVERDUE))))
        assertEquals(setOf("quadratic", "medieval", "agents"), ids(TreeFilter(states = setOf(SkillState.LOCKED))))
        assertEquals(setOf("linear", "git"), ids(TreeFilter(states = setOf(SkillState.MASTERED))))
        val progress = ids(TreeFilter(states = setOf(SkillState.IN_PROGRESS)))
        assertTrue("algebra" in progress && "thales" in progress)
        assertTrue("linear" !in progress && "quadratic" !in progress && "agents" !in progress)
    }

    @Test
    fun severalStatesAreAnOr() {
        assertEquals(
            ids(TreeFilter(states = setOf(SkillState.LOCKED))) + ids(TreeFilter(states = setOf(SkillState.MASTERED))),
            ids(TreeFilter(states = setOf(SkillState.LOCKED, SkillState.MASTERED))),
        )
    }

    @Test
    fun masteryRangeIsInclusiveInPercent() {
        assertEquals(setOf("linear", "git"), ids(TreeFilter(masteryMin = 90)))
        assertEquals(setOf("quadratic", "medieval", "agents"), ids(TreeFilter(masteryMax = 0)))
        assertEquals(setOf("algebra", "kotlin"), ids(TreeFilter(masteryMin = 70, masteryMax = 70)))
        assertTrue(TreeFilter(masteryMin = 10).masteryActive)
    }

    @Test
    fun kindsCombineWithAnd() {
        val f = TreeFilter(domains = setOf("maths"), states = setOf(SkillState.DUE), masteryMin = 30, masteryMax = 60)
        val expected = tree.nodes.filter { tree.domainOf(it.id)!!.id == "maths" && it.dueCount > 0 && it.masteryPercent in 30..60 }.map { it.id }.toSet()
        assertEquals(expected, ids(f))
        assertTrue(expected.isNotEmpty() && "pythagoras" !in expected)
    }

    @Test
    fun hidingKeepsMatchesAndTheirAncestorsOnly() {
        val f = TreeFilter(states = setOf(SkillState.MASTERED), hideNonMatching = true)
        val idx = TreeFilterIndex(tree, f)
        val shown = idx.displayTree().nodes.map { it.id }.toSet()
        assertEquals(setOf("maths", "algebra", "linear", "software", "engineering", "git"), shown)
        assertEquals(2, idx.matchCount)
        assertEquals(tree.size, idx.total)
        // Kept ancestors do not match but stay in the tree.
        assertFalse(idx.isMatch("maths"))
    }

    @Test
    fun hideSwitchWithoutAFilterChangesNothing() {
        val f = TreeFilter(hideNonMatching = true)
        assertFalse(f.hides)
        assertSame(tree, TreeFilterIndex(tree, f).displayTree())
    }

    @Test
    fun dimmingKeepsTheWholeTree() {
        val idx = TreeFilterIndex(tree, TreeFilter(domains = setOf("history")))
        assertSame(tree, idx.displayTree())
        assertEquals(4, idx.matchCount)
    }

    @Test
    fun isolateKeepsOneDomainAndHides() {
        val f = TreeFilter(states = setOf(SkillState.DUE)).isolate("software")
        assertEquals(setOf("software"), f.domains)
        assertTrue(f.hides)
        assertEquals(setOf(SkillState.DUE), f.states)
        val shown = TreeFilterIndex(tree, f).displayTree()
        assertEquals(setOf("software"), shown.domains.map { it.id }.toSet())
    }

    @Test
    fun noMatchGivesAnEmptyDisplayTree() {
        val f = TreeFilter(domains = setOf("history"), states = setOf(SkillState.MASTERED), hideNonMatching = true)
        val idx = TreeFilterIndex(tree, f)
        assertEquals(0, idx.matchCount)
        assertEquals(0, idx.displayTree().size)
    }

    @Test
    fun togglesAndClampsWork() {
        var f = TreeFilter().toggleDomain("maths").toggleDomain("history").toggleDomain("maths")
        assertEquals(setOf("history"), f.domains)
        f = f.toggleState(SkillState.DUE).toggleState(SkillState.DUE)
        assertTrue(f.states.isEmpty())
        val g = TreeFilter().withMastery(80, 20)
        assertEquals(80, g.masteryMin)
        assertEquals(80, g.masteryMax)
        assertEquals(TreeFilter(), TreeFilter(domains = setOf("x")).let { TreeFilter() })
    }

    @Test
    fun sanitizedDropsUnknownAndNonDomainIds() {
        val f = TreeFilter(domains = setOf("maths", "nope", "algebra")).sanitized(tree)
        assertEquals(setOf("maths"), f.domains)
    }

    @Test
    fun nodeStatesAtTheBoundaries() {
        fun node(m: Float, locked: Boolean = false) = SkillNode("a", null, "A", m, locked = locked)
        assertTrue(SkillState.MASTERED.matches(node(0.9f)))
        assertFalse(SkillState.IN_PROGRESS.matches(node(0.9f)))
        assertTrue(SkillState.IN_PROGRESS.matches(node(0.89f)))
        assertFalse(SkillState.IN_PROGRESS.matches(node(0f)))
        assertFalse(SkillState.IN_PROGRESS.matches(node(0.5f, locked = true)))
    }

    @Test
    fun saverRoundTrips() {
        val f = TreeFilter(setOf("maths", "french"), setOf(SkillState.DUE, SkillState.MASTERED), 10, 80, true)
        val saved = with(TreeFilter.Saver) { SaverScope { true }.save(f) }
        assertNotNull(saved)
        assertEquals(f, TreeFilter.Saver.restore(saved!!))
    }

    @Test
    fun largeTreeFilterIsFast() {
        val big = SampleTrees.generate(200)
        val t0 = System.nanoTime()
        repeat(50) { TreeFilterIndex(big, TreeFilter(states = setOf(SkillState.DUE), masteryMin = 10)).displayTree() }
        assertTrue((System.nanoTime() - t0) / 50 / 1e6 < 50)
        val unused: SkillTree = big
        assertEquals(200, unused.size)
    }
}
