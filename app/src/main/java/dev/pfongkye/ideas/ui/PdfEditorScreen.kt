package dev.pfongkye.ideas.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.pdf.FieldKind
import dev.pfongkye.ideas.pdf.FormChange
import dev.pfongkye.ideas.pdf.FormField
import dev.pfongkye.ideas.pdf.OverlayItem
import dev.pfongkye.ideas.pdf.OverlayPainter
import dev.pfongkye.ideas.pdf.PageSize
import dev.pfongkye.ideas.pdf.PdfApiGate.FormSupport
import dev.pfongkye.ideas.pdf.TextItem
import kotlin.math.min

/** Everything the editor draws, gathered so the content can be shown with fixed data in tests and screenshots. */
class EditorUi(
    val title: String,
    val pageSizes: List<PageSize>,
    val items: List<OverlayItem> = emptyList(),
    val fields: Map<Int, List<FormField>> = emptyMap(),
    val pageVersions: Map<Int, Int> = emptyMap(),
    val support: FormSupport = FormSupport.NO_FORM,
    val tool: PdfTool = PdfTool.SELECT,
    val selectedId: String? = null,
    val zoom: Float = 1f,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val busy: Boolean = false,
    val status: Int? = null,
    val editingTextId: String? = null,
)

class EditorActions(
    val render: suspend (page: Int, widthPx: Int, version: Int) -> Bitmap,
    val onBack: () -> Unit = {},
    val onTool: (PdfTool) -> Unit = {},
    val onSelect: (String?) -> Unit = {},
    val onZoom: (Float) -> Unit = {},
    val onPlace: (page: Int, x: Float, y: Float) -> Unit = { _, _, _ -> },
    val onBeginMove: () -> Unit = {},
    val onMove: (id: String, dx: Float, dy: Float) -> Unit = { _, _, _ -> },
    val onResize: (id: String, delta: Float) -> Unit = { _, _ -> },
    val onDelete: (String) -> Unit = {},
    val onEditText: (String) -> Unit = {},
    val onCommitText: (String, String) -> Unit = { _, _ -> },
    val onUndo: () -> Unit = {},
    val onRedo: () -> Unit = {},
    val onField: (FormField, FormChange) -> Unit = { _, _ -> },
    val onLoadFields: (Int) -> Unit = {},
    val onSaveCopy: () -> Unit = {},
    val onShare: () -> Unit = {},
    val onSaveAs: () -> Unit = {},
)

/** The screen of one open PDF. Creates the view model that owns the session. */
@Composable
fun PdfEditorScreen(documentId: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val vm: PdfEditorViewModel = viewModel(
        key = "pdf-$documentId",
        factory = PdfEditorViewModel.Factory(context.applicationContext as Application, documentId),
    )
    val session = vm.session
    if (vm.openFailed) {
        PdfOpenFailed(onClose)
        return
    }
    if (session == null) return
    val items by session.overlay.items.collectAsStateWithLifecycle()
    val canUndo by session.overlay.canUndo.collectAsStateWithLifecycle()
    val canRedo by session.overlay.canRedo.collectAsStateWithLifecycle()
    val versions by session.pageVersion.collectAsStateWithLifecycle()
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) vm.saveAs(context, uri)
    }
    val ui = EditorUi(
        title = vm.title, pageSizes = vm.pageSizes, items = items, fields = vm.fields, pageVersions = versions,
        support = session.support, tool = vm.tool, selectedId = vm.selectedId, zoom = vm.zoom, canUndo = canUndo,
        canRedo = canRedo, busy = vm.busy, status = vm.status, editingTextId = vm.editingTextId,
    )
    val actions = EditorActions(
        render = vm::render,
        onBack = onClose,
        onTool = { vm.tool = if (vm.tool == it) PdfTool.SELECT else it },
        onSelect = { vm.selectedId = it },
        onZoom = { vm.zoom = it.coerceIn(1f, 4f) },
        onPlace = vm::place,
        onBeginMove = vm::beginMove,
        onMove = vm::moveBy,
        onResize = vm::resize,
        onDelete = vm::delete,
        onEditText = { vm.editingTextId = it },
        onCommitText = vm::commitText,
        onUndo = vm::undo,
        onRedo = vm::redo,
        onField = vm::change,
        onLoadFields = vm::loadFields,
        onSaveCopy = vm::saveCopy,
        onShare = { vm.share(context) { intent -> context.startActivity(Intent.createChooser(intent, null)) } },
        onSaveAs = { saveAs.launch("${vm.title}.pdf") },
    )
    PdfEditorContent(ui, actions)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PdfOpenFailed(onClose: () -> Unit) {
    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(R.string.module_pdf_title)) }, navigationIcon = {
            TextButton(onClick = onClose) { Text(stringResource(R.string.action_back)) }
        })
    }) { padding -> Text(stringResource(R.string.pdf_open_failed), Modifier.padding(padding).padding(16.dp)) }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PdfEditorContent(ui: EditorUi, actions: EditorActions, initialField: FormField? = null) {
    var editingField by remember { mutableStateOf(initialField) }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(ui.title, maxLines = 1) },
            navigationIcon = { TextButton(onClick = actions.onBack) { Text(stringResource(R.string.action_back)) } },
        )
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Text(
                stringResource(
                    when (ui.support) {
                        FormSupport.NO_FORM -> R.string.pdf_hint_no_form
                        FormSupport.FIELDS -> R.string.pdf_hint_fields
                        FormSupport.XFA -> R.string.pdf_hint_xfa
                        FormSupport.DEVICE_TOO_OLD -> R.string.pdf_hint_old_android
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Pages(ui, actions, onField = { field ->
                    when (field.kind) {
                        FieldKind.CHECKBOX, FieldKind.RADIO -> actions.onField(field, FormChange.Toggle)
                        FieldKind.TEXT, FieldKind.CHOICE -> editingField = field
                        FieldKind.UNSUPPORTED -> Unit
                    }
                })
            }
            ToolPanel(ui, actions)
        }
    }

    val textId = ui.editingTextId
    val textItem = ui.items.firstOrNull { it.id == textId } as? TextItem
    if (textItem != null) {
        var text by rememberSaveable(textItem.id) { mutableStateOf(textItem.text) }
        AlertDialog(
            onDismissRequest = { actions.onCommitText(textItem.id, textItem.text) },
            title = { Text(stringResource(R.string.pdf_text_dialog_title)) },
            text = {
                OutlinedTextField(text, { text = it }, label = { Text(stringResource(R.string.pdf_text_label)) }, modifier = Modifier.fillMaxWidth())
            },
            confirmButton = { TextButton(onClick = { actions.onCommitText(textItem.id, text) }) { Text(stringResource(R.string.pdf_ok)) } },
            dismissButton = { TextButton(onClick = { actions.onCommitText(textItem.id, textItem.text) }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    editingField?.let { field ->
        FieldDialog(field, onDismiss = { editingField = null }, onChange = { change ->
            editingField = null
            actions.onField(field, change)
        })
    }
}

@Composable
private fun FieldDialog(field: FormField, onDismiss: () -> Unit, onChange: (FormChange) -> Unit) {
    var text by rememberSaveable(field.page, field.index) { mutableStateOf(field.text) }
    var chosen by rememberSaveable(field.page, field.index) {
        mutableStateOf(field.options.withIndex().filter { it.value.selected }.map { it.index })
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(field.label.ifBlank { stringResource(R.string.pdf_field_dialog_title) }) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                if (field.kind == FieldKind.TEXT) {
                    OutlinedTextField(
                        text, { text = if (field.maxLength > 0) it.take(field.maxLength) else it },
                        singleLine = !field.multiline, modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                    )
                } else {
                    field.options.forEachIndexed { i, option ->
                        val on = i in chosen
                        androidx.compose.foundation.layout.Row(
                            Modifier.fillMaxWidth().selectable(
                                selected = on, role = if (field.multiSelect) Role.Checkbox else Role.RadioButton,
                                onClick = { chosen = if (field.multiSelect) (if (on) chosen - i else chosen + i) else listOf(i) },
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (field.multiSelect) Checkbox(on, null) else RadioButton(on, null)
                            Text(option.label, Modifier.padding(start = 8.dp, top = 8.dp, bottom = 8.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onChange(if (field.kind == FieldKind.TEXT) FormChange.SetText(text) else FormChange.SetChoice(chosen))
            }) { Text(stringResource(R.string.pdf_ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToolPanel(ui: EditorUi, actions: EditorActions) {
    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ui.status?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    PdfTool.TEXT to R.string.pdf_tool_text,
                    PdfTool.DATE to R.string.pdf_tool_date,
                    PdfTool.TICK to R.string.pdf_tool_tick,
                    PdfTool.CROSS to R.string.pdf_tool_cross,
                ).forEach { (tool, label) ->
                    FilterChip(selected = ui.tool == tool, onClick = { actions.onTool(tool) }, label = { Text(stringResource(label)) })
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = actions.onUndo, enabled = ui.canUndo) { Text(stringResource(R.string.pdf_undo)) }
                TextButton(onClick = actions.onRedo, enabled = ui.canRedo) { Text(stringResource(R.string.pdf_redo)) }
                val zoomOut = stringResource(R.string.pdf_zoom_out)
                val zoomIn = stringResource(R.string.pdf_zoom_in)
                TextButton(onClick = { actions.onZoom(ui.zoom - 0.5f) }, enabled = ui.zoom > 1f, modifier = Modifier.semantics { contentDescription = zoomOut }) { Text("−") }
                TextButton(onClick = { actions.onZoom(ui.zoom + 0.5f) }, enabled = ui.zoom < 4f, modifier = Modifier.semantics { contentDescription = zoomIn }) { Text("+") }
            }
            val selected = ui.items.firstOrNull { it.id == ui.selectedId }
            if (selected != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { actions.onResize(selected.id, -2f) }) { Text(stringResource(R.string.pdf_size_smaller)) }
                    TextButton(onClick = { actions.onResize(selected.id, 2f) }) { Text(stringResource(R.string.pdf_size_larger)) }
                    if (selected is TextItem) TextButton(onClick = { actions.onEditText(selected.id) }) { Text(stringResource(R.string.action_edit)) }
                    TextButton(onClick = { actions.onDelete(selected.id) }) { Text(stringResource(R.string.action_delete)) }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = actions.onSaveCopy, enabled = !ui.busy) { Text(stringResource(R.string.pdf_save_copy)) }
                OutlinedButton(onClick = actions.onShare, enabled = !ui.busy) { Text(stringResource(R.string.pdf_share)) }
                OutlinedButton(onClick = actions.onSaveAs, enabled = !ui.busy) { Text(stringResource(R.string.pdf_save_as)) }
            }
        }
    }
}

/** Largest picture width asked from the renderer. Wider zoom levels scale this picture up. */
private const val MAX_RENDER_WIDTH_PX = 2400

@Composable
private fun Pages(ui: EditorUi, actions: EditorActions, onField: (FormField) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val pageWidth = maxWidth * ui.zoom
        val currentZoom by rememberUpdatedState(ui.zoom)
        val zoomState = rememberTransformableState { factor, _, _ -> actions.onZoom(currentZoom * factor) }
        Box(
            Modifier.fillMaxSize()
                .horizontalScroll(rememberScrollState())
                .transformable(zoomState, canPan = { false }),
        ) {
            LazyColumn(Modifier.width(pageWidth), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                itemsIndexed(ui.pageSizes) { index, size ->
                    PdfPage(index, size, pageWidth, ui, actions, onField)
                }
            }
        }
    }
}

@Composable
private fun PdfPage(
    index: Int,
    size: PageSize,
    width: androidx.compose.ui.unit.Dp,
    ui: EditorUi,
    actions: EditorActions,
    onField: (FormField) -> Unit,
) {
    val density = LocalDensity.current
    val widthPx = with(density) { width.toPx() }
    val heightDp = width * (size.height / size.width)
    val version = ui.pageVersions[index] ?: 0
    val bitmap by produceState<Bitmap?>(null, index, widthPx.toInt(), version) {
        value = actions.render(index, min(widthPx.toInt(), MAX_RENDER_WIDTH_PX).coerceAtLeast(1), version)
    }
    LaunchedEffect(index, version) { actions.onLoadFields(index) }

    val items by rememberUpdatedState(ui.items)
    val fields by rememberUpdatedState(ui.fields[index].orEmpty())
    val tool by rememberUpdatedState(ui.tool)
    val scale = widthPx / size.width
    val primary = MaterialTheme.colorScheme.primary
    var dragging by remember { mutableStateOf<String?>(null) }

    Box(
        Modifier.width(width).height(heightDp).background(Color.White)
            .pointerInput(index, scale) {
                detectTapGestures { offset ->
                    val x = offset.x / scale
                    val y = offset.y / scale
                    val hit = OverlayPainter.hit(items, index, x, y)
                    when {
                        hit != null -> actions.onSelect(hit.id)
                        tool != PdfTool.SELECT -> actions.onPlace(index, x, y)
                        else -> {
                            val field = fields.lastOrNull { it.rect.contains(x, y) }
                            if (field != null && field.editable) onField(field) else actions.onSelect(null)
                        }
                    }
                }
            }
            .pointerInput(index, scale) {
                detectDragGestures(
                    onDragStart = { offset ->
                        val hit = OverlayPainter.hit(items, index, offset.x / scale, offset.y / scale)
                        dragging = hit?.id
                        if (hit != null) {
                            actions.onSelect(hit.id)
                            actions.onBeginMove()
                        }
                    },
                    onDragEnd = { dragging = null },
                    onDragCancel = { dragging = null },
                    onDrag = { change, amount ->
                        dragging?.let {
                            change.consume()
                            actions.onMove(it, amount.x / scale, amount.y / scale)
                        }
                    },
                )
            }
            .drawWithContent {
                drawContent()
                fields.forEach { f ->
                    val topLeft = Offset(f.rect.left * scale, f.rect.top * scale)
                    val fieldSize = Size(f.rect.width * scale, f.rect.height * scale)
                    val color = if (f.editable) primary else Color.Gray
                    drawRect(color.copy(alpha = 0.12f), topLeft, fieldSize)
                    drawRect(color.copy(alpha = 0.7f), topLeft, fieldSize, style = Stroke(width = 1.5f * density.density))
                }
                val pageItems = items.filter { it.page == index }
                OverlayPainter.draw(drawContext.canvas.nativeCanvas, pageItems, scale)
                pageItems.firstOrNull { it.id == ui.selectedId }?.let { selected ->
                    val b = OverlayPainter.bounds(selected)
                    val pad = 3f * density.density
                    drawRect(
                        primary,
                        Offset(b.left * scale - pad, b.top * scale - pad),
                        Size(b.width * scale + 2 * pad, b.height * scale + 2 * pad),
                        style = Stroke(width = 1.5f * density.density),
                    )
                }
            },
    ) {
        bitmap?.let { Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize()) }
    }
}
