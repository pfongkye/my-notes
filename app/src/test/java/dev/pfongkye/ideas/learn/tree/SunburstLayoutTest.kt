package dev.pfongkye.ideas.learn.tree

import dev.pfongkye.ideas.learn.tree.layout.SunburstLayout
import dev.pfongkye.ideas.learn.tree.model.SampleTrees
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class SunburstLayoutTest {
    private val tree = SampleTrees.small()

    @Test
    fun firstRingAnglesSumTo360() {
        val l = SunburstLayout.build(tree, "maths")
        val ring1 = l.sectors.filter { it.ring == 1 }
        assertEquals(listOf("algebra", "geometry", "stats"), ring1.map { it.id })
        assertEquals(360f, ring1.sumOf { it.sweepDeg.toDouble() }.toFloat(), 0.01f)
        // Contiguous, starting at the top.
        assertEquals(0f, ring1.first().startDeg, 0.001f)
        ring1.zipWithNext().forEach { (a, b) -> assertEquals(a.startDeg + a.sweepDeg, b.startDeg, 0.001f) }
    }

    @Test
    fun sweepIsProportionalToLeafCount() {
        val l = SunburstLayout.build(tree, "maths")
        val algebra = l["algebra"]!!
        val stats = l["stats"]!!
        assertEquals(tree.leafCount("algebra").toFloat() / tree.leafCount("stats"), algebra.sweepDeg / stats.sweepDeg, 0.001f)
    }

    @Test
    fun childrenStayInsideTheParentRange() {
        val l = SunburstLayout.build(tree, "software")
        for (s in l.sectors.filter { it.ring > 1 }) {
            val p = l[tree[s.id]!!.parentId!!]!!
            assertTrue(s.startDeg >= p.startDeg - 0.001f)
            assertTrue(s.startDeg + s.sweepDeg <= p.startDeg + p.sweepDeg + 0.001f)
            assertEquals(p.ring + 1, s.ring)
        }
        // Children of each sector add up to its sweep.
        val ai = l["ai"]!!
        assertEquals(ai.sweepDeg, l.sectors.filter { tree[it.id]!!.parentId == "ai" }.sumOf { it.sweepDeg.toDouble() }.toFloat(), 0.01f)
    }

    @Test
    fun ringRadiiAreContiguousFromHubToEdge() {
        val l = SunburstLayout.build(tree, "software")
        assertEquals(3, l.rings)
        assertEquals(l.hubRadius, l.sectors.filter { it.ring == 1 }.first().innerR, 1e-6f)
        for (r in 1..3) {
            val s = l.sectors.first { it.ring == r }
            assertEquals(l.hubRadius + (r - 1) * l.ringWidth, s.innerR, 1e-5f)
            assertEquals(l.hubRadius + r * l.ringWidth, s.outerR, 1e-5f)
        }
        assertEquals(1f, l.sectors.maxOf { it.outerR }, 1e-5f)
    }

    @Test
    fun shallowSubtreeUsesFewerRings() {
        val l = SunburstLayout.build(tree, "french")
        assertEquals(1, l.rings)
        assertEquals(1f, l.sectors.maxOf { it.outerR }, 1e-5f)
    }

    @Test
    fun maxRingsLimitsDepth() {
        val l = SunburstLayout.build(tree, "software", maxRings = 2)
        assertEquals(2, l.rings)
        assertTrue(l.sectors.none { it.ring > 2 })
        assertNull(l["ml"])
    }

    @Test
    fun recentredWheelShowsTheChildrenOfThatNode() {
        val l = SunburstLayout.build(tree, "ai")
        assertEquals(listOf("ml", "llm", "agents"), l.sectors.filter { it.ring == 1 }.map { it.id })
        assertEquals(1, l.rings)
        assertEquals("ai", l.centerId)
    }

    @Test
    fun leafOrUnknownCentreHasNoSectors() {
        assertTrue(SunburstLayout.build(tree, "linear").sectors.isEmpty())
        assertTrue(SunburstLayout.build(tree, "zzz").sectors.isEmpty())
    }

    @Test
    fun hitTestFindsTheSectorUnderTheTapAtItsCentre() {
        val l = SunburstLayout.build(tree, "software")
        for (s in l.sectors) {
            val a = Math.toRadians((s.midDeg - 90f).toDouble())
            val x = (s.midR * cos(a)).toFloat()
            val y = (s.midR * sin(a)).toFloat()
            assertEquals(s.id, l.hitTest(x, y)?.id)
        }
    }

    @Test
    fun hitTestMissesHubAndOutside() {
        val l = SunburstLayout.build(tree, "software")
        assertNull(l.hitTest(0f, 0f))
        assertTrue(l.isHub(0.05f, 0.05f))
        assertNull(l.hitTest(1.2f, 0f))
    }

    @Test
    fun angleConvention() {
        assertEquals(0f, SunburstLayout.angleDeg(0f, -1f), 0.01f)
        assertEquals(90f, SunburstLayout.angleDeg(1f, 0f), 0.01f)
        assertEquals(180f, SunburstLayout.angleDeg(0f, 1f), 0.01f)
        assertEquals(270f, SunburstLayout.angleDeg(-1f, 0f), 0.01f)
    }

    @Test
    fun twoHundredNodeTreeLaysOutEveryWheel() {
        val big = SampleTrees.generate(200)
        assertEquals(200, big.size)
        var checked = 0
        for (n in big.nodes.filter { !big.isLeaf(it.id) }) {
            val l = SunburstLayout.build(big, n.id)
            assertNotNull(l)
            val first = l.sectors.filter { it.ring == 1 }
            assertEquals(big.children(n.id).size, first.size)
            assertEquals(360f, first.sumOf { it.sweepDeg.toDouble() }.toFloat(), 0.05f)
            assertTrue(l.rings in 1..3)
            checked++
        }
        assertTrue(checked > 20)
    }
}
