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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.learn.tree.model.SampleTrees
import dev.pfongkye.ideas.learn.tree.model.SkillTree
import dev.pfongkye.ideas.learn.tree.model.TreeFilter
import dev.pfongkye.ideas.learn.tree.model.TreeFilterIndex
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
    initialFilter: TreeFilter = TreeFilter(),
    initialFiltersOpen: Boolean = false,
) {
    val motion = TreeMotion(reducedMotion)
    var stored by rememberSaveable(stateSaver = TreeNavState.Saver) { mutableStateOf(initialNav) }
    var storedFilter by rememberSaveable(stateSaver = TreeFilter.Saver) { mutableStateOf(initialFilter) }
    var filtersOpen by rememberSaveable { mutableStateOf(initialFiltersOpen) }
    // One filter for the three views. With "hide non-matching" the views get a reduced tree, otherwise the whole tree and the index to dim with.
    val filter = remember(storedFilter, tree) { storedFilter.sanitized(tree) }
    val fullIndex = remember(tree, filter) { TreeFilterIndex(tree, filter) }
    val shown = remember(fullIndex) { fullIndex.displayTree() }
    val index = remember(shown, fullIndex) { if (shown === tree) fullIndex else TreeFilterIndex(shown, filter) }
    // The stored navigation is kept as is, so clearing the filter brings back the wheel that a hiding filter removed.
    val nav = stored.normalized(shown)
    fun set(n: TreeNavState) { stored = n.normalized(shown) }
    val camera = rememberMapCameraState()
    var query by rememberSaveable { mutableStateOf("") }
    var flyRequest by remember { mutableStateOf<String?>(null) }

    BackHandler(enabled = nav.canGoBack()) { set(nav.back(shown)) }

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
                FilterChip(selected = nav.view == view, onClick = { set(nav.withView(view, shown)) }, label = { Text(stringResource(label)) })
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = filtersOpen || filter.isActive, onClick = { filtersOpen = !filtersOpen }, label = { Text(stringResource(R.string.learn_tree_filters)) })
            if (filter.isActive) FilterSummary(fullIndex, onClear = { storedFilter = TreeFilter() })
        }
        if (filtersOpen) TreeFilterPanel(tree, filter, fullIndex, onFilter = { storedFilter = it })
        SearchBox(
            tree = shown,
            query = query,
            onQuery = { query = it },
            onPick = { id ->
                query = ""
                if (nav.view == TreeView.MAP) flyRequest = id
                else if (nav.view == TreeView.LIST) set(nav.copy(selectedId = id))
                else set(nav.jumpTo(id, shown))
            },
        )
        if (nav.view == TreeView.WHEEL) Breadcrumb(shown, nav, onHome = { set(TreeNavState(TreeView.MAP)) }, onPick = { set(nav.recentre(it, shown)) })
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (nav.view) {
                TreeView.MAP -> DomainMapView(
                    tree = shown,
                    filterIndex = index,
                    onIsolateDomain = { storedFilter = filter.isolate(it) },
                    cameraState = camera,
                    selectedId = nav.selectedId,
                    onOpenNode = { id ->
                        flyRequest = null
                        set(if (shown.depth(id) == 0) nav.recentre(id, shown) else nav.jumpTo(id, shown))
                    },
                    onOpenList = { set(nav.withView(TreeView.LIST, shown)) },
                    motion = motion,
                    modifier = Modifier.fillMaxSize(),
                    flyRequest = flyRequest,
                )
                TreeView.WHEEL -> WheelView(
                    tree = shown,
                    filterIndex = index,
                    onIsolateDomain = { storedFilter = filter.isolate(it) },
                    centerId = nav.centerId!!,
                    selectedId = nav.selectedId,
                    onRecentre = { set(nav.recentre(it, shown)) },
                    onOpenSkill = onOpenSkill,
                    onUp = { set(nav.back(shown)) },
                    motion = motion,
                    modifier = Modifier.fillMaxSize().padding(8.dp),
                )
                TreeView.LIST -> TreeListView(
                    tree = shown,
                    filterIndex = index,
                    selectedId = nav.selectedId,
                    onOpenSkill = onOpenSkill,
                    onShowWheel = { set(nav.recentre(it, shown)) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (shown.size == 0 && filter.isActive) {
                Text(stringResource(R.string.learn_tree_filter_none), Modifier.align(Alignment.Center).padding(16.dp), style = MaterialTheme.typography.bodyLarge)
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
