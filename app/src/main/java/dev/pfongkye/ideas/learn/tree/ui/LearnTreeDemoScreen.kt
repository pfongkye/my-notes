package dev.pfongkye.ideas.learn.tree.ui

import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.learn.tree.model.SampleTrees
import dev.pfongkye.ideas.learn.tree.model.SkillTree
import dev.pfongkye.ideas.learn.tree.model.TreeMotion
import dev.pfongkye.ideas.learn.tree.model.TreeNavState
import dev.pfongkye.ideas.learn.tree.model.TreeView

/** True when the system animation scale is 0 (Settings > Accessibility > Remove animations). Default for the reduced-motion flag (R37.2). */
@Composable
fun rememberSystemReducedMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
}

/**
 * Host of the three views (map, wheel, list) with the view toggle, search and "jump to skill" and the breadcrumb.
 * Preview only: it is not wired into the app navigation. It takes an in-memory [tree] and reports taps on leaves with [onOpenSkill].
 */
@Composable
fun LearnTreeDemoScreen(
    modifier: Modifier = Modifier,
    tree: SkillTree = remember { SampleTrees.generate() },
    onOpenSkill: (String) -> Unit = {},
    reducedMotion: Boolean = rememberSystemReducedMotion(),
    initialNav: TreeNavState = TreeNavState(),
) {
    val motion = TreeMotion(reducedMotion)
    var stored by rememberSaveable(stateSaver = TreeNavState.Saver) { mutableStateOf(initialNav) }
    val nav = stored.normalized(tree)
    fun set(n: TreeNavState) { stored = n.normalized(tree) }
    val camera = rememberMapCameraState()
    var query by rememberSaveable { mutableStateOf("") }
    var flyRequest by remember { mutableStateOf<String?>(null) }

    BackHandler(enabled = nav.canGoBack()) { set(nav.back(tree)) }

    Column(modifier.fillMaxSize()) {
        Text(
            stringResource(R.string.learn_tree_title),
            Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
            style = MaterialTheme.typography.titleLarge,
        )
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((view, label) in listOf(
                TreeView.MAP to R.string.learn_tree_view_map,
                TreeView.WHEEL to R.string.learn_tree_view_wheel,
                TreeView.LIST to R.string.learn_tree_view_list,
            )) {
                FilterChip(selected = nav.view == view, onClick = { set(nav.withView(view, tree)) }, label = { Text(stringResource(label)) })
            }
        }
        SearchBox(
            tree = tree,
            query = query,
            onQuery = { query = it },
            onPick = { id ->
                query = ""
                if (nav.view == TreeView.MAP) flyRequest = id
                else if (nav.view == TreeView.LIST) set(nav.copy(selectedId = id))
                else set(nav.jumpTo(id, tree))
            },
        )
        if (nav.view == TreeView.WHEEL) Breadcrumb(tree, nav, onHome = { set(TreeNavState(TreeView.MAP)) }, onPick = { set(nav.recentre(it, tree)) })
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (nav.view) {
                TreeView.MAP -> DomainMapView(
                    tree = tree,
                    cameraState = camera,
                    selectedId = nav.selectedId,
                    onOpenNode = { id ->
                        flyRequest = null
                        set(if (tree.depth(id) == 0) nav.recentre(id, tree) else nav.jumpTo(id, tree))
                    },
                    onOpenList = { set(nav.withView(TreeView.LIST, tree)) },
                    motion = motion,
                    modifier = Modifier.fillMaxSize(),
                    flyRequest = flyRequest,
                )
                TreeView.WHEEL -> WheelView(
                    tree = tree,
                    centerId = nav.centerId!!,
                    selectedId = nav.selectedId,
                    onRecentre = { set(nav.recentre(it, tree)) },
                    onOpenSkill = onOpenSkill,
                    onUp = { set(nav.back(tree)) },
                    motion = motion,
                    modifier = Modifier.fillMaxSize().padding(8.dp),
                )
                TreeView.LIST -> TreeListView(
                    tree = tree,
                    selectedId = nav.selectedId,
                    onOpenSkill = onOpenSkill,
                    onShowWheel = { set(nav.recentre(it, tree)) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun Breadcrumb(tree: SkillTree, nav: TreeNavState, onHome: () -> Unit, onPick: (String) -> Unit) {
    val path = nav.centerId?.let { tree.pathTo(it) }.orEmpty()
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp)) {
        TextButton(onClick = onHome) { Text(stringResource(R.string.learn_tree_breadcrumb_home)) }
        for ((i, n) in path.withIndex()) {
            Text("\u203a", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyLarge)
            TextButton(onClick = { onPick(n.id) }, enabled = i < path.lastIndex) { Text(n.title) }
        }
    }
}

@Composable
private fun SearchBox(tree: SkillTree, query: String, onQuery: (String) -> Unit, onPick: (String) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = onQuery,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text(stringResource(R.string.learn_tree_search_hint)) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    val clear = stringResource(R.string.learn_tree_search_clear)
                    TextButton(onClick = { onQuery("") }, modifier = Modifier.semantics { contentDescription = clear }) { Text("\u2715") }
                }
            },
        )
        if (query.isNotBlank()) {
            val hits = remember(tree, query) { tree.search(query) }
            if (hits.isEmpty()) {
                Text(stringResource(R.string.learn_tree_search_none), Modifier.padding(8.dp), style = MaterialTheme.typography.bodyMedium)
            }
            for (h in hits) {
                val path = remember(tree, h.id) { tree.pathTo(h.id).joinToString(" \u203a ") { it.title } }
                Text(
                    path,
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onPick(h.id) }.padding(8.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}
