package dev.pfongkye.ideas.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import dev.pfongkye.ideas.pdf.ViewerMath
import dev.pfongkye.ideas.pdf.ViewerMath.ViewPosition
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.pdf.DEFAULT_MARK_SIZE
import dev.pfongkye.ideas.pdf.DEFAULT_TEXT_SIZE
import dev.pfongkye.ideas.pdf.FormChange
import dev.pfongkye.ideas.pdf.FormField
import dev.pfongkye.ideas.pdf.MarkItem
import dev.pfongkye.ideas.pdf.MarkKind
import dev.pfongkye.ideas.pdf.OverlayItem
import dev.pfongkye.ideas.pdf.PageSize
import dev.pfongkye.ideas.pdf.PenGeometry
import dev.pfongkye.ideas.pdf.PenSettings
import dev.pfongkye.ideas.pdf.PenStrokeItem
import dev.pfongkye.ideas.pdf.PdfApiGate
import dev.pfongkye.ideas.pdf.PdfEditorSession
import dev.pfongkye.ideas.pdf.MissingSignatureException
import dev.pfongkye.ideas.pdf.NormalizedSignature
import dev.pfongkye.ideas.pdf.PdfSharing
import dev.pfongkye.ideas.pdf.Signature
import dev.pfongkye.ideas.pdf.SignatureGeometry
import dev.pfongkye.ideas.pdf.SignatureInk
import dev.pfongkye.ideas.pdf.SignatureItem
import dev.pfongkye.ideas.pdf.PlatformPdfEngine
import dev.pfongkye.ideas.pdf.TextItem
import dev.pfongkye.ideas.capture.RecorderState
import dev.pfongkye.ideas.capture.VoiceRecorder
import dev.pfongkye.ideas.pdf.voice.ApplyReport
import dev.pfongkye.ideas.pdf.voice.DictationPlacement
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.pdf.voice.DisclosureStore
import dev.pfongkye.ideas.pdf.voice.FillApplier
import dev.pfongkye.ideas.pdf.voice.FillTarget
import dev.pfongkye.ideas.pdf.voice.ReviewAction
import dev.pfongkye.ideas.pdf.voice.ReviewItem
import dev.pfongkye.ideas.pdf.voice.TargetExtractor
import dev.pfongkye.ideas.pdf.voice.VoiceFillFlow
import dev.pfongkye.ideas.pdf.voice.DictationState
import dev.pfongkye.ideas.pdf.voice.DictationTarget
import dev.pfongkye.ideas.pdf.formatFrenchDate
import dev.pfongkye.ideas.pdf.newOverlayId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Which signature screen is open over the editor. */
enum class SignatureScreen { NONE, CHOOSER, PAD, MANAGER }

/**
 * What a tap on the page does. [SELECT] selects items and opens form fields; the others place something.
 * [SIGNATURE] places the chosen saved signature. [DICTATE] opens the dictation sheet for the tapped place. [PEN] draws freehand: one finger draws or erases, two fingers scroll and zoom, see the pen functions below.
 */
enum class PdfTool { SELECT, TEXT, DATE, TICK, CROSS, SIGNATURE, PEN, DICTATE }

/** The people offered by "Pour qui ?" and the order proposed. Names and roles only. */
class ProfileWho(val people: List<dev.pfongkye.ideas.profile.PersonLine>, val initial: List<String>)

internal fun personTypeLabel(type: dev.pfongkye.ideas.profile.PersonType) = when (type) {
    dev.pfongkye.ideas.profile.PersonType.ME -> R.string.profile_type_me
    dev.pfongkye.ideas.profile.PersonType.PARTNER -> R.string.profile_type_partner
    dev.pfongkye.ideas.profile.PersonType.CHILD -> R.string.profile_type_child
    dev.pfongkye.ideas.profile.PersonType.OTHER -> R.string.profile_type_other
}

/** State of the editor of one PDF. The session is created off the main thread. */
class PdfEditorViewModel(
    application: Application,
    private val documentId: String,
    private val saved: SavedStateHandle = SavedStateHandle(),
) : AndroidViewModel(application) {
    private val container = (application as IdeasApp).container
    private val store = container.pdfStore

    var session by mutableStateOf<PdfEditorSession?>(null)
        private set
    var openFailed by mutableStateOf(false)
        private set
    var title by mutableStateOf("")
        private set
    var pageSizes by mutableStateOf<List<PageSize>>(emptyList())
        private set

    var tool by mutableStateOf(PdfTool.SELECT)
    /** The tool was armed with a long press and stays armed after placing an item. */
    var toolKept by mutableStateOf(false)
        private set
    var selectedId by mutableStateOf<String?>(null)
    /** The text item whose text is being edited in a dialog. */
    var editingTextId by mutableStateOf<String?>(null)
    /**
     * Zoom, pan and page of the viewer. It lives in the view model (rotation) and in the saved state (process death),
     * in units that do not depend on the screen size. Not Compose state: the viewer owns the live value.
     */
    var view: ViewPosition
        get() = ViewPosition(
            saved[KEY_ZOOM] ?: 1f, saved[KEY_PAN] ?: 0f, saved[KEY_PAGE] ?: 0, saved[KEY_PAGE_FRACTION] ?: 0f,
        )
        set(v) {
            saved[KEY_ZOOM] = v.zoom
            saved[KEY_PAN] = v.panFraction
            saved[KEY_PAGE] = v.page
            saved[KEY_PAGE_FRACTION] = v.pageFraction
        }
    /** Full screen: the top bar and the tool strip are hidden. Kept in the saved state like the view position. */
    var immersive by mutableStateOf(saved[KEY_IMMERSIVE] ?: false)
        private set
    /** The saved signatures, for the chooser, the manager and the preview. The strokes stay in the private store. */
    var signatures by mutableStateOf<List<Signature>>(emptyList())
        private set
    var signatureScreen by mutableStateOf(SignatureScreen.NONE)
        private set
    /** The signature the Signature tool places. */
    var activeSignatureId by mutableStateOf<String?>(null)
        private set
    /** Width, color and eraser of the pen. */
    var pen by mutableStateOf(PenSettings())
        private set
    /** The stroke being drawn, not yet in the overlay. Null when no finger is drawing. */
    var draft by mutableStateOf<PenStrokeItem?>(null)
        private set
    /** The one-time pen hint is due: set when the pen is armed for the first time. */
    var penHint by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    /** Fills the placeholder of [status] when it has one, for example the name of a missing signature. */
    var statusDetail by mutableStateOf<String?>(null)
        private set
    /** A short message for the snackbar: a string resource. Cleared once shown. */
    var status by mutableStateOf<Int?>(null)
        private set
    val fields = mutableStateMapOf<Int, List<FormField>>()

    private val cache = object : LruCache<String, Bitmap>(CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    private val signatureStore = container.signatureStore

    /** The microphone and the transcription of a dictation. Cancelled, with its temporary audio, when the editor closes. */
    val dictation = container.newDictationRunner(viewModelScope, VoiceRecorder(application))

    /** Where the dictation in progress will put its text. Not null while the dictation sheet is open. */
    var dictationTarget by mutableStateOf<DictationTarget?>(null)
        private set

    /** A dictated text for the open text dialog, until the dialog has taken it. */
    var dictatedText by mutableStateOf<String?>(null)
        private set

    init {
        viewModelScope.launch {
            dictation.state.collect { state -> if (state is DictationState.Done) dictated(state.text) }
        }
        viewModelScope.launch { signatures = withContext(Dispatchers.IO) { signatureStore.list() } }
        viewModelScope.launch {
            try {
                val created = withContext(Dispatchers.IO) {
                    val meta = store.get(documentId) ?: error("missing document")
                    val gate = PdfApiGate.forDevice()
                    val engine = PlatformPdfEngine(store.original(documentId), gate)
                    PdfEditorSession(
                        meta, store, engine, gate, viewModelScope,
                        openEngine = { PlatformPdfEngine(it, gate) },
                        signatures = signatureStore,
                    ).also { it.restore() }
                }
                title = created.meta.name
                pageSizes = List(created.engine.pageCount) { created.engine.pageSize(it) }
                session = created
            } catch (e: Exception) {
                openFailed = true
            }
        }
    }

    private val prefs = application.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The last text size the user chose, or null before the first time. */
    private var lastTextSize: Float?
        get() = if (prefs.contains(KEY_TEXT_SIZE)) prefs.getFloat(KEY_TEXT_SIZE, DEFAULT_TEXT_SIZE) else null
        set(value) {
            if (value != null) prefs.edit().putFloat(KEY_TEXT_SIZE, value).apply()
        }

    // Voice filling

    /**
     * "Remplir en parlant". It has its own microphone and transcription, apart from [dictation], and nothing it holds is
     * written anywhere: audio is a temporary file, the statements and values are in memory. Cancelled when the editor closes.
     */
    val voiceFill = VoiceFillFlow(
        scope = viewModelScope,
        dictation = container.newDictationRunner(viewModelScope, VoiceRecorder(application), folder = "dictation-voicefill"),
        readiness = container::formFillingReadiness,
        disclosure = object : DisclosureStore {
            override fun seen(provider: Provider) = prefs.getBoolean(KEY_VOICE_NOTICE_SEEN + "_" + provider.name, false)
            override fun markSeen(provider: Provider) = prefs.edit().putBoolean(KEY_VOICE_NOTICE_SEEN + "_" + provider.name, true).apply()
        },
        extract = { withContext(Dispatchers.IO) { TargetExtractor.extract(checkNotNull(session).engine) } },
        filler = container::formFiller,
        apply = ::applyVoiceFill,
        language = { container.settings.speechLanguageTag },
        profile = {
            // The lock gate must be open (see requestProfileFill): a closed gate reads nothing.
            if (!container.profileLock.isOpen()) null else withContext(Dispatchers.IO) { (container.profileStore.load() as? dev.pfongkye.ideas.profile.ProfileLoad.Loaded)?.profile?.takeIf { it.people.isNotEmpty() } }
        },
        matcher = dev.pfongkye.ideas.profile.ProfileMatcher(
            dev.pfongkye.ideas.profile.StandardFields.load(application),
            english = java.util.Locale.getDefault().language == "en",
        ),
    )

    /** "Pour qui ?" is open: the people of the saved details (names and roles) and the order proposed. */
    var profileWho by mutableStateOf<ProfileWho?>(null)
        private set

    /**
     * The entry "Remplir avec mes informations". Asks for the lock first when it is on, then opens "Pour qui ?" with the
     * people of the saved details. Not while a voice note is being recorded: the microphone is taken.
     */
    fun requestProfileFill(auth: dev.pfongkye.ideas.profile.ProfileAuthenticator) {
        if (session == null || voiceFill.state.value != dev.pfongkye.ideas.pdf.voice.VoiceFillState.Idle) return
        viewModelScope.launch {
            if (container.profileLock.ensureOpen(auth) != dev.pfongkye.ideas.profile.AuthResult.OK) {
                status = R.string.profile_locked_status
                return@launch
            }
            val saved = withContext(Dispatchers.IO) { (container.profileStore.load() as? dev.pfongkye.ideas.profile.ProfileLoad.Loaded)?.profile }
                ?: dev.pfongkye.ideas.profile.Profile.EMPTY
            val fallback = { type: dev.pfongkye.ideas.profile.PersonType -> getApplication<Application>().getString(personTypeLabel(type)) }
            val selection = dev.pfongkye.ideas.profile.WhoSelection.default(saved, fallback)
            profileWho = ProfileWho(selection.people, selection.order)
        }
    }

    /** "Remplir le formulaire" in "Pour qui ?": asks for the lock again if the short window has run out, then starts. */
    fun chooseProfile(choice: dev.pfongkye.ideas.profile.ProfileChoice, auth: dev.pfongkye.ideas.profile.ProfileAuthenticator) {
        viewModelScope.launch {
            if (container.profileLock.ensureOpen(auth) != dev.pfongkye.ideas.profile.AuthResult.OK) {
                status = R.string.profile_locked_status
                return@launch
            }
            profileWho = null
            beginProfileFill(choice)
        }
    }

    fun cancelProfileChoice() {
        profileWho = null
    }

    /** "Remplir avec mes informations": no model, no network. The review follows, then [VoiceFillFlow.speakTheRest] if wanted. */
    fun beginProfileFill(choice: dev.pfongkye.ideas.profile.ProfileChoice? = null) {
        if (session == null) return
        tool = PdfTool.SELECT
        voiceFill.beginProfile(choice)
    }

    /** The menu entry. Not while a voice note is being recorded: the microphone is taken. */
    fun beginVoiceFill() {
        if (session == null) return
        if (RecorderState.state.value.recording) {
            status = R.string.pdf_dictation_busy_recorder
            return
        }
        tool = PdfTool.SELECT
        voiceFill.begin()
    }

    /** "Tout appliquer": every proposed value is accepted, then applied. */
    fun applyAllVoiceFills() {
        voiceFill.review(ReviewAction.AcceptAll)
        voiceFill.applyReview()
    }

    /** The PDF has no readable text: leaves the flow and arms the Dictate tool, as the message offers. */
    fun voiceFillDictate() {
        voiceFill.cancel()
        toggleTool(PdfTool.DICTATE)
    }

    /** One undo takes away every text and tick that the voice filling put on the page. Edits of form fields are not undone: the result sheet says so. */
    fun voiceFillUndo() {
        undo()
        voiceFill.dismiss()
    }

    private suspend fun applyVoiceFill(items: List<ReviewItem>, targets: List<FillTarget>): ApplyReport {
        val s = checkNotNull(session)
        val applier = FillApplier(
            overlay = s.overlay,
            pageSize = { pageSizes[it] },
            fields = s::fields,
            applyField = s::applyField,
            textSize = { ViewerMath.newTextSize(lastTextSize) },
        )
        val report = applier.apply(items, targets)
        items.map { it.page }.distinct().forEach { fields[it] = s.fields(it) }
        changed()
        return report
    }

    private fun armedPen() {
        if (tool == PdfTool.PEN && !prefs.getBoolean(KEY_PEN_HINT_SHOWN, false)) penHint = true
    }

    /** The pen hint was shown: it is not shown again. */
    fun penHintShown() {
        penHint = false
        prefs.edit().putBoolean(KEY_PEN_HINT_SHOWN, true).apply()
    }

    fun changePen(settings: PenSettings) {
        pen = settings
    }

    // Pen

    /** A finger went down with the pen armed: starts a stroke, or erases the stroke under it. */
    fun penDown(page: Int, xPts: Float, yPts: Float, pxPerPt: Float, density: Float) {
        selectedId = null
        if (pen.eraser) {
            penErase(page, xPts, yPts, pxPerPt, density)
            return
        }
        val size = pageSizes.getOrNull(page) ?: return
        draft = PenStrokeItem(
            newOverlayId(), page, PenGeometry.withPoint(emptyList(), xPts, yPts, size), pen.color, pen.width.points,
        )
    }

    fun penMove(xPts: Float, yPts: Float, pxPerPt: Float, density: Float) {
        if (pen.eraser) {
            val page = lastErasePage ?: return
            penErase(page, xPts, yPts, pxPerPt, density)
            return
        }
        val d = draft ?: return
        val size = pageSizes.getOrNull(d.page) ?: return
        val points = PenGeometry.withPoint(d.points, xPts, yPts, size)
        if (points !== d.points) draft = d.copy(points = points)
    }

    private var lastErasePage: Int? = null

    private fun penErase(page: Int, xPts: Float, yPts: Float, pxPerPt: Float, density: Float) {
        lastErasePage = page
        val s = session ?: return
        val hit = PenGeometry.hitStroke(s.overlay.items.value, page, xPts, yPts, PenGeometry.eraserTolerance(pxPerPt, density)) ?: return
        // One undo step per erased stroke.
        delete(hit.id)
    }

    /** The only finger lifted: the stroke becomes one undo step. */
    fun penEnd() {
        lastErasePage = null
        val d = draft ?: return
        draft = null
        val s = session ?: return
        if (d.points.size < 2) return
        s.overlay.add(d)
        changed()
    }

    /** A second finger arrived: the stroke is dropped, nothing is added. */
    fun penCancel() {
        lastErasePage = null
        draft = null
    }

    fun toggleImmersive() {
        immersive = !immersive
        saved[KEY_IMMERSIVE] = immersive
    }

    /** The snackbar showed the status. */
    fun statusShown() {
        status = null
        statusDetail = null
    }

    /** A tap on a tool button: arms it for one placement, or disarms it. */
    fun toggleTool(chosen: PdfTool) {
        toolKept = false
        if (chosen == PdfTool.DICTATE && tool != PdfTool.DICTATE) {
            // A selected text takes the dictation at once. Otherwise the tool waits for a tap on the page.
            val selected = item(selectedId) as? TextItem
            if (selected != null) {
                tool = PdfTool.SELECT
                openDictation(DictationTarget.Existing(selected.id))
                return
            }
            tool = PdfTool.DICTATE
            penCancel()
            status = R.string.pdf_dictate_hint
            return
        }
        if (chosen == PdfTool.SIGNATURE && tool != PdfTool.SIGNATURE) {
            // Nothing saved yet: go straight to the pad. Otherwise choose which signature to place.
            signatureScreen = if (signatures.isEmpty()) SignatureScreen.PAD else SignatureScreen.CHOOSER
            return
        }
        tool = if (tool == chosen) PdfTool.SELECT else chosen
        penCancel()
        armedPen()
    }

    /** A long press on a tool button: arms it and keeps it armed after each placement. */
    fun keepTool(chosen: PdfTool) {
        if (chosen == PdfTool.SIGNATURE) {
            toggleTool(chosen)
            return
        }
        tool = chosen
        toolKept = true
        penCancel()
        armedPen()
    }

    /** The picture of a page. Cached by page, width and the version that changes after a form edit. */
    suspend fun render(page: Int, widthPx: Int, version: Int): Bitmap {
        val key = "$page/$widthPx/$version"
        cache.get(key)?.let { return it }
        val bitmap = session!!.engine.render(page, widthPx)
        cache.put(key, bitmap)
        return bitmap
    }

    fun loadFields(page: Int) {
        val current = session ?: return
        viewModelScope.launch { fields[page] = current.fields(page) }
    }

    // Flat items

    private fun changed() = session?.scheduleSave()

    fun place(page: Int, xPts: Float, yPts: Float) {
        val s = session ?: return
        val placing = tool
        when (placing) {
            PdfTool.SELECT -> selectedId = null
            // Armed from the strip, nothing to place yet. The tool stays armed.
            PdfTool.PEN -> return
            PdfTool.SIGNATURE -> {
                val signature = signatures.firstOrNull { it.id == activeSignatureId }
                if (signature == null) {
                    signatureScreen = if (signatures.isEmpty()) SignatureScreen.PAD else SignatureScreen.CHOOSER
                    return
                }
                val width = SignatureGeometry.defaultWidth(signature.aspect)
                val height = SignatureGeometry.heightFor(width, signature.aspect)
                val at = SignatureGeometry.place(xPts, yPts, width, height, pageSizes.getOrElse(page) { PageSize(595f, 842f) })
                val item = SignatureItem(newOverlayId(), page, at.x, at.y, width, signature.id, signature.name, signature.aspect)
                s.overlay.add(item)
                selectedId = item.id
            }
            PdfTool.DICTATE -> openDictation(DictationTarget.NewAt(page, xPts, yPts))
            PdfTool.TEXT -> {
                val item = TextItem(newOverlayId(), page, xPts, yPts, ViewerMath.newTextSize(lastTextSize), "")
                s.overlay.add(item)
                selectedId = item.id
                editingTextId = item.id
            }
            PdfTool.DATE -> {
                val text = formatFrenchDate(LocalDate.now())
                val item = TextItem(newOverlayId(), page, xPts, yPts, ViewerMath.newTextSize(lastTextSize), text)
                s.overlay.add(item)
                selectedId = item.id
            }
            PdfTool.TICK, PdfTool.CROSS -> {
                val kind = if (placing == PdfTool.TICK) MarkKind.TICK else MarkKind.CROSS
                val item = MarkItem(newOverlayId(), page, xPts - DEFAULT_MARK_SIZE / 2, yPts - DEFAULT_MARK_SIZE / 2, DEFAULT_MARK_SIZE, kind)
                s.overlay.add(item)
                selectedId = item.id
            }
        }
        // Back to moving and scrolling, unless the tool was kept armed with a long press.
        if (placing != PdfTool.SELECT && !toolKept) tool = PdfTool.SELECT
        changed()
    }

    // Dictation

    /** Opens the dictation sheet for [target]. Not while a voice note is being recorded: the microphone is taken. */
    fun openDictation(target: DictationTarget) {
        if (RecorderState.state.value.recording) {
            status = R.string.pdf_dictation_busy_recorder
            return
        }
        dictation.reset()
        dictationTarget = target
    }

    /** The microphone permission is granted: starts recording. */
    fun dictationStart() = dictation.start()

    fun dictationStop() = dictation.stop()

    /** Closes the sheet. A recording or a transcription in progress is cancelled and its audio deleted. */
    fun dictationCancel() {
        dictation.cancel()
        dictationTarget = null
    }

    fun dictationPermissionDenied() {
        status = R.string.pdf_dictation_permission
    }

    /** Dictate into the text dialog of the item [id]. The words go to the dialog's field, so the user can edit them first. */
    fun dictateIntoField(id: String) = openDictation(DictationTarget.Field(id))

    fun dictatedTextTaken() {
        dictatedText = null
    }

    private fun dictated(text: String) {
        val target = dictationTarget ?: return
        dictationTarget = null
        dictation.reset()
        if (target is DictationTarget.Field) {
            dictatedText = text
            return
        }
        val s = session ?: return
        val id = DictationPlacement.place(s.overlay, target, text, ViewerMath.newTextSize(lastTextSize))
        if (id != null) selectedId = id
        changed()
    }

    fun item(id: String?): OverlayItem? = session?.overlay?.items?.value?.firstOrNull { it.id == id }

    fun beginMove() {
        session?.overlay?.checkpoint()
    }

    fun moveBy(id: String, dxPts: Float, dyPts: Float) {
        val s = session ?: return
        val current = item(id) ?: return
        s.overlay.replace(current.movedTo(current.x + dxPts, current.y + dyPts), record = false)
        changed()
    }

    fun resize(id: String, delta: Float) {
        val s = session ?: return
        val current = item(id) ?: return
        val resized = current.withSize(current.size + delta)
        s.overlay.replace(resized)
        if (resized is TextItem) lastTextSize = resized.size
        changed()
    }

    /** The resize handle at the bottom right corner moved by ([dx], [dy]) points. Call [beginMove] first. */
    fun resizeByHandle(id: String, dx: Float, dy: Float) {
        val s = session ?: return
        val current = item(id) as? SignatureItem ?: return
        val width = SignatureGeometry.widthAfterHandleDrag(current.size, current.aspect, dx, dy)
        s.overlay.replace(SignatureGeometry.resizedFromCorner(current, width), record = false)
        changed()
    }

    /** A pinch on the selected signature. Call [beginMove] first. */
    fun pinchSignature(id: String, factor: Float) {
        val s = session ?: return
        val current = item(id) as? SignatureItem ?: return
        s.overlay.replace(SignatureGeometry.scaledAboutCenter(current, factor), record = false)
        changed()
    }

    fun setSignatureInk(id: String, ink: SignatureInk) {
        val s = session ?: return
        val current = item(id) as? SignatureItem ?: return
        if (current.ink == ink) return
        s.overlay.replace(current.copy(ink = ink))
        changed()
    }

    // Signatures

    fun showSignatureScreen(screen: SignatureScreen) {
        signatureScreen = screen
        // Leaving the chooser or the pad without a choice leaves the tool as it was.
    }

    /** Arms the Signature tool with the chosen signature. The next tap on the page places it. */
    fun chooseSignature(id: String) {
        if (signatures.none { it.id == id }) return
        activeSignatureId = id
        tool = PdfTool.SIGNATURE
        toolKept = false
        signatureScreen = SignatureScreen.NONE
    }

    fun saveSignature(name: String, drawing: NormalizedSignature) {
        viewModelScope.launch {
            try {
                val saved = withContext(Dispatchers.IO) { signatureStore.add(name, drawing) }
                signatures = signatures + saved
                chooseSignature(saved.id)
            } catch (e: Exception) {
                status = R.string.pdf_signature_save_failed
            }
        }
    }

    fun renameSignature(id: String, name: String) {
        viewModelScope.launch {
            val renamed = withContext(Dispatchers.IO) { signatureStore.rename(id, name) } ?: return@launch
            signatures = signatures.map { if (it.id == id) renamed else it }
        }
    }

    fun deleteSignature(id: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { signatureStore.delete(id) }
            signatures = signatures.filterNot { it.id == id }
            if (activeSignatureId == id) {
                activeSignatureId = null
                if (tool == PdfTool.SIGNATURE) tool = PdfTool.SELECT
            }
        }
    }

    fun delete(id: String) {
        session?.overlay?.remove(id)
        if (selectedId == id) selectedId = null
        if (editingTextId == id) editingTextId = null
        changed()
    }

    /** Ends the text dialog. An empty text removes the item, so cancelling a new text leaves nothing behind. */
    fun commitText(id: String, text: String) {
        val s = session ?: return
        val current = item(id) as? TextItem
        editingTextId = null
        if (current == null) return
        if (text.isBlank()) {
            delete(id)
        } else if (text != current.text) {
            s.overlay.replace(current.copy(text = text))
            changed()
        }
    }

    fun undo() {
        session?.overlay?.undo()
        if (item(selectedId) == null) selectedId = null
        changed()
    }

    fun redo() {
        session?.overlay?.redo()
        changed()
    }

    // Form fields

    fun change(field: FormField, change: FormChange) {
        val s = session ?: return
        viewModelScope.launch {
            val ok = s.applyField(field, change)
            if (ok) {
                fields[field.page] = s.fields(field.page)
            } else {
                status = R.string.pdf_field_refused
            }
        }
    }

    // Saving and sharing

    private fun run(onDone: suspend (java.io.File) -> Unit) {
        val s = session ?: return
        if (busy) return
        busy = true
        status = R.string.pdf_saving
        viewModelScope.launch {
            try {
                val file = withContext(Dispatchers.IO) { s.saveCopy() }
                status = R.string.pdf_saved
                onDone(file)
            } catch (e: MissingSignatureException) {
                statusDetail = e.names.joinToString()
                status = R.string.pdf_save_signature_missing
            } catch (e: Exception) {
                status = R.string.pdf_save_failed
            } finally {
                busy = false
            }
        }
    }

    fun saveCopy() = run { }

    /** Saves a fresh copy, then hands it to [launch] as a send intent ready for the share sheet. */
    fun share(context: Context, launch: (android.content.Intent) -> Unit) = run { file ->
        val shared = withContext(Dispatchers.IO) { PdfSharing.prepare(context, file, title) }
        launch(PdfSharing.sendIntent(context, shared))
    }

    /** Saves a fresh copy, then writes it to [target], chosen with the system file dialog. */
    fun saveAs(context: Context, target: Uri) = run { file ->
        withContext(Dispatchers.IO) {
            context.contentResolver.openOutputStream(target)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                ?: throw java.io.IOException("cannot open target")
        }
        status = R.string.pdf_saved_as
    }

    override fun onCleared() {
        dictation.cancel()
        voiceFill.cancel()
        val s = session
        if (s != null) {
            // Writes the last edits to overlay.json.
            s.close()
        }
        cache.evictAll()
    }

    class Factory(private val application: Application, private val documentId: String) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T =
            PdfEditorViewModel(application, documentId, extras.createSavedStateHandle()) as T
    }

    private companion object {
        /** About 64 MB of page pictures, a few pages at screen width. */
        const val CACHE_BYTES = 64 * 1024 * 1024
        const val PREFS = "pdf_editor"
        const val KEY_TEXT_SIZE = "last_text_size"
        const val KEY_ZOOM = "view_zoom"
        const val KEY_PAN = "view_pan"
        const val KEY_PAGE = "view_page"
        const val KEY_PAGE_FRACTION = "view_page_fraction"
        const val KEY_PEN_HINT_SHOWN = "pen_hint_shown"
        const val KEY_IMMERSIVE = "immersive"
        const val KEY_VOICE_NOTICE_SEEN = "voice_fill_cloud_notice_seen"
    }
}
