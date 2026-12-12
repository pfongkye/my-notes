package dev.pfongkye.ideas.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.data.CardEntity
import dev.pfongkye.ideas.data.CardField
import dev.pfongkye.ideas.data.CardStatus
import dev.pfongkye.ideas.data.CardWithDetails
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

data class CardDetail(
    val card: CardEntity,
    val tags: List<String>,
    val questions: List<String>,
    val edited: Set<String>,
) {
    fun toForm() = CardEditForm(
        title = card.title,
        summary = card.summary,
        body = card.bodyMd,
        tags = tagsToText(tags),
        questions = questionsToText(questions),
    )
}

/** The source recording of a card: when it was made and where the audio is, if it still exists. */
data class CardSource(val captureId: String, val createdAt: Long, val durationMs: Long?, val audioFile: File?)

class CardDetailViewModel(application: Application, private val cardId: String) : AndroidViewModel(application) {
    private val container = (application as IdeasApp).container
    private val audioPlayer = AudioPlayer()

    val playingId: StateFlow<String?> = audioPlayer.playingId

    /** Null while loading or after the card was deleted. */
    val card: StateFlow<CardDetail?> = container.cards.observeCard(cardId)
        .map { it?.toDetail() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _transcript = MutableStateFlow<String?>(null)
    val transcript: StateFlow<String?> = _transcript.asStateFlow()

    private val _source = MutableStateFlow<CardSource?>(null)
    val source: StateFlow<CardSource?> = _source.asStateFlow()

    init {
        viewModelScope.launch {
            val captureId = container.cards.captureIds(cardId).firstOrNull() ?: return@launch
            _transcript.value = container.cards.transcript(captureId)?.text
            container.captures.observeCaptures()
                .map { list -> list.firstOrNull { it.capture.id == captureId } }
                .collect { found ->
                    _source.value = found?.let {
                        val audio = it.media.firstOrNull()
                        CardSource(
                            captureId = captureId,
                            createdAt = it.capture.createdAt,
                            durationMs = audio?.durationMs,
                            audioFile = audio?.let { m -> container.captures.mediaFile(m) }?.takeIf { f -> f.exists() },
                        )
                    }
                }
        }
    }

    fun setStatus(status: CardStatus) {
        viewModelScope.launch { container.cards.setStatus(cardId, status) }
    }

    /** Writes only what changed, so [CardEntity.userEditedFields] lists exactly the edited fields (R4.3). */
    fun save(edited: CardEditForm, onDone: () -> Unit) {
        val current = card.value ?: return
        val changed = changedFields(current.toForm(), edited)
        viewModelScope.launch {
            val repo = container.cards
            if (changed.any { it == CardField.TITLE || it == CardField.SUMMARY || it == CardField.BODY }) {
                repo.editText(current.card, edited.title, edited.summary, edited.body)
            }
            if (CardField.TAGS in changed) repo.editTags(cardId, parseTags(edited.tags))
            if (CardField.QUESTIONS in changed) repo.editQuestions(cardId, parseQuestions(edited.questions))
            onDone()
        }
    }

    fun togglePlayback() {
        val source = _source.value ?: return
        source.audioFile?.let { audioPlayer.toggle(source.captureId, it) }
    }

    /** Deletes the card and its source recording (R9.3). */
    fun delete(onDone: () -> Unit) {
        audioPlayer.stop()
        viewModelScope.launch {
            val captureIds = container.cards.captureIds(cardId)
            container.cards.delete(cardId)
            captureIds.forEach { container.captures.delete(it) }
            onDone()
        }
    }

    override fun onCleared() {
        audioPlayer.stop()
    }

    private fun CardWithDetails.toDetail() = CardDetail(
        card = card,
        tags = tags.map { it.name }.sorted(),
        questions = questions.sortedBy { it.position }.map { it.text },
        edited = card.userEditedFields.split(',').filter { it.isNotBlank() }.toSet(),
    )
}
