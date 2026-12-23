package dev.pfongkye.ideas.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.ai.AnsweringConsent
import dev.pfongkye.ideas.pdf.voice.DictationState
import dev.pfongkye.ideas.capture.VoiceRecorder
import dev.pfongkye.ideas.capture.RecorderState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Ask my ideas: a question typed or dictated, one answer from a few cards, no history. */
class AskViewModel(application: Application, handle: SavedStateHandle) : AndroidViewModel(application) {
    private val container = (application as IdeasApp).container

    val controller = AskController(
        handle = handle,
        scope = viewModelScope,
        plan = container::askPlan,
        retrieve = container.answerRetriever::retrieve,
        system = { container.answerPrompt },
        answerer = container::answerer,
        confirmCloud = { container.settings.answeringConsent = AnsweringConsent.signature(container.settings) },
    )

    val state: StateFlow<AskUiState> = controller.state

    /** The microphone and the transcription of a dictated question, with the speech step as set in Settings. */
    val dictation = container.newDictationRunner(viewModelScope, VoiceRecorder(application), folder = "dictation-ask")

    /** The dictation sheet is open. */
    var dictationOpen by mutableStateOf(false)
        private set

    fun openDictation() {
        if (RecorderState.state.value.recording || controller.state.value.busy) return
        dictation.reset()
        dictationOpen = true
        dictation.start()
    }

    fun dictationStart() = dictation.start()

    fun dictationStop() = dictation.stop()

    fun dictationCancel() {
        dictation.cancel()
        dictationOpen = false
    }

    /** True while a voice note is being recorded: the microphone is taken. */
    val microphoneBusy: Boolean get() = RecorderState.state.value.recording

    init {
        viewModelScope.launch {
            dictation.state.collect { s ->
                if (s is DictationState.Done) {
                    controller.appendQuestion(s.text)
                    dictationOpen = false
                    dictation.reset()
                }
            }
        }
    }

    override fun onCleared() {
        dictation.cancel()
    }
}
