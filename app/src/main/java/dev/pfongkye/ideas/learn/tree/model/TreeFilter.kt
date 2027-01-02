package dev.pfongkye.ideas.learn.tree.model

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver

/** A mastery at or above this fraction counts as mastered. Below it (and above 0, not locked) a skill is in progress. */
const val MASTERED_AT = 0.9f

/** States a skill can be filtered by. A skill can match several (a locked skill can have due cards). */
enum class SkillState {
    DUE, OVERDUE, LOCKED, IN_PROGRESS, MASTERED;

    fun matches(n: SkillNode): Boolean = when (this) {
        DUE -> n.dueCount > 0
        OVERDUE -> n.overdue
        LOCKED -> n.locked
        IN_PROGRESS -> !n.locked && n.mastery > 0f && n.mastery < MASTERED_AT
        MASTERED -> n.mastery >= MASTERED_AT
    }
}

/**
 * Filter shared by the map, the wheel and the list. A node matches when it passes every kind that is set:
 * its domain is one of [domains] (when any), it has at least one of [states] (when any), and its mastery percent
 * is within [masteryMin]..[masteryMax]. With [hideNonMatching] the views remove non-matching nodes instead of dimming them.
 */
data class TreeFilter(
    val domains: Set<String> = emptySet(),
    val states: Set<SkillState> = emptySet(),
    val masteryMin: Int = 0,
    val masteryMax: Int = 100,
    val hideNonMatching: Boolean = false,
) {
    init {
        require(masteryMin in 0..100 && masteryMax in 0..100 && masteryMin <= masteryMax) { "bad mastery range $masteryMin..$masteryMax" }
    }

    val masteryActive: Boolean get() = masteryMin > 0 || masteryMax < 100
    val isActive: Boolean get() = domains.isNotEmpty() || states.isNotEmpty() || masteryActive

    /** Non-matching nodes are removed from the layout. Only meaningful while a filter is set. */
    val hides: Boolean get() = hideNonMatching && isActive

    fun toggleDomain(id: String) = copy(domains = if (id in domains) domains - id else domains + id)
    fun toggleState(s: SkillState) = copy(states = if (s in states) states - s else states + s)
    fun withMastery(min: Int, max: Int): TreeFilter {
        val lo = min.coerceIn(0, 100)
        return copy(masteryMin = lo, masteryMax = max.coerceIn(lo, 100))
    }
    fun withHide(hide: Boolean) = copy(hideNonMatching = hide)

    /** "Only this domain": keeps just [domainId] and hides the rest. Other filter kinds stay as they are. */
    fun isolate(domainId: String) = copy(domains = setOf(domainId), hideNonMatching = true)

    /** Drops domain ids that are not in [tree]. */
    fun sanitized(tree: SkillTree): TreeFilter {
        val known = domains.filterTo(LinkedHashSet()) { it in tree && tree.depth(it) == 0 }
        return if (known.size == domains.size) this else copy(domains = known)
    }

    fun matches(node: SkillNode, domainId: String): Boolean =
        (domains.isEmpty() || domainId in domains) &&
            (states.isEmpty() || states.any { it.matches(node) }) &&
            node.masteryPercent in masteryMin..masteryMax

    companion object {
        val Saver: Saver<TreeFilter, Any> = listSaver(
            save = { listOf(ArrayList(it.domains), ArrayList(it.states.map { s -> s.name }), it.masteryMin, it.masteryMax, it.hideNonMatching) },
            restore = {
                @Suppress("UNCHECKED_CAST")
                val d = it[0] as List<String>
                @Suppress("UNCHECKED_CAST")
                val s = it[1] as List<String>
                TreeFilter(
                    domains = d.toCollection(LinkedHashSet()),
                    states = s.mapNotNull { n -> SkillState.entries.firstOrNull { e -> e.name == n } }.toSet(),
                    masteryMin = it[2] as Int,
                    masteryMax = it[3] as Int,
                    hideNonMatching = it[4] as Boolean,
                )
            },
        )
    }
}

/**
 * Result of applying [filter] to [tree], computed once per (tree, filter). Arrays follow [SkillTree.nodes] order so the
 * draw loops index them without lookups. [retained] marks matches and their ancestors: hiding keeps the ancestors so the
 * tree stays connected (they are drawn dimmed). [matchCount] counts matching nodes only, not the kept ancestors.
 */
class TreeFilterIndex(val tree: SkillTree, val filter: TreeFilter) {
    val active: Boolean = filter.isActive
    val matches = BooleanArray(tree.size)
    val retained = BooleanArray(tree.size)
    var matchCount = 0
        private set
    val total: Int get() = tree.size

    private val indexOf = HashMap<String, Int>(tree.size * 2)

    init {
        val nodes = tree.nodes
        nodes.forEachIndexed { i, n -> indexOf[n.id] = i }
        if (!active) {
            matches.fill(true)
            retained.fill(true)
            matchCount = nodes.size
        } else {
            val domainOf = HashMap<String, String>(nodes.size * 2)
            for ((i, n) in nodes.withIndex()) {
                val d = n.parentId?.let { domainOf[it] }?.takeIf { tree.depth(n.id) > 0 } ?: n.id
                domainOf[n.id] = d
                if (filter.matches(n, d)) { matches[i] = true; matchCount++ }
            }
            for (i in nodes.indices.reversed()) {
                if (!matches[i] && !retained[i]) continue
                retained[i] = true
                val p = nodes[i].parentId?.let { indexOf[it] } ?: continue
                if (tree.depth(nodes[i].id) > 0) retained[p] = true
            }
        }
    }

    fun indexOf(id: String): Int = indexOf[id] ?: -1
    fun isMatch(id: String): Boolean = indexOf(id).let { it >= 0 && matches[it] }

    /** Nodes the views should lay out: the whole tree, or with [TreeFilter.hides] the matches and their ancestors. */
    fun displayTree(): SkillTree =
        if (!filter.hides) tree else SkillTree(tree.nodes.filterIndexed { i, _ -> retained[i] })
}
