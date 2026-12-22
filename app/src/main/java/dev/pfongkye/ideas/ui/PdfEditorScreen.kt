package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.pfongkye.ideas.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfEditorScreen(documentId: String, onClose: () -> Unit) {
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(documentId) },
            navigationIcon = { TextButton(onClick = onClose) { Text(stringResource(R.string.action_back)) } },
        )
    }) { padding -> Text("", Modifier.padding(padding)) }
}
