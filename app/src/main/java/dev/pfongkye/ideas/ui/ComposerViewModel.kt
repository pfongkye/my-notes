package dev.pfongkye.ideas.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.capture.CameraFiles
import dev.pfongkye.ideas.capture.RecorderState
import dev.pfongkye.ideas.capture.VoiceRecorder
import dev.pfongkye.ideas.data.CardKind
import dev.pfongkye.ideas.data.ImportCandidate
import dev.pfongkye.ideas.data.MAX_IMPORT_ITEMS
import dev.pfongkye.ideas.data.MediaFiles
import dev.pfongkye.ideas.data.MediaKind
import dev.pfongkye.ideas.data.NewVoiceCapture
import dev.pfongkye.ideas.data.importCandidates
import dev.pfongkye.ideas.data.planImport
import dev.pfongkye.ideas.draw.PendingDrawing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream

/** A file waiting in the composer. [open] reads it for the thumbnail. */
data class Attachment(
    val id: String,
    val name: String,
    val kind: MediaKind,
    /** Set for a drawing made in the app: its PNG and the strokes that let it be edited again. */
    val drawing: PendingDrawing? = null,
    val open: () -> InputStream?,
)

/** Why the composer is showing a message instead of silently ignoring something. */
enum class ComposerMessage { SOME_SKIPPED, NOTHING_ADDED, SAVE_FAILED, RECORDER_BUSY, RECORD_FAILED, RECORDING_STOPPED }

data class ComposerState(
    val attachments: List<Attachment> = emptyList(),
    val recording: Boolean = false,
    /** Length of the finished voice note, null when there is none. */
    val voiceDurationMs: Long? = null,
    val saving: Boolean = false,
    val message: ComposerMessage? = null,
    /** What the saved card will be. For a to-do or a note the structuring step also suggests tasks, due dates and an event; an idea gets none. */
    val kind: CardKind = CardKind.IDEA,
) {
    /** Attaching launches the camera or a picker, which backgrounds the app and would cut a running voice note short. */
    val canAttach: Boolean get() = !recording && !saving

    /** Drawing stays inside the app, so it does not background it and is allowed while a voice note records. */
    val canDraw: Boolean get() = !saving
}

/** Whether ON_STOP should end a voice note: only when recording and the app is really leaving, not being recreated. */
internal fun shouldStopVoiceOnStop(recording: Boolean, changingConfigurations: Boolean): Boolean =
    recording && !changingConfigurations

/**
 * State of the mixed capture composer (R2.3): attach images or PDFs and optionally record one voice
 * note, then save everything as one capture.
 *
 * The voice note is recorded with [VoiceRecorder] straight from this screen, not through
 * RecordingService. The service exists to keep recording with the screen off and to react to the
 * headset button; here the user is looking at the composer, so a plain recorder is enough and
 * nothing is registered in the database until Save. Leaving the app stops the note: the screen calls [stopVoiceForBackground] on ON_STOP (unless the activity is only being recreated, e.g. by rotation), which is why attach buttons are disabled while recording.
 */
class ComposerViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as IdeasApp).container
    private val recorder = VoiceRecorder(application)

    private val _state = MutableStateFlow(ComposerState())
    val state: StateFlow<ComposerState> = _state.asStateFlow()

    private var voice: NewVoiceCapture? = null
    private var recordedMs: Long? = null

    fun add(uris: List<Uri>) {
        viewModelScope.launch {
            val candidates = withContext(Dispatchers.IO) { importCandidates(getApplication(), uris) }
            val room = MAX_IMPORT_ITEMS - _state.value.attachments.size
            val plan = planImport(candidates)
            val known = _state.value.attachments.map { it.id }.toSet()
            val accepted = plan.items.filter { it.toString() !in known }.take(room.coerceAtLeast(0))
            val added = accepted.map { uri -> toAttachment(uri, candidates.first { it.item == uri }) }
            _state.update {
                it.copy(
                    attachments = it.attachments + added,
                    message = when {
                        added.isEmpty() -> ComposerMessage.NOTHING_ADDED
                        added.size < uris.size -> ComposerMessage.SOME_SKIPPED
                        else -> null
                    },
                )
            }
        }
    }

    fun remove(id: String) {
        _state.value.attachments.firstOrNull { it.id == id }?.drawing?.let { DrawViewModel.delete(it) }
        _state.update { it.copy(attachments = it.attachments.filterNot { a -> a.id == id }) }
    }

    /**
     * Adds a finished drawing. [replacing] is the attachment that was edited, which it takes the
     * place of. Drawing does not stop a running voice note: the app stays in the foreground.
     */
    fun addDrawing(drawing: PendingDrawing, replacing: String? = null) {
        val app = getApplication<Application>()
        val previous = _state.value.attachments.firstOrNull { it.id == replacing }
        val attachment = Attachment(
            id = "drawing:${drawing.png.name}",
            name = app.getString(R.string.media_drawing),
            kind = MediaKind.IMAGE,
            open = { drawing.png.inputStream() },
            drawing = drawing,
        )
        previous?.drawing?.let { DrawViewModel.delete(it) }
        _state.update {
            val without = it.attachments.filterNot { a -> a.id == replacing }
            val index = it.attachments.indexOfFirst { a -> a.id == replacing }
            it.copy(attachments = if (index >= 0) without.toMutableList().apply { add(index, attachment) } else without + attachment, message = null)
        }
    }

    fun setKind(kind: CardKind) = _state.update { it.copy(kind = kind) }

    fun dismissMessage() = _state.update { it.copy(message = null) }

    /** Starts a voice note. The caller has checked the microphone permission. */
    fun startVoice() {
        if (RecorderState.state.value.recording) {
            _state.update { it.copy(message = ComposerMessage.RECORDER_BUSY) }
            return
        }
        discardVoice()
        val capture = container.captures.prepareVoiceCapture()
        try {
            recorder.start(capture.file)
        } catch (e: Exception) {
            capture.file.parentFile?.deleteRecursively()
            _state.update { it.copy(message = ComposerMessage.RECORD_FAILED) }
            return
        }
        voice = capture
        _state.update { it.copy(recording = true, voiceDurationMs = null, message = null) }
    }

    fun stopVoice() {
        if (!recorder.isRecording) return
        val duration = recorder.stop()
        if (duration == null) {
            discardVoice()
            _state.update { it.copy(recording = false, message = ComposerMessage.RECORD_FAILED) }
            return
        }
        recordedMs = duration
        _state.update { it.copy(recording = false, voiceDurationMs = duration) }
    }

    /**
     * Called on ON_STOP: stops a running note and tells the user why it ended. A configuration change
     * such as rotation also stops the activity, but the recorder lives in this ViewModel and survives
     * the recreation, so the note keeps running.
     */
    fun stopVoiceForBackground(changingConfigurations: Boolean = false) {
        if (!shouldStopVoiceOnStop(recorder.isRecording, changingConfigurations)) return
        stopVoice()
        if (_state.value.message == null) _state.update { it.copy(message = ComposerMessage.RECORDING_STOPPED) }
    }

    fun discardVoice() {
        if (recorder.isRecording) recorder.stop()
        voice?.file?.parentFile?.deleteRecursively()
        voice = null
        recordedMs = null
        _state.update { it.copy(recording = false, voiceDurationMs = null) }
    }

    /** Saves one capture and queues it. Calls [onDone] when it was saved. */
    fun save(onDone: () -> Unit) {
        val current = _state.value
        if (current.saving || current.recording) return
        if (current.attachments.isEmpty() && recordedMs == null) return
        _state.update { it.copy(saving = true, message = null) }
        viewModelScope.launch {
            val repo = container.captures
            val uris = current.attachments.filter { it.drawing == null }.map { Uri.parse(it.id) }
            val drawings = current.attachments.mapNotNull { it.drawing }
            val voice = voice
            val duration = recordedMs
            try {
                if (voice != null && duration != null) {
                    repo.registerVoiceCapture(voice, current.kind)
                    try {
                        if (uris.isNotEmpty() || drawings.isNotEmpty()) repo.attachMedia(voice.captureId, uris, drawings)
                        repo.finishVoiceCapture(voice, duration)
                    } catch (e: Exception) {
                        // Keep the recording so Save can be tried again, and drop the half-saved row.
                        withContext(NonCancellable) { repo.rollbackVoiceCapture(voice) }
                        throw e
                    }
                } else {
                    repo.importCapture(uris, drawings = drawings, kind = current.kind)
                }
            } catch (e: Exception) {
                _state.update { it.copy(saving = false, message = ComposerMessage.SAVE_FAILED) }
                return@launch
            }
            this@ComposerViewModel.voice = null
            recordedMs = null
            withContext(Dispatchers.IO) {
                CameraFiles.clear(getApplication())
                DrawViewModel.clearCache(getApplication())
            }
            _state.value = ComposerState()
            onDone()
        }
    }

    /** Throws away the draft, including its voice note and camera files. */
    fun discardAll() {
        discardVoice()
        CameraFiles.clear(getApplication())
        DrawViewModel.clearCache(getApplication())
        _state.value = ComposerState()
    }

    override fun onCleared() {
        if (recorder.isRecording) recorder.stop()
        voice?.file?.parentFile?.deleteRecursively()
    }

    private fun toAttachment(uri: Uri, candidate: ImportCandidate<Uri>): Attachment {
        val resolver = getApplication<Application>().contentResolver
        val name = MediaFiles.displayName(getApplication(), uri)
        return Attachment(
            id = uri.toString(),
            name = name.orEmpty(),
            kind = MediaFiles.kindOf(candidate.mimeType) ?: MediaKind.IMAGE,
            open = { resolver.openInputStream(uri) },
        )
    }
}
