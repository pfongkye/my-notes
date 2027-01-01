package dev.pfongkye.ideas.learn.tree.model

import java.text.Normalizer

/**
 * Immutable tree built from a flat node list. Input order is kept among siblings. Nodes whose parent is
 * unknown are treated as domains, nodes unreachable from a domain (cycles) are dropped. Duplicate ids keep the first node.
 */
class SkillTree(input: List<SkillNode>) {
    private val byId: Map<String, SkillNode>
    private val childrenOf: Map<String?, List<SkillNode>>

    /** All nodes in depth-first order (domains first, each followed by its subtree). */
    val nodes: List<SkillNode>
    val domains: List<SkillNode>
    private val depths: Map<String, Int>
    private val leafCounts: Map<String, Int>

    init {
        val unique = LinkedHashMap<String, SkillNode>()
        for (n in input) unique.putIfAbsent(n.id, n)
        val grouped = LinkedHashMap<String?, MutableList<SkillNode>>()
        for (n in unique.values) {
            val key = if (n.parentId != null && n.parentId in unique && n.parentId != n.id) n.parentId else null
            grouped.getOrPut(key) { mutableListOf() }.add(n)
        }
        childrenOf = grouped
        val order = ArrayList<SkillNode>(unique.size)
        val depth = HashMap<String, Int>()
        val stack = ArrayDeque<Pair<SkillNode, Int>>()
        (grouped[null] ?: emptyList()).asReversed().forEach { stack.addLast(it to 0) }
        while (stack.isNotEmpty()) {
            val (n, d) = stack.removeLast()
            order += n
            depth[n.id] = d
            (grouped[n.id] ?: emptyList()).asReversed().forEach { stack.addLast(it to d + 1) }
        }
        nodes = order
        byId = order.associateBy { it.id }
        depths = depth
        domains = grouped[null] ?: emptyList()
        val leaves = HashMap<String, Int>()
        for (n in order.asReversed()) {
            val kids = grouped[n.id].orEmpty()
            leaves[n.id] = if (kids.isEmpty()) 1 else kids.sumOf { leaves.getValue(it.id) }
        }
        leafCounts = leaves
    }

    val size: Int get() = nodes.size

    operator fun get(id: String): SkillNode? = byId[id]
    operator fun contains(id: String): Boolean = id in byId

    fun children(id: String): List<SkillNode> = childrenOf[id].orEmpty()
    fun isLeaf(id: String): Boolean = childrenOf[id].isNullOrEmpty()
    fun parent(id: String): SkillNode? = byId[id]?.parentId?.let { byId[it] }

    /** 0 for a domain. */
    fun depth(id: String): Int = depths[id] ?: 0

    /** Number of leaves below [id] (1 for a leaf). Used as the angular weight of a sector. */
    fun leafCount(id: String): Int = leafCounts[id] ?: 1

    /** Ancestors from the domain down to [id], [id] included. Empty when [id] is unknown. */
    fun pathTo(id: String): List<SkillNode> {
        var cur = byId[id] ?: return emptyList()
        val out = ArrayList<SkillNode>()
        while (true) {
            out += cur
            cur = parent(cur.id) ?: break
        }
        out.reverse()
        return out
    }

    /** Height of the subtree below [id] in levels (0 for a leaf). */
    fun height(id: String): Int = children(id).maxOfOrNull { 1 + height(it.id) } ?: 0

    /** The domain that contains [id]. */
    fun domainOf(id: String): SkillNode? = pathTo(id).firstOrNull()

    /** Nodes whose title contains [query], ignoring case and accents. Titles that start with the query come first. */
    fun search(query: String, limit: Int = 8): List<SkillNode> {
        val q = fold(query.trim())
        if (q.isEmpty()) return emptyList()
        val hits = nodes.filter { q in fold(it.title) }
        return (hits.filter { fold(it.title).startsWith(q) } + hits.filterNot { fold(it.title).startsWith(q) }).take(limit)
    }

    private fun fold(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()
}
