package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.modules.AppModule

/**
 * Shows the selected module and, when [showBar] is true, the bottom bar. Each module keeps its saved UI state
 * (scroll positions and the like) while another module is on screen. With no optional module enabled [tabs] is
 * empty and this adds nothing visible around [notes].
 */
@Composable
fun ModuleHost(
    tabs: List<AppModule>,
    selected: AppModule,
    showBar: Boolean,
    onSelect: (AppModule) -> Unit,
    notes: @Composable () -> Unit,
    pdf: @Composable () -> Unit,
) {
    val stateHolder = rememberSaveableStateHolder()
    Column(Modifier.fillMaxSize()) {
        // The bar draws under the system navigation bar itself, so the screens above it must not pad for it twice.
        val contentModifier = if (showBar) Modifier.consumeWindowInsets(NavigationBarDefaults.windowInsets) else Modifier
        Box(Modifier.weight(1f).then(contentModifier)) {
            stateHolder.SaveableStateProvider(selected.id) {
                when (selected) {
                    AppModule.NOTES -> notes()
                    AppModule.PDF_FORMS -> pdf()
                }
            }
        }
        if (showBar) ModuleBar(tabs, selected, onSelect)
    }
}

@Composable
fun ModuleBar(tabs: List<AppModule>, selected: AppModule, onSelect: (AppModule) -> Unit) {
    NavigationBar {
        tabs.forEach { module ->
            NavigationBarItem(
                selected = module == selected,
                onClick = { onSelect(module) },
                icon = { Icon(painterResource(module.icon), contentDescription = null) },
                label = { Text(stringResource(module.tabLabel)) },
            )
        }
    }
}

/** Placeholder of the PDF module: says what is coming and offers nothing to press. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfHomeScreen() {
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.module_pdf_title)) }) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.pdf_empty_title), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.pdf_empty_body), style = MaterialTheme.typography.bodyLarge)
        }
    }
}
