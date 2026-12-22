package dev.pfongkye.ideas.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.ink.authoring.compose.InProgressStrokes
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.draw.DrawnStroke
import dev.pfongkye.ideas.draw.InkDrawing
import dev.pfongkye.ideas.draw.InkSignature
import dev.pfongkye.ideas.draw.PenTool
import dev.pfongkye.ideas.pdf.NormalizedSignature
import dev.pfongkye.ideas.pdf.SignatureInk

/** Where the baseline is drawn, as a share of the height of the pad. */
internal const val PAD_BASELINE = 0.68f

/** Pen width on the pad, in dp. The stored drawing is scaled to the page, so this only sets how the pad feels. */
private const val PAD_PEN_DP = 3f

/**
 * Full-screen pad to draw a signature with a finger or a stylus. The drawing surface is [canvas], replaceable so the
 * bars can be rendered where Ink's native library cannot load (see [DrawScreen]). [strokeCount] says whether there is
 * anything to save or undo.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignaturePadScreen(
    strokeCount: Int,
    suggestedName: String,
    onUndo: () -> Unit,
    onClear: () -> Unit,
    onSave: (name: String) -> Unit,
    onCancel: () -> Unit,
    canvas: @Composable () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(suggestedName) }
    var confirmLeave by rememberSaveable { mutableStateOf(false) }
    val requestLeave = { if (strokeCount > 0) confirmLeave = true else onCancel() }
    BackHandler(onBack = requestLeave)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.pdf_signature_pad_title), maxLines = 1) },
                navigationIcon = { TextButton(onClick = requestLeave) { Text(stringResource(R.string.action_cancel)) } },
                actions = {
                    TextButton(onClick = { onSave(name) }, enabled = strokeCount > 0) { Text(stringResource(R.string.action_save)) }
                },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        name, { name = it.take(40) }, singleLine = true, modifier = Modifier.weight(1f),
                        label = { Text(stringResource(R.string.pdf_signature_name_label)) },
                    )
                    TextButton(onClick = onUndo, enabled = strokeCount > 0) { Text(stringResource(R.string.draw_undo)) }
                    TextButton(onClick = onClear, enabled = strokeCount > 0) { Text(stringResource(R.string.draw_clear)) }
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).background(Color.White)) {
            canvas()
            BaselineHint()
        }
    }
    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text(stringResource(R.string.pdf_signature_discard_title)) },
            text = { Text(stringResource(R.string.pdf_signature_discard_message)) },
            confirmButton = { TextButton(onClick = { confirmLeave = false; onCancel() }) { Text(stringResource(R.string.draw_discard_confirm)) } },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text(stringResource(R.string.draw_keep_drawing)) } },
        )
    }
}

/** The line to sign on and its caption. It does not take touches, so the pad underneath keeps drawing. */
@Composable
private fun BaselineHint() {
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            val y = size.height * PAD_BASELINE
            drawLine(Color(0xFF9AA0A6), Offset(size.width * 0.06f, y), Offset(size.width * 0.94f, y), strokeWidth = 1.5f * density)
        }
        Text(
            stringResource(R.string.pdf_signature_pad_hint),
            style = MaterialTheme.typography.labelMedium, color = Color(0xFF6B7280),
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 24.dp, bottom = 12.dp),
        )
    }
}

/**
 * The pad with Ink: strokes in progress are drawn by [InProgressStrokes], finished ones by [InkDrawing.draw], which
 * scales the canvas from dp to pixels (the same single path as the drawing screen). Saving goes through
 * [InkSignature.normalize], the one conversion to stored points.
 */
@Composable
fun SignaturePadHost(suggestedName: String, onSave: (name: String, drawing: NormalizedSignature) -> Unit, onCancel: () -> Unit) {
    // Held by a ViewModel, so a rotation does not lose the drawing. Cleared when the pad is left.
    val pad = viewModel<SignaturePadState>()
    var strokes by pad::strokes
    SignaturePadScreen(
        strokeCount = strokes.size,
        suggestedName = suggestedName,
        onUndo = { strokes = strokes.dropLast(1) },
        onClear = { strokes = emptyList() },
        onSave = { name -> InkSignature.normalize(strokes)?.let { strokes = emptyList(); onSave(name, it) } },
        onCancel = { strokes = emptyList(); onCancel() },
    ) {
        InkPadCanvas(strokes, onFinished = { strokes = strokes + it })
    }
}

/** The strokes drawn on the pad. A ViewModel so they survive a rotation. */
class SignaturePadState : ViewModel() {
    var strokes by mutableStateOf(emptyList<DrawnStroke>())
}

@Composable
private fun InkPadCanvas(strokes: List<DrawnStroke>, onFinished: (List<DrawnStroke>) -> Unit) {
    val density = LocalDensity.current.density
    val renderer = remember { CanvasStrokeRenderer.create() }
    // Ink works in dp, so pointer positions (px) are scaled down by the density.
    val pointerToWorld = remember(density) { Matrix().apply { scale(1f / density, 1f / density) } }
    val brush = remember { InkDrawing.brushFor(PenTool.PEN, SignatureInk.BLACK.argb, PAD_PEN_DP) }
    Box(Modifier.fillMaxSize().clipToBounds()) {
        Canvas(Modifier.fillMaxSize()) {
            drawIntoCanvas { InkDrawing.draw(it.nativeCanvas, strokes, density, renderer) }
        }
        InProgressStrokes(
            defaultBrush = brush,
            pointerEventToWorldTransform = pointerToWorld,
            onStrokesFinished = { finished -> onFinished(finished.map(InkDrawing::wrap)) },
        )
    }
}
