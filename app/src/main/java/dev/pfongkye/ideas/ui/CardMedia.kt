package dev.pfongkye.ideas.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import dev.pfongkye.ideas.data.CaptureStatus
import dev.pfongkye.ideas.ai.ondevice.MermaidValidator
import java.io.File

/**
 * Diagrams found in the images (R3.4). Each one is rendered offline by the bundled mermaid.js
 * (tap to open full screen with pinch-zoom), with its code kept visible and copyable. When the
 * code does not parse, an error is shown and the code stays copyable.
 */
@Composable
internal fun DiagramSection(storedDiagrams: List<String>) {
    if (storedDiagrams.isEmpty()) return
    // Stored code is repaired for display, so diagrams read before a repair rule existed also draw.
    val diagrams = remember(storedDiagrams) { storedDiagrams.map { MermaidValidator.repairedOrSame(it) } }
    val context = LocalContext.current
    var enlarged by rememberSaveable { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(setOf<String>()) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.card_diagram_title), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.card_diagram_note), style = MaterialTheme.typography.bodySmall)
        diagrams.forEach { code ->
            if (code in failed) {
                Text(
                    stringResource(R.string.card_diagram_error),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            } else {
                Box(modifier = Modifier.fillMaxWidth().height(240.dp).clip(MaterialTheme.shapes.small)) {
                    MermaidView(code, Modifier.fillMaxSize(), onResult = { ok -> if (!ok) failed = failed + code })
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable(onClickLabel = stringResource(R.string.card_diagram_open)) { enlarged = code },
                    )
                }
            }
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
    enlarged?.let { code ->
        Dialog(onDismissRequest = { enlarged = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(modifier = Modifier.fillMaxSize().background(Color.White)) {
                MermaidView(code, Modifier.fillMaxSize(), zoomable = true)
                TextButton(onClick = { enlarged = null }, modifier = Modifier.align(Alignment.TopEnd)) {
                    Text(stringResource(R.string.action_close))
                }
            }
        }
    }
}

/** Thumbnails of the source images. Tapping one opens it larger. */
@Composable
internal fun SourceImages(source: CardSource?, onEditDrawing: (mediaId: String) -> Unit = {}, onReread: () -> Unit = {}) {
    if (source == null || (source.images.isEmpty() && source.pdfCount == 0)) return
    var enlarged by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmReread by rememberSaveable { mutableStateOf(false) }
    val busy = source.status == CaptureStatus.QUEUED || source.status == CaptureStatus.PROCESSING
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.card_images_title), style = MaterialTheme.typography.titleSmall)
        if (source.hasVisualMedia) {
            OutlinedButton(onClick = { confirmReread = true }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.card_reread))
            }
        }
        if (busy) {
            Text(stringResource(R.string.card_reread_running), style = MaterialTheme.typography.bodySmall)
        } else if (source.status == CaptureStatus.FAILED) {
            Text(
                stringResource(R.string.card_reread_failed, source.error.orEmpty()),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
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
                    if (bitmap != null) {
                        FitThumbnail(
                            bitmap = bitmap,
                            contentDescription = stringResource(R.string.card_image_description),
                            maxWidth = 192.dp,
                            maxHeight = 96.dp,
                            modifier = Modifier.clickable { enlarged = file.path },
                        )
                    } else {
                        Box(modifier = Modifier.size(96.dp).clickable { enlarged = file.path })
                    }
                    source.drawings[file.path]?.let { mediaId ->
                        TextButton(onClick = { onEditDrawing(mediaId) }) { Text(stringResource(R.string.card_edit_drawing)) }
                    }
                }
            }
        }
    }
    if (confirmReread) {
        AlertDialog(
            onDismissRequest = { confirmReread = false },
            title = { Text(stringResource(R.string.card_reread_title)) },
            text = { Text(stringResource(R.string.card_reread_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmReread = false
                    onReread()
                }) { Text(stringResource(R.string.card_reread)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmReread = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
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

/** The whole image, never cropped: it keeps its aspect ratio inside a box of at most [maxWidth] by [maxHeight], on a light background. */
@Composable
internal fun FitThumbnail(
    bitmap: android.graphics.Bitmap,
    contentDescription: String?,
    maxWidth: androidx.compose.ui.unit.Dp,
    maxHeight: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    val ratio = (bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1)).coerceIn(0.2f, 5f)
    Box(
        modifier = modifier
            .widthIn(max = maxWidth)
            .heightIn(max = maxHeight)
            .aspectRatio(ratio)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
