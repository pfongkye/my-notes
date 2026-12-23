package dev.pfongkye.ideas.ui

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import dev.pfongkye.ideas.pdf.voice.DictationState
import dev.pfongkye.ideas.pdf.voice.VoiceFillState
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
import dev.pfongkye.ideas.pdf.PenColor
import dev.pfongkye.ideas.pdf.PenGeometry
import dev.pfongkye.ideas.pdf.PenSettings
import dev.pfongkye.ideas.pdf.PenStrokeItem
import dev.pfongkye.ideas.pdf.PenWidth
import dev.pfongkye.ideas.pdf.PdfApiGate.FormSupport
import dev.pfongkye.ideas.pdf.NormalizedSignature
import dev.pfongkye.ideas.pdf.Signature
import dev.pfongkye.ideas.pdf.SignatureGeometry
import dev.pfongkye.ideas.pdf.SignatureInk
import dev.pfongkye.ideas.pdf.SignatureItem
import dev.pfongkye.ideas.pdf.TextItem
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable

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
    /** Fills the placeholder of [status], for example the name of a missing signature. */
    val statusDetail: String? = null,
    val editingTextId: String? = null,
    /** Full screen: no top bar and no tool strip. */
    val immersive: Boolean = false,
    /** Show the usage hint once when the editor opens. */
    val showHint: Boolean = true,
    /** Saved signatures: the preview paints placed signatures from them. */
    val signatures: List<Signature> = emptyList(),
    val signatureScreen: SignatureScreen = SignatureScreen.NONE,
    /** Width, color and eraser of the pen, shown in the pen toolbar while the pen is armed. */
    val pen: PenSettings = PenSettings(),
    /** The stroke being drawn, painted over its page but not yet part of [items]. */
    val draft: PenStrokeItem? = null,
    /** Show the one-time pen hint (one finger draws, two fingers scroll or zoom). */
    val penHint: Boolean = false,
    /** The dictation sheet is open, and what the recording and the transcription are doing. */
    val dictationOpen: Boolean = false,
    val dictation: DictationState = DictationState.Idle,
    /** A dictated text waiting for the text dialog to take it. */
    val dictatedText: String? = null,
    /** "Remplir en parlant": where the flow is, and what the microphone of its recording sheet is doing. */
    val voiceFill: VoiceFillState = VoiceFillState.Idle,
    val voiceDictation: DictationState = DictationState.Idle,
    /** "Pour qui ?" is open for "Remplir avec mes informations". */
    val profileWho: ProfileWho? = null,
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
    val onImmersive: () -> Unit = {},
    val onStatusShown: () -> Unit = {},
    val onSignatureScreen: (SignatureScreen) -> Unit = {},
    val onSignatureChoose: (String) -> Unit = {},
    val onSignatureSave: (String, NormalizedSignature) -> Unit = { _, _ -> },
    val onSignatureRename: (String, String) -> Unit = { _, _ -> },
    val onSignatureDelete: (String) -> Unit = {},
    val onSignatureInk: (String, SignatureInk) -> Unit = { _, _ -> },
    val onResizeHandle: (id: String, dx: Float, dy: Float) -> Unit = { _, _, _ -> },
    val onPinchItem: (id: String, factor: Float) -> Unit = { _, _ -> },
    val onPen: (PenSettings) -> Unit = {},
    val onPenDown: (page: Int, x: Float, y: Float, pxPerPt: Float, density: Float) -> Unit = { _, _, _, _, _ -> },
    val onPenMove: (x: Float, y: Float, pxPerPt: Float, density: Float) -> Unit = { _, _, _, _ -> },
    val onPenEnd: () -> Unit = {},
    val onPenCancel: () -> Unit = {},
    val onPenHintShown: () -> Unit = {},
    val onDictationStart: () -> Unit = {},
    val onDictationStop: () -> Unit = {},
    val onDictationCancel: () -> Unit = {},
    val onDictateField: (id: String) -> Unit = {},
    val onDictatedTextTaken: () -> Unit = {},
    /** The menu entry and the rail button "Remplir en parlant". */
    val onVoiceFill: () -> Unit = {},
    /** The menu entry and the rail button "Remplir avec mes informations", and the answers of "Pour qui ?". */
    val onProfileFill: () -> Unit = {},
    val onProfileChosen: (dev.pfongkye.ideas.profile.ProfileChoice) -> Unit = {},
    val onProfileCancel: () -> Unit = {},
    val onOpenProfile: () -> Unit = {},
    /** What the sheets of the voice filling flow can ask for. */
    val voice: VoiceFillActions = VoiceFillActions(),
)

/** The screen of one open PDF. Creates the view model that owns the session. */
@Composable
fun PdfEditorScreen(
    documentId: String,
    onClose: () -> Unit,
    /** Opens the screen to install a model, and the screen to choose a provider. Both are in the Notes module. */
    onOpenModels: () -> Unit = {},
    onOpenProviders: () -> Unit = {},
    /** Opens "Mes informations" (a screen over the editor, so nothing of the open form is lost). */
    onOpenProfile: () -> Unit = {},
) {
    val context = LocalContext.current
    val profileAuth = rememberProfileAuthenticator()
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
    val dictationState by vm.dictation.state.collectAsStateWithLifecycle()
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.dictationStart() else vm.dictationPermissionDenied()
    }
    val voiceState by vm.voiceFill.state.collectAsStateWithLifecycle()
    val voiceDictation by vm.voiceFill.dictationState.collectAsStateWithLifecycle()
    val voiceMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.voiceFill.startRecording() else vm.dictationPermissionDenied()
    }
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) vm.saveAs(context, uri)
    }
    val ui = EditorUi(
        title = vm.title, pageSizes = vm.pageSizes, items = items, fields = vm.fields, pageVersions = versions,
        support = session.support, tool = vm.tool, toolKept = vm.toolKept, selectedId = vm.selectedId, view = vm.view, canUndo = canUndo,
        canRedo = canRedo, busy = vm.busy, status = vm.status, statusDetail = vm.statusDetail, editingTextId = vm.editingTextId, immersive = vm.immersive,
        signatures = vm.signatures, signatureScreen = vm.signatureScreen, pen = vm.pen, draft = vm.draft, penHint = vm.penHint,
        dictationOpen = vm.dictationTarget != null, dictation = dictationState, dictatedText = vm.dictatedText,
        voiceFill = voiceState, voiceDictation = voiceDictation, profileWho = vm.profileWho,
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
        onImmersive = vm::toggleImmersive,
        onStatusShown = vm::statusShown,
        onSignatureScreen = vm::showSignatureScreen,
        onSignatureChoose = vm::chooseSignature,
        onSignatureSave = vm::saveSignature,
        onSignatureRename = vm::renameSignature,
        onSignatureDelete = vm::deleteSignature,
        onSignatureInk = vm::setSignatureInk,
        onResizeHandle = vm::resizeByHandle,
        onPinchItem = vm::pinchSignature,
        onPen = vm::changePen,
        onPenDown = vm::penDown,
        onPenMove = vm::penMove,
        onPenEnd = vm::penEnd,
        onPenCancel = vm::penCancel,
        onPenHintShown = vm::penHintShown,
        onDictationStart = {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (granted) vm.dictationStart() else micPermission.launch(Manifest.permission.RECORD_AUDIO)
        },
        onDictationStop = vm::dictationStop,
        onDictationCancel = vm::dictationCancel,
        onDictateField = vm::dictateIntoField,
        onDictatedTextTaken = vm::dictatedTextTaken,
        onVoiceFill = vm::beginVoiceFill,
        onProfileFill = { vm.requestProfileFill(profileAuth) },
        onProfileChosen = { vm.chooseProfile(it, profileAuth) },
        onProfileCancel = vm::cancelProfileChoice,
        onOpenProfile = { vm.cancelProfileChoice(); onOpenProfile() },
        voice = VoiceFillActions(
            onStart = {
                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                if (granted) vm.voiceFill.startRecording() else voiceMic.launch(Manifest.permission.RECORD_AUDIO)
            },
            onStop = vm.voiceFill::stopRecording,
            onCancelRecording = vm.voiceFill::cancelRecording,
            onAddStatement = vm.voiceFill::addStatement,
            onFill = vm.voiceFill::fill,
            onReview = vm.voiceFill::review,
            onApply = vm.voiceFill::applyReview,
            onApplyAll = vm::applyAllVoiceFills,
            onCancel = vm.voiceFill::cancel,
            onAcceptDisclosure = vm.voiceFill::acceptDisclosure,
            onInstallModel = { vm.voiceFill.cancel(); onOpenModels() },
            onChooseProvider = { vm.voiceFill.cancel(); onOpenProviders() },
            onDictate = vm::voiceFillDictate,
            onUndo = vm::voiceFillUndo,
            onSwapParents = vm.voiceFill::swapParents,
            onSpeakTheRest = vm.voiceFill::speakTheRest,
        ),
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfEditorContent(
    ui: EditorUi,
    actions: EditorActions,
    initialField: FormField? = null,
    /** The signature pad. Replaceable, because Ink's native library does not load in JVM tests. */
    signaturePad: @Composable (suggestedName: String, onSave: (String, NormalizedSignature) -> Unit, onCancel: () -> Unit) -> Unit =
        { name, onSave, onCancel -> SignaturePadHost(name, onSave, onCancel) },
) {
    var editingKey by rememberSaveable { mutableStateOf(initialField?.let { "${it.page}:${it.index}" }) }
    val editingField = editingKey?.let { key ->
        ui.fields.values.flatten().firstOrNull { "${it.page}:${it.index}" == key } ?: initialField?.takeIf { "${it.page}:${it.index}" == key }
    }
    val controller = remember { ViewerController(LazyListState(), ui.view) }
    controller.sizes = ui.pageSizes
    controller.gapPx = with(LocalDensity.current) { PAGE_GAP.toPx() }
    controller.onPosition = actions.onView

    val snackbar = remember { SnackbarHostState() }
    val hint = stringResource(
        when (ui.support) {
            FormSupport.NO_FORM -> R.string.pdf_hint_no_form
            FormSupport.FIELDS -> R.string.pdf_hint_fields
            FormSupport.XFA -> R.string.pdf_hint_xfa
            FormSupport.DEVICE_TOO_OLD -> R.string.pdf_hint_old_android
        },
    )
    val keepHint = stringResource(R.string.pdf_tool_keep_hint)
    val keptHint = stringResource(R.string.pdf_tool_kept_hint)
    val statusText = ui.status?.let { if (ui.statusDetail != null) stringResource(it, ui.statusDetail) else stringResource(it) }
    var hintShown by rememberSaveable { mutableStateOf(false) }
    // The usage hint is shown once per editor, as a snackbar that does not take page space. The menu shows it again.
    LaunchedEffect(Unit) {
        if (ui.showHint && !hintShown) {
            hintShown = true
            snackbar.showSnackbar("$hint $keepHint", withDismissAction = true, duration = SnackbarDuration.Long)
        }
    }
    LaunchedEffect(statusText) {
        if (statusText != null) {
            snackbar.showSnackbar(statusText, duration = SnackbarDuration.Short)
            actions.onStatusShown()
        }
    }
    LaunchedEffect(ui.toolKept) {
        if (ui.toolKept) snackbar.showSnackbar(keptHint, duration = SnackbarDuration.Short)
    }
    val penHintText = stringResource(R.string.pdf_pen_hint)
    LaunchedEffect(ui.penHint) {
        if (ui.penHint) {
            actions.onPenHintShown()
            snackbar.showSnackbar(penHintText, withDismissAction = true, duration = SnackbarDuration.Long)
        }
    }
    var tipsRequest by remember { mutableIntStateOf(0) }
    LaunchedEffect(tipsRequest) {
        if (tipsRequest > 0) snackbar.showSnackbar("$hint $keepHint", withDismissAction = true, duration = SnackbarDuration.Long)
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val fontScale = LocalDensity.current.fontScale
        val layout = layoutClassFor(maxWidth.value, maxHeight.value, fontScale)
        val chrome = !ui.immersive
        val windowHeight = maxHeight.value
        Scaffold(
            topBar = { if (chrome) EditorTopBar(ui, actions, controller, onTips = { tipsRequest++ }) },
            bottomBar = { if (chrome && layout == EditorLayoutClass.PORTRAIT_COMPACT) ToolStrip(ui, actions) },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            Row(Modifier.fillMaxSize().padding(padding)) {
                if (chrome && layout == EditorLayoutClass.LANDSCAPE_RAIL) ToolRail(ui, actions, fontScale, windowHeight - EditorChrome.TOP_BAR_DP)
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    Pages(ui, actions, controller, onField = { field ->
                        when (field.kind) {
                            FieldKind.CHECKBOX, FieldKind.RADIO -> actions.onField(field, FormChange.Toggle)
                            FieldKind.TEXT, FieldKind.CHOICE -> editingKey = "${field.page}:${field.index}"
                            FieldKind.UNSUPPORTED -> Unit
                        }
                    })
                    PageOverlays(ui, actions, controller, compactNavigator = layout == EditorLayoutClass.PORTRAIT_COMPACT)
                    if (ui.tool == PdfTool.PEN) PenToolbar(ui.pen, actions.onPen, Modifier.align(Alignment.TopCenter).padding(8.dp))
                    if (ui.immersive) {
                        Surface(
                            shape = CircleShape, tonalElevation = 3.dp, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                        ) {
                            IconButton(onClick = actions.onImmersive) {
                                Icon(PdfIcons.FullscreenExit, stringResource(R.string.pdf_fullscreen_exit))
                            }
                        }
                    }
                }
            }
        }
        SignatureScreens(ui, actions, signaturePad)
        if (ui.dictationOpen) DictationSheet(ui.dictation, actions.onDictationStart, actions.onDictationStop, actions.onDictationCancel)
        VoiceFillHost(ui.voiceFill, ui.voiceDictation, actions.voice)
        ui.profileWho?.let { who ->
            ProfileWhoDialog(who.people, who.initial, actions.onProfileChosen, actions.onOpenProfile, actions.onProfileCancel)
        }
    }

    val textId = ui.editingTextId
    val textItem = ui.items.firstOrNull { it.id == textId } as? TextItem
    if (textItem != null) {
        var text by rememberSaveable(textItem.id) { mutableStateOf(textItem.text) }
        // A dictated text goes after what is typed, so the user sees it and can edit it before confirming.
        val dictated = ui.dictatedText
        LaunchedEffect(dictated) {
            if (dictated != null) {
                text = if (text.isBlank()) dictated else text.trimEnd() + " " + dictated
                actions.onDictatedTextTaken()
            }
        }
        val dictateLabel = stringResource(R.string.pdf_dictation_in_field)
        AlertDialog(
            onDismissRequest = { actions.onCommitText(textItem.id, textItem.text) },
            title = { Text(stringResource(R.string.pdf_text_dialog_title)) },
            text = {
                OutlinedTextField(
                    text, { text = it }, label = { Text(stringResource(R.string.pdf_text_label)) }, modifier = Modifier.fillMaxWidth(),
                    trailingIcon = {
                        IconButton(onClick = { actions.onDictateField(textItem.id) }) { Icon(PdfIcons.Mic, dictateLabel) }
                    },
                )
            },
            confirmButton = { TextButton(onClick = { actions.onCommitText(textItem.id, text) }) { Text(stringResource(R.string.pdf_ok)) } },
            dismissButton = { TextButton(onClick = { actions.onCommitText(textItem.id, textItem.text) }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    editingField?.let { field ->
        FieldDialog(field, onDismiss = { editingKey = null }, onChange = { change ->
            editingKey = null
            actions.onField(field, change)
        })
    }
}

/** The chooser, the pad and the manager, over the editor. */
@Composable
private fun SignatureScreens(
    ui: EditorUi,
    actions: EditorActions,
    pad: @Composable (String, (String, NormalizedSignature) -> Unit, () -> Unit) -> Unit,
) {
    // Back goes to the list when there is one, else to the page.
    val back = { actions.onSignatureScreen(if (ui.signatures.isEmpty()) SignatureScreen.NONE else SignatureScreen.CHOOSER) }
    when (ui.signatureScreen) {
        SignatureScreen.NONE -> Unit
        SignatureScreen.CHOOSER -> SignatureChooserDialog(
            ui.signatures,
            onChoose = actions.onSignatureChoose,
            onNew = { actions.onSignatureScreen(SignatureScreen.PAD) },
            onManage = { actions.onSignatureScreen(SignatureScreen.MANAGER) },
            onDismiss = { actions.onSignatureScreen(SignatureScreen.NONE) },
        )
        SignatureScreen.PAD -> Surface(Modifier.fillMaxSize()) {
            val suggested = SignatureGeometry.suggestName(
                ui.signatures.map { it.name },
                listOf(stringResource(R.string.pdf_signature_default_name), stringResource(R.string.pdf_signature_initials_name)),
            )
            pad(suggested, actions.onSignatureSave, back)
        }
        SignatureScreen.MANAGER -> {
            BackHandler(onBack = back)
            Surface(Modifier.fillMaxSize()) {
                SignatureManagerScreen(
                    ui.signatures,
                    onBack = back,
                    onNew = { actions.onSignatureScreen(SignatureScreen.PAD) },
                    onRename = actions.onSignatureRename,
                    onDelete = actions.onSignatureDelete,
                )
            }
        }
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

private val TOOLS = listOf(
    Triple(PdfTool.TEXT, R.string.pdf_tool_text, PdfIcons.Text),
    Triple(PdfTool.DATE, R.string.pdf_tool_date, PdfIcons.Date),
    Triple(PdfTool.TICK, R.string.pdf_tool_tick, PdfIcons.Tick),
    Triple(PdfTool.CROSS, R.string.pdf_tool_cross, PdfIcons.Cross),
    Triple(PdfTool.SIGNATURE, R.string.pdf_tool_signature, PdfIcons.Signature),
    Triple(PdfTool.PEN, R.string.pdf_tool_pen, PdfIcons.Pen),
    Triple(PdfTool.DICTATE, R.string.pdf_tool_dictate, PdfIcons.Mic),
)

/** Slim top bar: back, title, undo, redo and the overflow menu (save, share, full screen, zoom). */
@Composable
private fun EditorTopBar(ui: EditorUi, actions: EditorActions, controller: ViewerController, onTips: () -> Unit) {
    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .height(EditorChrome.TOP_BAR_DP.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = actions.onBack) { Icon(PdfIcons.Back, stringResource(R.string.action_back)) }
            Text(ui.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = actions.onUndo, enabled = ui.canUndo) { Icon(PdfIcons.Undo, stringResource(R.string.pdf_undo)) }
            IconButton(onClick = actions.onRedo, enabled = ui.canRedo) { Icon(PdfIcons.Redo, stringResource(R.string.pdf_redo)) }
            var open by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { open = true }) { Icon(PdfIcons.More, stringResource(R.string.pdf_more)) }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    val close = { open = false }
                    MenuEntry(R.string.vf_entry, !ui.busy && ui.voiceFill == VoiceFillState.Idle, close, actions.onVoiceFill)
                    MenuEntry(R.string.profile_fill_entry, !ui.busy && ui.voiceFill == VoiceFillState.Idle, close, actions.onProfileFill)
                    HorizontalDivider()
                    MenuEntry(R.string.pdf_save_copy, !ui.busy, close, actions.onSaveCopy)
                    MenuEntry(R.string.pdf_share, !ui.busy, close, actions.onShare)
                    MenuEntry(R.string.pdf_save_as, !ui.busy, close, actions.onSaveAs)
                    HorizontalDivider()
                    MenuEntry(R.string.pdf_fullscreen, true, close, actions.onImmersive)
                    MenuEntry(R.string.pdf_zoom_in, controller.zoom < ViewerMath.MAX_ZOOM, close) { controller.zoomCentered(controller.zoom + 0.5f) }
                    MenuEntry(R.string.pdf_zoom_out, controller.zoom > ViewerMath.MIN_ZOOM, close) { controller.zoomCentered(controller.zoom - 0.5f) }
                    MenuEntry(R.string.pdf_tips, true, close, onTips)
                }
            }
        }
    }
}

@Composable
private fun MenuEntry(label: Int, enabled: Boolean, close: () -> Unit, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(stringResource(label)) }, enabled = enabled, onClick = { close(); onClick() })
}

/** The tools in a row under the page, for portrait. */
@Composable
private fun ToolStrip(ui: EditorUi, actions: EditorActions) {
    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            TOOLS.forEach { (tool, label, icon) -> ToolButton(ui, actions, tool, label, icon) }
        }
    }
}

/** The tools on the left, for landscape: one column, or two when the window is too short for one. */
@Composable
private fun ToolRail(ui: EditorUi, actions: EditorActions, fontScale: Float, availableHeightDp: Float) {
    // The extra button is taller than a tool: it has up to three lines of label.
    val columns = railColumns(availableHeightDp, fontScale, TOOLS.size + 4)
    Surface(tonalElevation = 3.dp) {
        Row(
            Modifier.width((railWidthDp(fontScale) * columns).dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            val chunks = TOOLS.chunked((TOOLS.size + columns - 1) / columns)
            chunks.forEachIndexed { i, column ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    column.forEach { (tool, label, icon) -> ToolButton(ui, actions, tool, label, icon) }
                    if (i == chunks.lastIndex) {
                        VoiceFillRailButton(ui, actions, R.string.vf_entry, PdfIcons.Mic, actions.onVoiceFill)
                        VoiceFillRailButton(ui, actions, R.string.profile_fill_entry, PdfIcons.Person, actions.onProfileFill)
                    }
                }
            }
        }
    }
}

/** "Remplir en parlant" and "Remplir avec mes informations" in the rail. A label is longer than a tool's, so it wraps on up to three lines. */
@Composable
private fun VoiceFillRailButton(ui: EditorUi, actions: EditorActions, label: Int, icon: ImageVector, onClick: () -> Unit) {
    val enabled = !ui.busy && ui.voiceFill == VoiceFillState.Idle
    Column(
        Modifier.defaultMinSize(minWidth = 52.dp, minHeight = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(24.dp), tint = if (enabled) LocalContentColor.current else LocalContentColor.current.copy(alpha = 0.4f))
        Text(stringResource(label), style = MaterialTheme.typography.labelSmall, maxLines = 3, textAlign = TextAlign.Center)
    }
}

/**
 * An icon with a short label. A tap arms the tool for one placement or disarms it, a long press arms it and keeps it
 * armed after each placement (shown by a thicker border).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ToolButton(ui: EditorUi, actions: EditorActions, tool: PdfTool, label: Int, icon: ImageVector) {
    val selected = ui.tool == tool
    val kept = selected && ui.toolKept
    val text = stringResource(label)
    val keptLabel = stringResource(R.string.pdf_tool_kept_description, text)
    val shape = RoundedCornerShape(12.dp)
    val color = MaterialTheme.colorScheme
    Column(
        Modifier.defaultMinSize(minWidth = 52.dp, minHeight = 48.dp)
            .clip(shape)
            .background(if (selected) color.secondaryContainer else Color.Transparent)
            .then(if (kept) Modifier.border(2.dp, color.primary, shape) else Modifier)
            .combinedClickable(role = Role.Button, onClick = { actions.onTool(tool) }, onLongClick = { actions.onToolKeep(tool) })
            .semantics(mergeDescendants = true) {
                this.selected = selected
                if (kept) contentDescription = keptLabel
            }
            .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(24.dp))
        Text(text, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

/** Things drawn over the page: the bar of the selected item, the nudge buttons and the page indicator. */
@Composable
private fun BoxScope.PageOverlays(ui: EditorUi, actions: EditorActions, controller: ViewerController, compactNavigator: Boolean) {
    val selected = ui.items.firstOrNull { it.id == ui.selectedId }
    if (selected != null) {
        val b = OverlayPainter.bounds(selected)
        val pad = with(LocalDensity.current) { 3.dp.toPx() }
        val rect = controller.pageRectToViewport(selected.page, b.left, b.top, b.right, b.bottom)?.inflate(pad)
        if (rect != null && rect.bottom > 0f && rect.top < controller.viewportH) {
            FloatingItemBar(rect, selected, actions)
        }
        Surface(
            shape = RoundedCornerShape(24.dp), tonalElevation = 3.dp, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
        ) {
            NudgeControls(onBegin = actions.onBeginMove, onStep = { dx, dy -> actions.onMove(selected.id, dx, dy) }, showLabel = false)
        }
    }
    if (ui.pageSizes.isNotEmpty()) {
        // With an item selected the nudge buttons take the bottom right, so the indicator shrinks to the page number.
        val indicatorOnly = selected != null && compactNavigator
        Surface(
            shape = RoundedCornerShape(24.dp), tonalElevation = 3.dp, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
            modifier = Modifier.align(if (selected != null) Alignment.BottomStart else Alignment.BottomCenter).padding(8.dp),
        ) {
            if (indicatorOnly) {
                Text(
                    stringResource(R.string.pdf_page_indicator, controller.currentPage + 1, ui.pageSizes.size),
                    style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                )
            } else {
                PageNavigator(controller, ui.pageSizes.size, Modifier.padding(horizontal = 4.dp), showSlider = ui.pageSizes.size > 3)
            }
        }
    }
}

/** Smaller, larger, edit (text) and delete, next to the selected item. Shown only while an item is selected. */
@Composable
private fun FloatingItemBar(anchor: Rect, item: OverlayItem, actions: EditorActions) {
    val density = LocalDensity.current
    val gap = with(density) { 8.dp.toPx() }
    val margin = with(density) { 8.dp.toPx() }
    Layout(
        content = {
            Surface(shape = RoundedCornerShape(24.dp), tonalElevation = 6.dp, shadowElevation = 4.dp) {
                Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    val step = if (item is SignatureItem) 10f else 2f
                    IconButton(onClick = { actions.onResize(item.id, -step) }) { Icon(PdfIcons.Remove, stringResource(R.string.pdf_size_smaller)) }
                    if (item is TextItem) {
                        val size = item.size.roundToInt()
                        val sizeLabel = stringResource(R.string.pdf_size_value, size)
                        Text(
                            size.toString(), style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.semantics { contentDescription = sizeLabel },
                        )
                    }
                    IconButton(onClick = { actions.onResize(item.id, step) }) { Icon(PdfIcons.Add, stringResource(R.string.pdf_size_larger)) }
                    if (item is SignatureItem) {
                        SignatureInk.entries.forEach { ink ->
                            InkDot(ink, selected = item.ink == ink, onClick = { actions.onSignatureInk(item.id, ink) })
                        }
                    }
                    if (item is TextItem) {
                        IconButton(onClick = { actions.onEditText(item.id) }) { Icon(PdfIcons.Edit, stringResource(R.string.action_edit)) }
                    }
                    IconButton(onClick = { actions.onDelete(item.id) }) { Icon(PdfIcons.Delete, stringResource(R.string.action_delete)) }
                }
            }
        },
        modifier = Modifier.fillMaxSize(),
    ) { measurables, constraints ->
        val bar = measurables.single().measure(constraints.copy(minWidth = 0, minHeight = 0))
        val at = floatingBarPlacement(
            anchor.left, anchor.top, anchor.right, anchor.bottom,
            bar.width.toFloat(), bar.height.toFloat(), constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat(), gap, margin,
        )
        layout(constraints.maxWidth, constraints.maxHeight) { bar.place(at.x.roundToInt(), at.y.roundToInt()) }
    }
}

/** A round color button for the ink of a signature. */
@Composable
private fun InkDot(ink: SignatureInk, selected: Boolean, onClick: () -> Unit) {
    val label = stringResource(if (ink == SignatureInk.BLUE) R.string.pdf_signature_color_blue else R.string.pdf_signature_color_black)
    val primary = MaterialTheme.colorScheme.primary
    Box(
        Modifier.size(48.dp).clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = label; this.selected = selected },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(26.dp).background(Color(ink.argb), CircleShape)
                .border(if (selected) 3.dp else 1.dp, if (selected) primary else Color.Gray, CircleShape),
        )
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
    // Strokes are not selectable: a tap on one would hide the form field under it. The eraser removes them.
    val items by rememberUpdatedState(ui.items.filterNot { it is PenStrokeItem })
    val tool by rememberUpdatedState(ui.tool)
    val selectedId by rememberUpdatedState(ui.selectedId)
    val fields by rememberUpdatedState(ui.fields)
    val callbacks = ViewerCallbacks(
        onSelectedItem = { t ->
            val selected = items.firstOrNull { it.id == selectedId }
            selected != null && ViewerMath.hitTest(listOf(selected), t.page, t.x, t.y, t.pxPerPt, density) != null
        },
        onHandle = { t ->
            val selected = items.firstOrNull { it.id == selectedId } as? SignatureItem
            selected != null && selected.page == t.page && SignatureGeometry.hitsHandle(selected, t.x, t.y, t.pxPerPt, density)
        },
        onResizeDrag = { dx, dy -> selectedId?.let { actions.onResizeHandle(it, dx, dy) } },
        canPinchItem = { items.firstOrNull { it.id == selectedId } is SignatureItem },
        onPinchItem = { factor -> selectedId?.let { actions.onPinchItem(it, factor) } },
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
        penArmed = { tool == PdfTool.PEN },
        onPenDown = { t -> actions.onPenDown(t.page, t.x, t.y, t.pxPerPt, density) },
        onPenMove = { t -> actions.onPenMove(t.x, t.y, t.pxPerPt, density) },
        onPenEnd = actions.onPenEnd,
        onPenCancel = actions.onPenCancel,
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
    val signatures by rememberUpdatedState(ui.signatures)
    val draft by rememberUpdatedState(ui.draft)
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
                OverlayPainter.draw(drawContext.canvas.nativeCanvas, pageItems, scale, signatures = { id -> signatures.firstOrNull { it.id == id } })
                draft?.takeIf { it.page == index }?.let { OverlayPainter.draw(drawContext.canvas.nativeCanvas, listOf(it), scale) }
                pageItems.firstOrNull { it.id == ui.selectedId }?.let { selected ->
                    val b = OverlayPainter.bounds(selected)
                    val pad = 3f * density.density
                    drawRect(
                        primary,
                        Offset(b.left * scale - pad, b.top * scale - pad),
                        Size(b.width * scale + 2 * pad, b.height * scale + 2 * pad),
                        style = Stroke(width = 1.5f * density.density),
                    )
                    if (selected is SignatureItem) {
                        // The resize handle at the bottom right corner.
                        val center = Offset(b.right * scale, b.bottom * scale)
                        drawCircle(Color.White, 9f * density.density, center)
                        drawCircle(primary, 7f * density.density, center)
                    }
                }
            },
    ) {
        bitmap?.let { Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize()) }
    }
}
