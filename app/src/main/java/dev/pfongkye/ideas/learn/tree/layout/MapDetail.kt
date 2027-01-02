package dev.pfongkye.ideas.learn.tree.layout

/** Camera zoom from which depth 2 (grandchildren of a domain) is shown. Zoomed out (below it) the map shows domains (depth 0) and first-level skills (depth 1). */
const val LOD_ZOOM_DEPTH_2 = 1.6f
/** Camera zoom from which depth 3 is shown. */
const val LOD_ZOOM_DEPTH_3 = 2.6f
/** Camera zoom from which every deeper level is shown. */
const val LOD_ZOOM_ALL = 4f

/** Deepest tree depth that the map draws at camera [zoom]: 1 when zoomed out, then 2, 3 and [Int.MAX_VALUE] (all). */
fun visibleDepth(zoom: Float): Int = when {
    zoom >= LOD_ZOOM_ALL -> Int.MAX_VALUE
    zoom >= LOD_ZOOM_DEPTH_3 -> 3
    zoom >= LOD_ZOOM_DEPTH_2 -> 2
    else -> 1
}

/** Label priority classes, highest first. Within one class bigger orbs win. */
const val LABEL_SELECTED = 3
const val LABEL_DOMAIN = 2
const val LABEL_OTHER = 1

/**
 * Greedy label collision avoidance. Fill it with [add] (any order), call [resolve], then read [isAccepted].
 * Labels are taken by priority (selected, then domains, then larger orbs) and a label is dropped when its box overlaps one already taken.
 * Arrays are reused between frames, so a frame allocates nothing.
 */
class LabelPlacer(capacity: Int) {
    private val left = FloatArray(capacity)
    private val top = FloatArray(capacity)
    private val right = FloatArray(capacity)
    private val bottom = FloatArray(capacity)
    private val priority = FloatArray(capacity)
    private val id = IntArray(capacity)
    private val order = IntArray(capacity)
    private val accepted = BooleanArray(capacity)
    private val acceptedList = IntArray(capacity)
    private var acceptedCount = 0
    var size = 0
        private set

    fun reset() { size = 0; acceptedCount = 0 }

    /** Adds a candidate label for node [nodeIndex]: its box, priority [cls] and the orb radius [weight] in px. */
    fun add(nodeIndex: Int, cls: Int, weight: Float, l: Float, t: Float, r: Float, b: Float) {
        val k = size++
        id[k] = nodeIndex; priority[k] = cls * PRIORITY_STEP + weight.coerceIn(0f, PRIORITY_STEP - 1f)
        left[k] = l; top[k] = t; right[k] = r; bottom[k] = b
    }

    fun resolve(padding: Float = 2f) {
        for (k in 0 until size) {
            // Insertion sort by priority, highest first. Candidates are few, so this stays cheap.
            var j = k - 1
            while (j >= 0 && priority[order[j]] < priority[k]) { order[j + 1] = order[j]; j-- }
            order[j + 1] = k
            accepted[k] = false
        }
        acceptedCount = 0
        for (n in 0 until size) {
            val k = order[n]
            var free = true
            for (m in 0 until acceptedCount) {
                val a = acceptedList[m]
                if (left[k] < right[a] + padding && right[k] + padding > left[a] && top[k] < bottom[a] + padding && bottom[k] + padding > top[a]) { free = false; break }
            }
            if (free) { accepted[k] = true; acceptedList[acceptedCount++] = k }
        }
    }

    /** Node index of candidate [k] (0 until [size]). */
    fun nodeAt(k: Int): Int = id[k]
    fun isAccepted(k: Int): Boolean = accepted[k]
    fun leftAt(k: Int) = left[k]
    fun bottomAt(k: Int) = bottom[k]

    companion object {
        private const val PRIORITY_STEP = 100_000f
    }
}
