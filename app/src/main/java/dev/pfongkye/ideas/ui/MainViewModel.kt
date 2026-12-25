package dev.pfongkye.ideas.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.ai.pipeline.Progress
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.capture.CameraFiles
import dev.pfongkye.ideas.data.CaptureStatus
import dev.pfongkye.ideas.data.CaptureType
import dev.pfongkye.ideas.data.CaptureWithMedia
import dev.pfongkye.ideas.data.CardKind
import dev.pfongkye.ideas.data.CardVisibility
import dev.pfongkye.ideas.data.CardStatus
import dev.pfongkye.ideas.data.CardWithDetails
import dev.pfongkye.ideas.data.MediaKind
import dev.pfongkye.ideas.data.importCandidates
import dev.pfongkye.ideas.data.planImport
import dev.pfongkye.ideas.draw.PendingDrawing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class CaptureItem(
    val id: String,
    val createdAt: Long,
    val status: CaptureStatus,
    val error: String?,
    val durationMs: Long?,
    val audioFile: File?,
    val type: CaptureType = CaptureType.VOICE,
    val mediaKinds: Set<MediaKind> = setOf(MediaKind.AUDIO),
    /** First image of the capture, shown as a small thumbnail. */
    val thumbnail: File? = null,
)

data class CardListItem(
    val id: String,
    val title: String,
    val summary: String,
    val tags: List<String>,
    val createdAt: Long,
    val status: CardStatus,
    val kind: CardKind = CardKind.IDEA,
    val tasksDone: Int = 0,
    val tasksTotal: Int = 0,
) {
    /** A to-do whose tasks are all done (derived, see [CardVisibility]). */
    val completed: Boolean get() = CardVisibility.isCompleted(kind, tasksDone, tasksTotal)

    /** Archived or completed: left out of the library list unless the user asks for it. */
    val hidden: Boolean get() = CardVisibility.isHidden(status, kind, tasksDone, tasksTotal)
}

private const val DUE_SOON_REFRESH_MS = 5L * 60 * 1000

/** State of the library screen: idea cards and the captures that have no card yet. */
class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as IdeasApp).container
    private val audioPlayer = AudioPlayer()

    val settings = container.settings
    val playingId: StateFlow<String?> = audioPlayer.playingId

    val cards: StateFlow<List<CardListItem>> = container.cards.observeCards()
        .map { list -> list.map { it.toListItem() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * Cards with an open task due within 7 days or overdue (archived cards and done tasks left out). The window is
     * re-read every few minutes, so a long-lived process does not keep a stale "now".
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val dueSoonCardIds: StateFlow<Set<String>> = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(DUE_SOON_REFRESH_MS)
        }
    }.flatMapLatest { now -> container.cards.observeDueSoonCardIds(now) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    /** Captures that have not produced a card: queued, processing, failed or still recording. */
    val pendingCaptures: StateFlow<List<CaptureItem>> = container.captures.observeCaptures()
        .map { list -> list.filter { it.capture.status != CaptureStatus.DONE }.map { it.toItem() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** What each running job is doing now. Lives in the container, so it survives a rotation. */
    val progress: StateFlow<Map<String, Progress>> = container.progress.steps

    fun stop(item: CaptureItem) {
        viewModelScope.launch { container.captures.stop(item.id) }
    }

    /** Only the AI steps this capture needs are checked, so an image-reading setting does not hold up a voice note. */
    fun queuedReason(item: CaptureItem): QueuedReason =
        queuedReason(container.settings, requiredCapabilities(item.mediaKinds), onDeviceReady = { capability ->
            when (capability) {
                Capability.SPEECH_TO_TEXT -> container.onDeviceSpeechReady()
                Capability.STRUCTURING, Capability.FORM_FILLING, Capability.ANSWERING -> container.onDeviceModelReady()
                Capability.IMAGE_READING -> container.onDeviceImageModels().isNotEmpty()
                Capability.EMBEDDINGS -> container.onDeviceEmbeddingReady()
            }
        }) { provider: Provider ->
            container.secrets.has(provider)
        }

    /** Imports picked or shared files as one capture and queues it. [onResult] says whether it was saved and whether items were left out. */
    fun importUris(uris: List<Uri>, onResult: (ImportOutcome) -> Unit) {
        viewModelScope.launch {
            val outcome = try {
                val candidates = withContext(Dispatchers.IO) { importCandidates(getApplication(), uris) }
                val plan = planImport(candidates)
                if (plan.isEmpty) {
                    ImportOutcome.FAILED
                } else {
                    container.captures.importCapture(plan.items)
                    if (plan.skipped > 0) ImportOutcome.SAVED_SOME_SKIPPED else ImportOutcome.SAVED
                }
            } catch (e: Exception) {
                ImportOutcome.FAILED
            }
            withContext(Dispatchers.IO) { CameraFiles.clear(getApplication()) }
            onResult(outcome)
        }
    }

    /** Saves a finished drawing as a new capture and queues it. [onResult] says whether it was saved. */
    fun importDrawing(drawing: PendingDrawing, onResult: (ImportOutcome) -> Unit) {
        viewModelScope.launch {
            val outcome = try {
                container.captures.importCapture(emptyList(), drawings = listOf(drawing))
                ImportOutcome.SAVED
            } catch (e: Exception) {
                ImportOutcome.FAILED
            }
            withContext(Dispatchers.IO) { DrawViewModel.delete(drawing) }
            onResult(outcome)
        }
    }

    /** Stores an edited drawing over the old one and has its capture read again. [onResult] is true when it was saved. */
    fun replaceDrawing(mediaId: String, drawing: PendingDrawing, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            val saved = try {
                container.captures.replaceDrawing(mediaId, drawing)
            } catch (e: Exception) {
                false
            }
            withContext(Dispatchers.IO) { DrawViewModel.delete(drawing) }
            onResult(saved)
        }
    }

    fun togglePlayback(item: CaptureItem) {
        item.audioFile?.let { audioPlayer.toggle(item.id, it) }
    }

    fun retry(item: CaptureItem) {
        viewModelScope.launch { container.captures.retry(item.id) }
    }

    fun delete(item: CaptureItem) {
        if (playingId.value == item.id) audioPlayer.stop()
        viewModelScope.launch { container.captures.delete(item.id) }
    }

    override fun onCleared() {
        audioPlayer.stop()
    }

    private fun CardWithDetails.toListItem() = CardListItem(
        id = card.id,
        title = card.title,
        summary = card.summary,
        tags = tags.map { it.name }.sorted(),
        createdAt = card.createdAt,
        status = card.status,
        kind = card.kind,
        tasksDone = tasks.count { it.done },
        tasksTotal = tasks.size,
    )

    private fun CaptureWithMedia.toItem(): CaptureItem {
        val audio = media.firstOrNull { it.kind == MediaKind.AUDIO }
        val firstImage = media.firstOrNull { it.kind == MediaKind.IMAGE }
        return CaptureItem(
            id = capture.id,
            createdAt = capture.createdAt,
            status = capture.status,
            error = capture.error,
            durationMs = audio?.durationMs,
            audioFile = audio?.let { container.captures.mediaFile(it) },
            type = capture.type,
            mediaKinds = media.map { it.kind }.toSet(),
            thumbnail = firstImage?.let { container.captures.mediaFile(it) },
        )
    }
}
