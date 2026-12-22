package dev.pfongkye.ideas.pdf

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The editing state of one open document: flat items with undo, remembered form edits, and saving.
 * Every change is written to `overlay.json` shortly after, so a process death or a rotation loses nothing.
 * It uses [PdfEngine] and a flatten function, both replaceable, so it runs on the JVM with fakes.
 */
class PdfEditorSession(
    val meta: PdfDocumentMeta,
    private val store: PdfStore,
    val engine: PdfEngine,
    val gate: PdfApiGate,
    private val scope: CoroutineScope,
    private val openEngine: (File) -> PdfEngine,
    /** Where signatures are read from, for the preview and the export. */
    val signatures: SignatureSource = SignatureSource.None,
    /** The real export. Replaceable so a test can see which signatures it is given. */
    private val flattener: suspend (PdfEngine, List<OverlayItem>, File, SignatureSource) -> Unit = { source, items, dest, sigs ->
        PdfFlattener.flatten(source, items, dest, signatures = sigs)
    },
    private val flatten: suspend (PdfEngine, List<OverlayItem>, File) -> Unit = { source, items, dest ->
        flattener(source, items, dest, signatures)
    },
    private val saveDelayMs: Long = 300,
) {
    val support: PdfApiGate.FormSupport = gate.support(engine.formType)

    private val saved = OverlayJson.decode(store.overlay(meta.id).takeIf { it.isFile }?.readText())
    val overlay = OverlayEditor(saved.items)

    private val edits = saved.formEdits.toMutableList()
    private var saveJob: Job? = null

    private val _pageVersion = MutableStateFlow<Map<Int, Int>>(emptyMap())

    /** Per page, a counter that grows when a form edit changed the page, so the picture is drawn again. */
    val pageVersion: StateFlow<Map<Int, Int>> = _pageVersion

    val formDirty: Boolean get() = edits.isNotEmpty()

    /** Replays the remembered form edits on the engine. Call once after creating the session. */
    suspend fun restore() {
        if (support != PdfApiGate.FormSupport.FIELDS) return
        val failed = mutableListOf<FormEditEntry>()
        for (entry in edits.toList()) {
            val field = engine.fields(entry.page).firstOrNull { it.index == entry.widgetIndex }
            val change = when (entry.kind) {
                "text" -> FormChange.SetText(entry.text)
                "toggle" -> FormChange.Toggle
                else -> FormChange.SetChoice(entry.indices)
            }
            if (field == null || !engine.apply(entry.page, field, change)) failed += entry
        }
        if (failed.isNotEmpty()) {
            edits.removeAll(failed.toSet())
            scheduleSave()
        }
        edits.map { it.page }.toSet().forEach { bump(it) }
    }

    suspend fun fields(page: Int): List<FormField> =
        if (support == PdfApiGate.FormSupport.FIELDS) engine.fields(page) else emptyList()

    /** Applies a form change, remembers it and returns whether the engine accepted it. */
    suspend fun applyField(field: FormField, change: FormChange): Boolean {
        if (support != PdfApiGate.FormSupport.FIELDS || !field.editable) return false
        if (!engine.apply(field.page, field, change)) return false
        val entry = when (change) {
            is FormChange.SetText -> FormEditEntry(field.page, field.index, "text", text = change.text)
            FormChange.Toggle -> FormEditEntry(field.page, field.index, "toggle")
            is FormChange.SetChoice -> FormEditEntry(field.page, field.index, "choice", indices = change.indices)
        }
        // A newer value replaces an older one of the same field. Toggles stack because each one flips the state.
        if (entry.kind != "toggle") edits.removeAll { it.page == entry.page && it.widgetIndex == entry.widgetIndex && it.kind == entry.kind }
        edits += entry
        bump(field.page)
        scheduleSave()
        return true
    }

    private fun bump(page: Int) {
        _pageVersion.value = _pageVersion.value + (page to ((_pageVersion.value[page] ?: 0) + 1))
    }

    /** Call after any change of [overlay]. Writes `overlay.json` once changes stop for [saveDelayMs]. */
    fun scheduleSave() {
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(saveDelayMs)
            writeOverlay()
        }
    }

    /** Writes `overlay.json` now. Call when the screen closes. */
    fun flush() {
        saveJob?.cancel()
        writeOverlay()
    }

    private fun writeOverlay() {
        val file = store.overlay(meta.id)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "overlay.json.tmp")
        tmp.writeText(OverlayJson.encode(OverlayFile(overlay.items.value, edits.toList())))
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    val plan: SavePlan get() = SavePlan.decide(formDirty, overlay.items.value.isNotEmpty())

    /**
     * Writes `filled.pdf` next to the original, which is not changed. Throws [MissingSignatureException] before writing
     * anything when a placed signature is no longer stored.
     * The new file replaces the previous copy only
     * after it passed [PdfStructureCheck]. Throws when it cannot be written.
     */
    suspend fun saveCopy(): File {
        flush()
        // A signature that was deleted after it was placed must not vanish from the copy without a word.
        val missing = overlay.items.value.filterIsInstance<SignatureItem>().filter { signatures.get(it.signatureId) == null }
        if (missing.isNotEmpty()) throw MissingSignatureException(missing.map { it.label }.distinct())
        val dest = store.filled(meta.id)
        val dir = dest.parentFile!!
        val tmp = File(dir, "filled.tmp")
        val mid = File(dir, "form.tmp")
        val items = overlay.items.value
        try {
            when (plan) {
                SavePlan.COPY_ORIGINAL -> store.original(meta.id).copyTo(tmp, overwrite = true)
                SavePlan.FORM_ONLY -> engine.writeForm(tmp)
                SavePlan.FLATTEN -> flatten(engine, items, tmp)
                SavePlan.FORM_THEN_FLATTEN -> {
                    engine.writeForm(mid)
                    openEngine(mid).use { flatten(it, items, tmp) }
                }
            }
            val problems = PdfStructureCheck.problems(tmp)
            check(problems.isEmpty()) { "The saved PDF is incomplete: ${problems.joinToString()}" }
            Files.move(tmp.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tmp.delete()
            mid.delete()
        }
        store.markFilled(meta.id)
        return dest
    }

    fun close() {
        flush()
        engine.close()
    }
}
