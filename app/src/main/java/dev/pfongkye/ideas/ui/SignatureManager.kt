package dev.pfongkye.ideas.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.pdf.OverlayPainter
import dev.pfongkye.ideas.pdf.Signature
import dev.pfongkye.ideas.pdf.SignatureInk

/** A signature drawn small, on white, for lists. The strokes are painted by the same code as on the page. */
@Composable
fun SignatureThumb(signature: Signature, modifier: Modifier = Modifier, ink: SignatureInk = SignatureInk.BLACK) {
    val description = stringResource(R.string.pdf_signature_preview, signature.name)
    Canvas(
        modifier.aspectRatio(signature.aspect.coerceIn(1.5f, 4f)).clip(RoundedCornerShape(8.dp)).background(Color.White)
            .semantics { contentDescription = description },
    ) {
        drawIntoCanvas { canvas ->
            // Fit the drawing in the box whatever its proportions.
            val width = minOf(size.width, size.height * signature.aspect)
            OverlayPainter.drawSignature(
                canvas.nativeCanvas, signature, (size.width - width) / 2, (size.height - width / signature.aspect) / 2, width, ink.argb, 1f,
            )
        }
    }
}

/** The privacy rule, shown wherever signatures are managed. */
@Composable
fun SignaturePrivacyNote(modifier: Modifier = Modifier) {
    Text(
        stringResource(R.string.pdf_signature_privacy),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier,
    )
}

/** Choose the signature to place, or go to the manager or the pad. Shown when the Signature tool is tapped and signatures exist. */
@Composable
fun SignatureChooserDialog(
    signatures: List<Signature>,
    onChoose: (String) -> Unit,
    onNew: () -> Unit,
    onManage: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pdf_signature_chooser_title)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(signatures, key = { it.id }) { signature ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(8.dp)).clickable { onChoose(signature.id) }.padding(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SignatureThumb(signature, Modifier.width(96.dp))
                        Text(signature.name, Modifier.weight(1f), maxLines = 2, style = MaterialTheme.typography.bodyLarge)
                    }
                }
                item { SignaturePrivacyNote(Modifier.padding(top = 4.dp)) }
            }
        },
        confirmButton = { TextButton(onClick = onNew) { Text(stringResource(R.string.pdf_signature_new)) } },
        dismissButton = {
            Row {
                TextButton(onClick = onManage) { Text(stringResource(R.string.pdf_signature_manage)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
            }
        },
    )
}

/** List, rename, delete and create. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignatureManagerScreen(
    signatures: List<Signature>,
    onBack: () -> Unit,
    onNew: () -> Unit,
    onRename: (id: String, name: String) -> Unit,
    onDelete: (id: String) -> Unit,
) {
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.pdf_signature_manager_title), maxLines = 1) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(PdfIcons.Back, stringResource(R.string.action_back)) } },
                actions = { TextButton(onClick = onNew) { Text(stringResource(R.string.pdf_signature_new_short)) } },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            SignaturePrivacyNote(Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            HorizontalDivider()
            if (signatures.isEmpty()) {
                Text(
                    stringResource(R.string.pdf_signature_empty),
                    modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge,
                )
            }
            LazyColumn(Modifier.weight(1f)) {
                items(signatures, key = { it.id }) { signature ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SignatureThumb(signature, Modifier.width(88.dp))
                        Text(signature.name, Modifier.weight(1f), maxLines = 2, style = MaterialTheme.typography.bodyLarge)
                        IconButton(onClick = { renaming = signature.id }) { Icon(PdfIcons.Edit, stringResource(R.string.pdf_signature_rename)) }
                        IconButton(onClick = { deleting = signature.id }) { Icon(PdfIcons.Delete, stringResource(R.string.action_delete)) }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
    signatures.firstOrNull { it.id == renaming }?.let { target ->
        var name by rememberSaveable(target.id) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(stringResource(R.string.pdf_signature_rename_title)) },
            text = {
                OutlinedTextField(
                    name, { name = it.take(40) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.pdf_signature_name_label)) },
                )
            },
            confirmButton = {
                TextButton(onClick = { onRename(target.id, name); renaming = null }, enabled = name.isNotBlank()) { Text(stringResource(R.string.pdf_ok)) }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    signatures.firstOrNull { it.id == deleting }?.let { target ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.pdf_signature_delete_title)) },
            text = { Text(stringResource(R.string.pdf_signature_delete_message)) },
            confirmButton = { TextButton(onClick = { onDelete(target.id); deleting = null }) { Text(stringResource(R.string.action_delete)) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}
