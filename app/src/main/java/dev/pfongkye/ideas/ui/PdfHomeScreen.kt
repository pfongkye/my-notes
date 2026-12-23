package dev.pfongkye.ideas.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.pdf.PdfDocumentMeta
import java.io.File
import java.text.DateFormat
import java.util.Date

/**
 * Home of the PDF forms module: the stored PDFs, a button to open another, and the privacy note.
 * [thumbnail] gives the file of the first-page picture of a document. Deleting asks first.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfHomeScreen(
    state: PdfHomeState = PdfHomeState(),
    thumbnail: (String) -> File = { File("") },
    onPickPdf: () -> Unit = {},
    onOpen: (String) -> Unit = {},
    onDelete: (String) -> Unit = {},
    onOpenProfile: () -> Unit = {},
) {
    var toDelete by rememberSaveable { mutableStateOf<String?>(null) }
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.module_pdf_title)) }) }) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Button(onClick = onPickPdf, enabled = !state.importing, modifier = Modifier.fillMaxWidth()) {
                if (state.importing) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.pdf_importing), modifier = Modifier.padding(start = 8.dp))
                } else {
                    Text(stringResource(R.string.pdf_home_open))
                }
            }
            OutlinedButton(onClick = onOpenProfile, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.profile_title)) }
            if (state.documents.isEmpty()) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.pdf_home_empty_title), style = MaterialTheme.typography.titleLarge)
                    Text(stringResource(R.string.pdf_home_empty_body), style = MaterialTheme.typography.bodyLarge)
                }
            } else {
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.documents, key = { it.id }) { doc ->
                        PdfRow(doc, thumbnail(doc.id), onOpen = { onOpen(doc.id) }, onDelete = { toDelete = doc.id })
                    }
                }
            }
            Text(
                stringResource(R.string.pdf_privacy_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
    }
    val target = state.documents.firstOrNull { it.id == toDelete }
    if (target != null) {
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text(stringResource(R.string.pdf_delete_title)) },
            text = { Text(stringResource(R.string.pdf_delete_body, target.name)) },
            confirmButton = { TextButton(onClick = { onDelete(target.id); toDelete = null }) { Text(stringResource(R.string.action_delete)) } },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun PdfRow(doc: PdfDocumentMeta, thumb: File, onOpen: () -> Unit, onDelete: () -> Unit) {
    Card(onClick = onOpen, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val bitmap = rememberBitmap(thumb.path + thumb.lastModified(), 240) { thumb.takeIf { it.isFile }?.inputStream() }
            Box(Modifier.size(width = 48.dp, height = 64.dp), contentAlignment = Alignment.Center) {
                if (bitmap != null) {
                    Image(bitmap.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(doc.name, style = MaterialTheme.typography.titleSmall, maxLines = 2)
                Text(
                    DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(doc.updatedAt)) + " · " +
                        pluralStringResource(R.plurals.pdf_page_count, doc.pageCount, doc.pageCount),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    stringResource(if (doc.filled) R.string.pdf_state_filled else R.string.pdf_state_original),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (doc.filled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onDelete) { Text(stringResource(R.string.action_delete)) }
        }
    }
}
