package dev.pfongkye.ideas.learn.tree

import androidx.compose.runtime.saveable.SaverScope
import dev.pfongkye.ideas.learn.tree.layout.SunburstLayout
import dev.pfongkye.ideas.learn.tree.model.SampleTrees
import dev.pfongkye.ideas.learn.tree.model.TreeMotion
import dev.pfongkye.ideas.learn.tree.model.TreeNavState
import dev.pfongkye.ideas.learn.tree.model.TreeView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TreeNavStateTest {
    private val tree = SampleTrees.small()

    @Test
    fun tappingADomainOrbOpensItsWheel() {
        val s = TreeNavState().recentre("software", tree)
        assertEquals(TreeView.WHEEL, s.view)
        assertEquals("software", s.centerId)
    }

    @Test
    fun recentreOnASectorThenBackGoesUpOneLevelAtATime() {
        var s = TreeNavState().recentre("software", tree).recentre("engineering", tree).recentre("ai", tree)
        assertEquals("ai", s.centerId)
        s = s.back(tree)
        assertEquals("engineering", s.centerId)
        s = s.back(tree)
        assertEquals("software", s.centerId)
        s = s.back(tree)
        assertEquals(TreeView.MAP, s.view)
        assertNull(s.centerId)
        assertFalse(s.canGoBack())
        assertEquals(s, s.back(tree))
    }

    @Test
    fun wheelAfterRecentreShowsTheChildrenOfThatNode() {
        val s = TreeNavState().recentre("software", tree).recentre("ai", tree)
        val l = SunburstLayout.build(tree, s.centerId!!)
        assertEquals(tree.children("ai").map { it.id }, l.sectors.filter { it.ring == 1 }.map { it.id })
    }

    @Test
    fun recentreOnALeafCentresItsParentAndSelectsIt() {
        val s = TreeNavState().recentre("ml", tree)
        assertEquals("ai", s.centerId)
        assertEquals("ml", s.selectedId)
    }

    @Test
    fun unknownIdChangesNothing() {
        val s = TreeNavState()
        assertEquals(s, s.recentre("zzz", tree))
        assertEquals(s, s.jumpTo("zzz", tree))
    }

    @Test
    fun jumpToSkillPath() {
        // Deep leaf: the wheel is centred on its parent, the leaf is selected, and the breadcrumb is the path of the parent.
        val s = TreeNavState().jumpTo("ml", tree)
        assertEquals(TreeView.WHEEL, s.view)
        assertEquals("ai", s.centerId)
        assertEquals("ml", s.selectedId)
        assertEquals(listOf("software", "engineering", "ai"), tree.pathTo(s.centerId!!).map { it.id })
        // Jumping to a domain centres on that domain.
        assertEquals("maths", TreeNavState().jumpTo("maths", tree).centerId)
        // The first ring of the target wheel contains the node.
        assertTrue(SunburstLayout.build(tree, s.centerId!!)["ml"] != null)
    }

    @Test
    fun switchingToWheelWithoutACentrePicksTheFirstDomain() {
        val s = TreeNavState().withView(TreeView.WHEEL, tree)
        assertEquals(tree.domains.first().id, s.centerId)
        assertEquals(TreeView.LIST, TreeNavState().withView(TreeView.LIST, tree).view)
    }

    @Test
    fun normalizedDropsUnknownIdsAndLeafCentres() {
        val gone = TreeNavState(TreeView.WHEEL, "deleted", "deleted2").normalized(tree)
        assertEquals("maths", gone.centerId)
        assertNull(gone.selectedId)
        assertEquals("ai", TreeNavState(TreeView.WHEEL, "ml").normalized(tree).centerId)
        assertEquals(TreeView.MAP, TreeNavState(TreeView.WHEEL, null).normalized(SampleTrees.small().let { dev.pfongkye.ideas.learn.tree.model.SkillTree(emptyList()) }).view)
    }

    @Test
    fun stateSurvivesSaveAndRestore() {
        val scope = SaverScope { true }
        for (s in listOf(TreeNavState(), TreeNavState().recentre("ai", tree), TreeNavState().jumpTo("ml", tree), TreeNavState(TreeView.LIST, null, "git"))) {
            val saved = with(TreeNavState.Saver) { scope.save(s) }!!
            assertEquals(s, TreeNavState.Saver.restore(saved))
        }
    }

    @Test
    fun restoreWithUnknownViewFallsBackToMap() {
        assertEquals(TreeView.MAP, TreeNavState.Saver.restore(listOf("BOGUS", "", ""))?.view)
    }

    @Test
    fun reducedMotionDisablesAnimations() {
        val reduced = TreeMotion(reduced = true)
        assertEquals(0, reduced.millis(700))
        assertEquals(0, reduced.millis(350))
        assertFalse(reduced.parallax)
        val normal = TreeMotion(reduced = false)
        assertEquals(700, normal.millis(700))
        assertTrue(normal.parallax)
    }
}
