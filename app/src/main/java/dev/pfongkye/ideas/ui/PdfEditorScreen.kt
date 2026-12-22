package dev.pfongkye.ideas.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.runtime.snapshotFlow
import dev.pfongkye.ideas.pdf.ViewerMath
import dev.pfongkye.ideas.pdf.ViewerMath.ViewPosition
import kotlin.math.ceil
import kotlin.math.roundToInt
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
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

/** Everything the editor draws, gathered so the content can be shown with fixed data in tests and screenshots. */
class EditorUi(
    val title: String,
    val pageSizes: List<PageSize>,
    val items: List<OverlayItem> = emptyList(),
    val fields: Map<Int, List<FormField>> = emptyMap(),
    val pageVersions: Map<Int, Int> = emptyMap(),
    val support: FormSupport = FormSupport.NO_FORM,
    val tool: PdfTool = PdfTool.SELECT,
    /** The tool stays armed after placing an item (it was armed with a long press). */
    val toolKept: Boolean = false,
    val selectedId: String? = null,
    /** Where the view starts: zoom, pan and page. Read when the editor opens, the viewer owns it afterwards. */
    val view: ViewPosition = ViewPosition(),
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
    val onToolKeep: (PdfTool) -> Unit = {},
    val onView: (ViewPosition) -> Unit = {},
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
        support = session.support, tool = vm.tool, toolKept = vm.toolKept, selectedId = vm.selectedId, view = vm.view, canUndo = canUndo,
        canRedo = canRedo, busy = vm.busy, status = vm.status, editingTextId = vm.editingTextId,
    )
    val actions = EditorActions(
        render = vm::render,
        onBack = onClose,
        onTool = vm::toggleTool,
        onToolKeep = vm::keepTool,
        onSelect = { vm.selectedId = it },
        onView = { vm.view = it },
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
    val controller = remember { ViewerController(LazyListState(), ui.view) }
    controller.sizes = ui.pageSizes
    controller.gapPx = with(LocalDensity.current) { PAGE_GAP.toPx() }
    controller.onPosition = actions.onView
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
                Pages(ui, actions, controller, onField = { field ->
                    when (field.kind) {
                        FieldKind.CHECKBOX, FieldKind.RADIO -> actions.onField(field, FormChange.Toggle)
                        FieldKind.TEXT, FieldKind.CHOICE -> editingField = field
                        FieldKind.UNSUPPORTED -> Unit
                    }
                })
            }
            PageNavigator(controller, ui.pageSizes.size, Modifier.fillMaxWidth().padding(horizontal = 8.dp))
            ToolPanel(ui, actions, controller)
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
private fun ToolPanel(ui: EditorUi, actions: EditorActions, controller: ViewerController) {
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
                    ToolChip(
                        text = stringResource(label), selected = ui.tool == tool, kept = ui.tool == tool && ui.toolKept,
                        onClick = { actions.onTool(tool) }, onLongClick = { actions.onToolKeep(tool) },
                    )
                }
            }
            if (ui.tool != PdfTool.SELECT) {
                Text(
                    stringResource(if (ui.toolKept) R.string.pdf_tool_kept_hint else R.string.pdf_tool_keep_hint),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = actions.onUndo, enabled = ui.canUndo) { Text(stringResource(R.string.pdf_undo)) }
                TextButton(onClick = actions.onRedo, enabled = ui.canRedo) { Text(stringResource(R.string.pdf_redo)) }
                val zoomOut = stringResource(R.string.pdf_zoom_out)
                val zoomIn = stringResource(R.string.pdf_zoom_in)
                TextButton(onClick = { controller.zoomCentered(controller.zoom - 0.5f) }, enabled = controller.zoom > ViewerMath.MIN_ZOOM, modifier = Modifier.semantics { contentDescription = zoomOut }) { Text("−") }
                TextButton(onClick = { controller.zoomCentered(controller.zoom + 0.5f) }, enabled = controller.zoom < ViewerMath.MAX_ZOOM, modifier = Modifier.semantics { contentDescription = zoomIn }) { Text("+") }
            }
            val selected = ui.items.firstOrNull { it.id == ui.selectedId }
            if (selected != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { actions.onResize(selected.id, -2f) }) { Text(stringResource(R.string.pdf_size_smaller)) }
                    TextButton(onClick = { actions.onResize(selected.id, 2f) }) { Text(stringResource(R.string.pdf_size_larger)) }
                    if (selected is TextItem) TextButton(onClick = { actions.onEditText(selected.id) }) { Text(stringResource(R.string.action_edit)) }
                    TextButton(onClick = { actions.onDelete(selected.id) }) { Text(stringResource(R.string.action_delete)) }
                }
                NudgeControls(onBegin = actions.onBeginMove, onStep = { dx, dy -> actions.onMove(selected.id, dx, dy) })
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = actions.onSaveCopy, enabled = !ui.busy) { Text(stringResource(R.string.pdf_save_copy)) }
                OutlinedButton(onClick = actions.onShare, enabled = !ui.busy) { Text(stringResource(R.string.pdf_share)) }
                OutlinedButton(onClick = actions.onSaveAs, enabled = !ui.busy) { Text(stringResource(R.string.pdf_save_as)) }
            }
        }
    }
}

/** A tool button. A tap arms it or disarms it, a long press arms it and keeps it armed after each placement. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ToolChip(text: String, selected: Boolean, kept: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    val color = MaterialTheme.colorScheme
    val keptLabel = stringResource(R.string.pdf_tool_kept_description, text)
    Box(
        Modifier.heightIn(min = 48.dp)
            .clip(shape)
            .background(if (selected) color.secondaryContainer else Color.Transparent)
            .border(if (kept) 2.dp else 1.dp, if (kept) color.primary else color.outline, shape)
            .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onLongClick)
            .semantics { if (kept) contentDescription = keptLabel }
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(if (kept) "$text \u2022" else text, style = MaterialTheme.typography.labelLarge)
    }
}

/** Largest picture width asked from the renderer. Wider zoom levels scale this picture up. */
private const val MAX_RENDER_WIDTH_PX = 2400

/** Width asked from the renderer is rounded up to this, so a pinch does not render a new picture at every frame. */
private const val RENDER_STEP_PX = 128

/** Space between pages. */
private val PAGE_GAP = 12.dp

@Composable
private fun Pages(ui: EditorUi, actions: EditorActions, controller: ViewerController, onField: (FormField) -> Unit) {
    val density = LocalDensity.current.density
    val items by rememberUpdatedState(ui.items)
    val tool by rememberUpdatedState(ui.tool)
    val selectedId by rememberUpdatedState(ui.selectedId)
    val fields by rememberUpdatedState(ui.fields)
    val callbacks = ViewerCallbacks(
        onSelectedItem = { t ->
            val selected = items.firstOrNull { it.id == selectedId }
            selected != null && ViewerMath.hitTest(listOf(selected), t.page, t.x, t.y, t.pxPerPt, density) != null
        },
        onTap = { t ->
            val hit = ViewerMath.hitTest(items, t.page, t.x, t.y, t.pxPerPt, density)
            when {
                hit != null -> actions.onSelect(hit.id)
                tool != PdfTool.SELECT -> actions.onPlace(t.page, t.x, t.y)
                else -> {
                    val field = fields[t.page].orEmpty().lastOrNull { it.rect.contains(t.x, t.y) }
                    if (field != null && field.editable) onField(field) else actions.onSelect(null)
                }
            }
        },
        tapIsImmediate = { t -> tool != PdfTool.SELECT || ViewerMath.hitTest(items, t.page, t.x, t.y, t.pxPerPt, density) != null },
        onBeginMove = actions.onBeginMove,
        onMove = { dx, dy -> selectedId?.let { actions.onMove(it, dx, dy) } },
    )
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().viewerGestures(controller, callbacks)) {
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()
        LaunchedEffect(widthPx, heightPx) { controller.onViewport(widthPx, heightPx) }
        LaunchedEffect(controller) {
            snapshotFlow { controller.lazy.firstVisibleItemIndex to controller.lazy.firstVisibleItemScrollOffset }
                .collect { controller.onScrolled() }
        }
        val pageWidthPx = widthPx * controller.zoom
        val pageWidth = with(LocalDensity.current) { pageWidthPx.toDp() }
        LazyColumn(
            Modifier.layout { measurable, constraints ->
                val placeable = measurable.measure(Constraints.fixed(pageWidthPx.roundToInt(), constraints.maxHeight))
                layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(controller.panX.roundToInt(), 0) }
            },
            state = controller.lazy,
            verticalArrangement = Arrangement.spacedBy(PAGE_GAP),
        ) {
            itemsIndexed(ui.pageSizes) { index, size ->
                PdfPage(index, size, pageWidth, ui, actions)
            }
        }
    }
}

/** Draws one page with its fields, items and selection. Touch is handled by the viewer, not here. */
@Composable
private fun PdfPage(index: Int, size: PageSize, width: androidx.compose.ui.unit.Dp, ui: EditorUi, actions: EditorActions) {
    val density = LocalDensity.current
    val widthPx = with(density) { width.toPx() }
    val heightDp = width * (size.height / size.width)
    val version = ui.pageVersions[index] ?: 0
    val renderWidth = (ceil(widthPx / RENDER_STEP_PX).toInt() * RENDER_STEP_PX).coerceIn(1, MAX_RENDER_WIDTH_PX)
    val bitmap by produceState<Bitmap?>(null, index, renderWidth, version) {
        value = actions.render(index, renderWidth, version)
    }
    LaunchedEffect(index, version) { actions.onLoadFields(index) }

    val items by rememberUpdatedState(ui.items)
    val fields by rememberUpdatedState(ui.fields[index].orEmpty())
    val scale = widthPx / size.width
    val primary = MaterialTheme.colorScheme.primary

    Box(
        Modifier.width(width).height(heightDp).background(Color.White)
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
