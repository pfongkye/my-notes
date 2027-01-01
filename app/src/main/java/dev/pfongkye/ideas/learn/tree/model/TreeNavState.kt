package dev.pfongkye.ideas.learn.tree.model

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver

enum class TreeView { MAP, WHEEL, LIST }

/**
 * Navigation state of the tree screens: which view is shown and which node the wheel is centred on.
 * Immutable. All moves return a new state, so it is easy to test and to save (see [Saver]).
 */
data class TreeNavState(
    val view: TreeView = TreeView.MAP,
    val centerId: String? = null,
    /** Node to highlight, set by "jump to skill". */
    val selectedId: String? = null,
) {
    /** Drops ids that are not in [tree] and makes sure the wheel has a centre. Use after a restore. */
    fun normalized(tree: SkillTree): TreeNavState {
        val center = centerId?.takeIf { it in tree && !tree.isLeaf(it) } ?: centerId?.let { tree.parent(it)?.id }
        val sel = selectedId?.takeIf { it in tree }
        val c = center ?: if (view == TreeView.WHEEL) tree.domains.firstOrNull()?.id else null
        return copy(centerId = c, selectedId = sel, view = if (view == TreeView.WHEEL && c == null) TreeView.MAP else view)
    }

    fun withView(v: TreeView, tree: SkillTree): TreeNavState = copy(view = v).normalized(tree)

    /** Centre the wheel on [id]. A leaf is centred on its parent and selected. */
    fun recentre(id: String, tree: SkillTree): TreeNavState {
        if (id !in tree) return this
        return if (tree.isLeaf(id)) {
            val p = tree.parent(id)?.id ?: return this
            TreeNavState(TreeView.WHEEL, p, id)
        } else {
            TreeNavState(TreeView.WHEEL, id, null)
        }
    }

    /** Target of "jump to skill": the wheel that shows [id] in its first ring, with [id] selected. */
    fun jumpTo(id: String, tree: SkillTree): TreeNavState {
        val node = tree[id] ?: return this
        val center = tree.parent(node.id)?.id ?: node.id
        return TreeNavState(TreeView.WHEEL, center, node.id)
    }

    /** True when back in the wheel still has something to do. */
    fun canGoBack(): Boolean = view == TreeView.WHEEL

    /** Goes up one level. At a domain the wheel closes and the map shows again. */
    fun back(tree: SkillTree): TreeNavState {
        if (view != TreeView.WHEEL) return this
        val up = centerId?.let { tree.parent(it) }
        return if (up != null) TreeNavState(TreeView.WHEEL, up.id, centerId) else TreeNavState(TreeView.MAP, null, centerId)
    }

    companion object {
        val Saver: Saver<TreeNavState, Any> = listSaver(
            save = { listOf(it.view.name, it.centerId.orEmpty(), it.selectedId.orEmpty()) },
            restore = {
                TreeNavState(
                    view = TreeView.entries.firstOrNull { e -> e.name == it[0] } ?: TreeView.MAP,
                    centerId = (it[1] as String).ifEmpty { null },
                    selectedId = (it[2] as String).ifEmpty { null },
                )
            },
        )
    }
}

/** Reduced motion: every animation duration becomes 0 (instant). */
data class TreeMotion(val reduced: Boolean) {
    fun millis(base: Int): Int = if (reduced) 0 else base
    val parallax: Boolean get() = !reduced
}

/** Flat list with the same nodes as the tree, for the accessible list view. */
data class TreeListItem(val node: SkillNode, val depth: Int, val hasChildren: Boolean)

fun SkillTree.listItems(): List<TreeListItem> = nodes.map { TreeListItem(it, depth(it.id), !isLeaf(it.id)) }
