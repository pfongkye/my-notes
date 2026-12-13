package dev.pfongkye.ideas.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import dev.pfongkye.ideas.draw.TextBoxes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.ink.authoring.compose.InProgressStrokes
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.draw.DRAW_COLORS
import dev.pfongkye.ideas.draw.DrawTool
import dev.pfongkye.ideas.draw.DrawingState
import dev.pfongkye.ideas.draw.DrawnStroke
import dev.pfongkye.ideas.draw.InkDrawing

/** What the drawing screen can do. Kept in one object so the screen has a short parameter list. */
class DrawActions(
    val onTool: (DrawTool) -> Unit,
    val onColor: (Int) -> Unit,
    val onThick: (Boolean) -> Unit,
    val onUndo: () -> Unit,
    val onRedo: () -> Unit,
    val onClear: () -> Unit,
    val onStrokesFinished: (List<androidx.ink.strokes.Stroke>) -> Unit,
    val onEraseStart: () -> Unit,
    val onEraseAt: (Float, Float) -> Unit,
    val onSave: () -> Unit,
    val onDiscard: () -> Unit,
    val onDismissMessage: () -> Unit,
    val onTextTap: (Float, Float) -> Unit = { _, _ -> },
    val onTextEdit: (String) -> Unit = {},
    val onTextCommit: () -> Unit = {},
    val onTextDelete: () -> Unit = {},
    val onTextDragStart: (Float, Float) -> Unit = { _, _ -> },
    val onTextDrag: (Float, Float) -> Unit = { _, _ -> },
    val onTextDragEnd: () -> Unit = {},
)

/**
 * Full-screen white canvas. Finger and stylus both draw: Ink handles the pointer input of the pen
 * and highlighter, and the eraser removes the strokes it touches. The page is one screen with no
 * pan or zoom, and the saved PNG is cropped to the drawing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DrawScreen(
    state: DrawingState<DrawnStroke>,
    loading: Boolean,
    saving: Boolean,
    message: DrawMessage?,
    actions: DrawActions,
    /** The text box open in the keyboard, if any. */
    editing: TextEdit? = null,
    /** The drawing surface. Replaceable so the toolbar and bars can be rendered where Ink's native library cannot load. */
    canvas: @Composable (DrawingState<DrawnStroke>, DrawActions) -> Unit = { s, a -> DrawingCanvas(s, a, editing) },
) {
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    val typing = editing != null && editing.text.isNotBlank() &&
        (editing.id == null || state.history.texts.firstOrNull { it.id == editing.id }?.text != editing.text)
    val requestLeave = { if (state.dirty || typing) confirmDiscard = true else actions.onDiscard() }
    BackHandler(onBack = requestLeave)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.draw_title), maxLines = 1) },
                navigationIcon = { TextButton(onClick = requestLeave) { Text(stringResource(R.string.action_cancel)) } },
                actions = {
                    TextButton(onClick = actions.onSave, enabled = state.canSave && !loading && !saving) {
                        Text(stringResource(R.string.action_save))
                    }
                },
            )
        },
        bottomBar = { DrawToolbar(state, actions, editing != null) },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            message?.let {
                Text(
                    stringResource(if (it == DrawMessage.LOAD_FAILED) R.string.draw_load_failed else R.string.draw_save_failed),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).clickable(onClick = actions.onDismissMessage),
                )
            }
            Box(modifier = Modifier.fillMaxSize().background(Color.White)) {
                if (loading || saving) {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                } else {
                    canvas(state, actions)
                }
            }
        }
    }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(R.string.draw_discard_title)) },
            text = { Text(stringResource(R.string.draw_discard_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    actions.onDiscard()
                }) { Text(stringResource(R.string.draw_discard_confirm)) }
            },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(R.string.draw_keep_drawing)) } },
        )
    }
}

@Composable
private fun DrawingCanvas(state: DrawingState<DrawnStroke>, actions: DrawActions, editing: TextEdit?) {
    val density = LocalDensity.current.density
    val renderer = remember { CanvasStrokeRenderer.create() }
    // Ink works in dp, so pointer positions (px) are scaled down by the density.
    val pointerToWorld = remember(density) { Matrix().apply { scale(1f / density, 1f / density) } }
    val brush = remember(state.settings) { InkDrawing.brushFor(state.settings) }
    val eraser = state.settings.tool == DrawTool.ERASER
    val textTool = state.settings.tool == DrawTool.TEXT
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .then(
                if (eraser) {
                    Modifier.pointerInput(density) {
                        awaitEraserGestures(density, actions.onEraseStart, actions.onEraseAt)
                    }
                } else if (textTool) {
                    // A tap opens or creates a box, a drag moves the box under the finger. Keyed on the density only,
                    // because the actions read the current state themselves and a restart would cut a gesture.
                    Modifier
                        .pointerInput(density) {
                            detectTapGestures { actions.onTextTap(it.x / density, it.y / density) }
                        }
                        .pointerInput(density) {
                            detectDragGestures(
                                onDragStart = { actions.onTextDragStart(it.x / density, it.y / density) },
                                onDragEnd = actions.onTextDragEnd,
                                onDragCancel = actions.onTextDragEnd,
                            ) { change, delta ->
                                change.consume()
                                actions.onTextDrag(delta.x / density, delta.y / density)
                            }
                        }
                } else {
                    Modifier
                },
            ),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawIntoCanvas {
                InkDrawing.draw(it.nativeCanvas, state.history.items, density, renderer)
                InkDrawing.drawTexts(it.nativeCanvas, state.history.texts, density, skipId = editing?.id)
            }
        }
        if (!textTool) {
            InProgressStrokes(
                defaultBrush = brush,
                pointerEventToWorldTransform = pointerToWorld,
                onStrokesFinished = actions.onStrokesFinished,
            )
        }
        if (editing != null && textTool) TextEditor(editing, actions)
    }
}

/** The text field over the box being typed. It sits at the box position and uses the font size of the drawn text. */
@Composable
private fun TextEditor(edit: TextEdit, actions: DrawActions) {
    val focus = remember { FocusRequester() }
    val density = LocalDensity.current
    var hadFocus by remember(edit.id, edit.x, edit.y) { mutableStateOf(false) }
    LaunchedEffect(edit.id, edit.x, edit.y) { focus.requestFocus() }
    BasicTextField(
        value = edit.text,
        onValueChange = actions.onTextEdit,
        textStyle = TextStyle(
            color = Color(edit.colorArgb),
            fontSize = with(density) { edit.sizeDp.dp.toSp() },
            lineHeight = with(density) { (edit.sizeDp * TextBoxes.LINE_HEIGHT).dp.toSp() },
            lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
        ),
        cursorBrush = SolidColor(Color(edit.colorArgb)),
        modifier = Modifier
            .offset(edit.x.dp, edit.y.dp)
            // Unbounded width keeps long lines unwrapped, like the lines that drawTexts paints.
            .wrapContentWidth(Alignment.Start, unbounded = true)
            .widthIn(min = TextBoxes.MIN_TOUCH_DP.dp)
            .focusRequester(focus)
            // Losing focus ends the typing. The initial unfocused state is not a loss.
            .onFocusChanged {
                if (it.isFocused) hadFocus = true else if (hadFocus) actions.onTextCommit()
            },
    )
}

/** Reports every pointer position of a drag without consuming it, in dp. */
private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.awaitEraserGestures(
    density: Float,
    onStart: () -> Unit,
    onErase: (Float, Float) -> Unit,
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        onStart()
        onErase(down.position.x / density, down.position.y / density)
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) break
            onErase(change.position.x / density, change.position.y / density)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DrawToolbar(state: DrawingState<DrawnStroke>, actions: DrawActions, editingText: Boolean) {
    Surface(tonalElevation = 3.dp) {
        Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp)) {
            // Chips wrap onto a second line when the labels are long (French) or the screen is narrow.
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ToolChip(state, DrawTool.PEN, R.string.draw_pen, actions)
                ToolChip(state, DrawTool.HIGHLIGHTER, R.string.draw_highlighter, actions)
                ToolChip(state, DrawTool.ERASER, R.string.draw_eraser, actions)
                ToolChip(state, DrawTool.TEXT, R.string.draw_text, actions)
                FilterChip(
                    selected = !state.settings.thick,
                    onClick = { actions.onThick(false) },
                    label = { Text(stringResource(R.string.draw_thin)) },
                )
                FilterChip(
                    selected = state.settings.thick,
                    onClick = { actions.onThick(true) },
                    label = { Text(stringResource(R.string.draw_thick)) },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DRAW_COLORS.forEach { color -> ColorDot(color, selected = state.settings.colorArgb == color, onClick = { actions.onColor(color) }) }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(onClick = actions.onUndo, enabled = state.history.canUndo) { Text(stringResource(R.string.draw_undo)) }
                TextButton(onClick = actions.onRedo, enabled = state.history.canRedo) { Text(stringResource(R.string.draw_redo)) }
                TextButton(onClick = actions.onTextDelete, enabled = editingText) { Text(stringResource(R.string.draw_text_delete)) }
                TextButton(onClick = actions.onClear, enabled = state.canSave) { Text(stringResource(R.string.draw_clear)) }
            }
        }
    }
}

@Composable
private fun ToolChip(state: DrawingState<DrawnStroke>, tool: DrawTool, label: Int, actions: DrawActions) {
    FilterChip(
        selected = state.settings.tool == tool,
        onClick = { actions.onTool(tool) },
        label = { Text(stringResource(label)) },
    )
}

@Composable
private fun ColorDot(argb: Int, selected: Boolean, onClick: () -> Unit) {
    val description = stringResource(drawColorName(argb))
    Box(
        modifier = Modifier
            .size(48.dp)
            .padding(8.dp)
            .background(Color(argb), CircleShape)
            .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else Color.Gray, CircleShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = description },
    )
}

internal fun drawColorName(argb: Int): Int = when (argb) {
    DRAW_COLORS[1] -> R.string.draw_color_red
    DRAW_COLORS[2] -> R.string.draw_color_blue
    DRAW_COLORS[3] -> R.string.draw_color_green
    DRAW_COLORS[4] -> R.string.draw_color_yellow
    else -> R.string.draw_color_black
}
