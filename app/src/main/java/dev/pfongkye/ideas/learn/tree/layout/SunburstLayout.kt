package dev.pfongkye.ideas.learn.tree.layout

import dev.pfongkye.ideas.learn.tree.model.SkillTree
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * One sector of the wheel. Angles are in degrees, clockwise from the top (0 = 12 o'clock).
 * Radii are fractions of the wheel radius (1 = outer edge).
 */
class Sector(
    val id: String,
    /** 1 for the children of the centre node, 2 for their children and so on. */
    val ring: Int,
    val startDeg: Float,
    val sweepDeg: Float,
    val innerR: Float,
    val outerR: Float,
    val hasChildren: Boolean,
) {
    val midDeg: Float get() = startDeg + sweepDeg / 2f
    val midR: Float get() = (innerR + outerR) / 2f
}

/** Precomputed sunburst for the subtree below [centerId]. Build it once per (tree, centre) and reuse it while drawing. */
class SunburstLayout private constructor(
    val centerId: String,
    val rings: Int,
    val hubRadius: Float,
    val sectors: List<Sector>,
) {
    private val byId = sectors.associateBy { it.id }
    operator fun get(id: String): Sector? = byId[id]

    /** Ring width as a fraction of the wheel radius. */
    val ringWidth: Float get() = if (rings == 0) 0f else (1f - hubRadius) / rings

    /**
     * The sector at the point ([x], [y]), both relative to the wheel centre and divided by the wheel radius
     * (x to the right, y down). Null for the hub, the gap and outside the wheel. Parents are checked by ring,
     * so rings never overlap and the answer is unique.
     */
    fun hitTest(x: Float, y: Float): Sector? {
        val r = hypot(x, y)
        if (r < hubRadius || r > 1f) return null
        val deg = angleDeg(x, y)
        for (s in sectors) {
            if (r < s.innerR || r > s.outerR) continue
            if (inRange(deg, s.startDeg, s.sweepDeg)) return s
        }
        return null
    }

    fun isHub(x: Float, y: Float): Boolean = hypot(x, y) < hubRadius

    companion object {
        const val DefaultHub = 0.24f

        fun angleDeg(x: Float, y: Float): Float {
            val d = (atan2(x.toDouble(), -y.toDouble()) * 180.0 / PI).toFloat()
            return if (d < 0f) d + 360f else d
        }

        private fun inRange(deg: Float, start: Float, sweep: Float): Boolean {
            val rel = ((deg - start) % 360f + 360f) % 360f
            return rel <= sweep
        }

        /**
         * Builds the layout. Sweeps are proportional to the leaf count of each node, so every leaf gets the same angle
         * in the first ring and sectors of one parent never leave the parent's range. [maxRings] limits the depth drawn.
         * Rings shrink to the real height of the subtree when it is shallower than [maxRings].
         */
        fun build(tree: SkillTree, centerId: String, maxRings: Int = 3, hubRadius: Float = DefaultHub): SunburstLayout {
            require(maxRings >= 1)
            if (centerId !in tree) return SunburstLayout(centerId, 0, hubRadius, emptyList())
            val rings = minOf(maxRings, tree.height(centerId))
            if (rings == 0) return SunburstLayout(centerId, 0, hubRadius, emptyList())
            val width = (1f - hubRadius) / rings
            val out = ArrayList<Sector>()
            fun place(parent: String, ring: Int, start: Float, sweep: Float) {
                val kids = tree.children(parent)
                val total = kids.sumOf { tree.leafCount(it.id) }.toFloat()
                var a = start
                for (k in kids) {
                    val sw = sweep * tree.leafCount(k.id) / total
                    val inner = hubRadius + (ring - 1) * width
                    out += Sector(k.id, ring, a, sw, inner, inner + width, !tree.isLeaf(k.id))
                    if (ring < rings) place(k.id, ring + 1, a, sw)
                    a += sw
                }
            }
            place(centerId, 1, 0f, 360f)
            return SunburstLayout(centerId, rings, hubRadius, out)
        }
    }
}
