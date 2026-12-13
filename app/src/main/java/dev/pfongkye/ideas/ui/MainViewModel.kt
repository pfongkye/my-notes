package dev.pfongkye.ideas.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.data.CaptureStatus
import dev.pfongkye.ideas.data.CaptureWithMedia
import dev.pfongkye.ideas.data.CardStatus
import dev.pfongkye.ideas.data.CardWithDetails
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

data class CaptureItem(
    val id: String,
    val createdAt: Long,
    val status: CaptureStatus,
    val error: String?,
    val durationMs: Long?,
    val audioFile: File?,
)

data class CardListItem(
    val id: String,
    val title: String,
    val summary: String,
    val tags: List<String>,
    val createdAt: Long,
    val status: CardStatus,
)

/** State of the library screen: idea cards and the captures that have no card yet. */
class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as IdeasApp).container
    private val audioPlayer = AudioPlayer()

    val settings = container.settings
    val playingId: StateFlow<String?> = audioPlayer.playingId

    val cards: StateFlow<List<CardListItem>> = container.cards.observeCards()
        .map { list -> list.map { it.toListItem() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Captures that have not produced a card: queued, processing, failed or still recording. */
    val pendingCaptures: StateFlow<List<CaptureItem>> = container.captures.observeCaptures()
        .map { list -> list.filter { it.capture.status != CaptureStatus.DONE }.map { it.toItem() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun queuedReason(): QueuedReason =
        queuedReason(container.settings) { provider: Provider -> container.secrets.has(provider) }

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
    )

    private fun CaptureWithMedia.toItem(): CaptureItem {
        val audio = media.firstOrNull()
        return CaptureItem(
            id = capture.id,
            createdAt = capture.createdAt,
            status = capture.status,
            error = capture.error,
            durationMs = audio?.durationMs,
            audioFile = audio?.let { container.captures.mediaFile(it) },
        )
    }
}
