package dev.pfongkye.ideas.learn.tree.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.learn.tree.model.SkillTree
import dev.pfongkye.ideas.learn.tree.model.listItems

/**
 * Accessible list with the same nodes as the tree (R37.1), indented by depth. A leaf opens the skill, a node with children
 * shows its wheel. Rows read as one TalkBack item: title, mastery percent, level, due cards and locked state.
 */
@Composable
fun TreeListView(
    tree: SkillTree,
    selectedId: String?,
    onOpenSkill: (String) -> Unit,
    onShowWheel: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val res = LocalContext.current.resources
    val items = remember(tree) { tree.listItems() }
    val state = rememberLazyListState()
    LaunchedEffect(selectedId) {
        val i = items.indexOfFirst { it.node.id == selectedId }
        if (i >= 0) state.scrollToItem(i)
    }
    if (items.isEmpty()) {
        Text(stringResource(R.string.learn_tree_empty), modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge)
        return
    }
    val listDesc = stringResource(R.string.learn_tree_list_desc, items.size)
    LazyColumn(modifier.semantics { contentDescription = listDesc }, state = state) {
        items(items, key = { it.node.id }) { item ->
            val node = item.node
            val desc = nodeDescription(res, node)
            val selected = node.id == selectedId
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                    .clickable(role = Role.Button) { if (item.hasChildren) onShowWheel(node.id) else onOpenSkill(node.id) }
                    .semantics(mergeDescendants = true) { contentDescription = desc }
                    .padding(start = (16 + 20 * item.depth).dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(node.title, style = if (item.depth == 0) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge)
                    val parts = listOf("${node.masteryPercent}%") + nodeStateParts(res, node)
                    Text(parts.joinToString(" \u00b7 "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Box(
                    Modifier
                        .width(56.dp)
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(node.mastery)
                            .height(6.dp)
                            .background(if (node.locked) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary),
                    )
                }
            }
        }
    }
}
