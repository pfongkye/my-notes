package dev.pfongkye.ideas.learn.tree.ui

import android.content.res.Resources
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.learn.tree.model.SkillNode

/** Short state line shown in the list view: level, due cards, overdue and locked. Mastery is in [nodeDescription]. */
fun nodeStateParts(res: Resources, node: SkillNode): List<String> = buildList {
    add(res.getString(R.string.learn_tree_level, node.level))
    if (node.dueCount > 0) add(res.getQuantityString(R.plurals.learn_tree_due, node.dueCount, node.dueCount))
    if (node.overdue) add(res.getString(R.string.learn_tree_overdue))
    if (node.locked) add(res.getString(R.string.learn_tree_locked))
}

/** Full spoken description: title, mastery percent, then the state parts (R51). */
fun nodeDescription(res: Resources, node: SkillNode): String =
    (listOf(res.getString(R.string.learn_tree_node_desc, node.title, node.masteryPercent)) + nodeStateParts(res, node))
        .joinToString(". ")
