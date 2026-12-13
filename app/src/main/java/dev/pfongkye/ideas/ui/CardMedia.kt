package dev.pfongkye.ideas.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.pfongkye.ideas.R
import java.io.File

/**
 * Mermaid code of diagrams found in the images (R3.4). It is shown as selectable text with a Copy
 * button, not rendered, so the app needs no rendering library.
 */
@Composable
internal fun DiagramSection(diagrams: List<String>) {
    if (diagrams.isEmpty()) return
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.card_diagram_title), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.card_diagram_note), style = MaterialTheme.typography.bodySmall)
        diagrams.forEach { code ->
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small) {
                SelectionContainer {
                    Text(
                        code,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(12.dp),
                    )
                }
            }
            OutlinedButton(onClick = {
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                clipboard.setPrimaryClip(ClipData.newPlainText("mermaid", code))
                Toast.makeText(context, R.string.card_diagram_copied, Toast.LENGTH_SHORT).show()
            }) { Text(stringResource(R.string.action_copy)) }
        }
    }
}

/** Thumbnails of the source images. Tapping one opens it larger. */
@Composable
internal fun SourceImages(source: CardSource?, onEditDrawing: (mediaId: String) -> Unit = {}) {
    if (source == null || (source.images.isEmpty() && source.pdfCount == 0)) return
    var enlarged by rememberSaveable { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.card_images_title), style = MaterialTheme.typography.titleSmall)
        if (source.pdfCount > 0) {
            Text(
                pluralStringResource(R.plurals.card_pdf_count, source.pdfCount, source.pdfCount),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            source.images.forEach { file ->
                val bitmap = rememberBitmap(file.path, 320) { file.inputStream() }
                Column {
                    Box(modifier = Modifier.size(96.dp).clickable { enlarged = file.path }) {
                        if (bitmap != null) {
                            Image(
                                bitmap = bitmap.asImageBitmap(),
                                contentDescription = stringResource(R.string.card_image_description),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    source.drawings[file.path]?.let { mediaId ->
                        TextButton(onClick = { onEditDrawing(mediaId) }) { Text(stringResource(R.string.card_edit_drawing)) }
                    }
                }
            }
        }
    }
    enlarged?.let { path ->
        Dialog(onDismissRequest = { enlarged = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            val bitmap = rememberBitmap(path, 2048) { File(path).inputStream() }
            Box(modifier = Modifier.fillMaxSize().clickable { enlarged = null }) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = stringResource(R.string.card_image_description),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}
