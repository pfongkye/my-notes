package dev.pfongkye.ideas.ui

import androidx.lifecycle.SavedStateHandle
import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.AnswerLimits
import dev.pfongkye.ideas.ai.AnswerOutcome
import dev.pfongkye.ideas.ai.AnswerPrompt
import dev.pfongkye.ideas.ai.AnswerRequest
import dev.pfongkye.ideas.ai.AnswerSource
import dev.pfongkye.ideas.ai.Answerer
import dev.pfongkye.ideas.ai.AskPlan
import dev.pfongkye.ideas.ai.AskProblem
import dev.pfongkye.ideas.ai.Provider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class AskPhase {
    IDLE,
    RETRIEVING,

    /** Cloud, first use of this provider and model: the user sees what would be sent and confirms. Nothing was sent. */
    CONFIRM,
    GENERATING,
    ANSWERED,

    /** The cards do not contain the answer. */
    REFUSED,
    STOPPED,
    FAILED,
}

data class AskSourceItem(val id: String, val title: String)

/** What a cloud call would send: the question and the text of these cards. */
data class AskPreview(val provider: Provider, val model: String, val question: String, val notes: List<AnswerSource>)

sealed interface AskFailure {
    data class Problem(val problem: AskProblem) : AskFailure

    data class Ai(val error: AiException) : AskFailure

    data object Unexpected : AskFailure
}

/**
 * The Ask screen. [answer] has the citations as `[1]`, `[2]`, which are the places in [sources]. [cited] is false when the
 * model cited no known card: then [sources] are the cards that were consulted and the screen says the answer is not backed
 * by a card.
 */
data class AskUiState(
    val question: String = "",
    val phase: AskPhase = AskPhase.IDLE,
    val answer: String = "",
    val sources: List<AskSourceItem> = emptyList(),
    val cited: Boolean = true,
    /** How many cards were given to the model (while it is working and after). */
    val consulted: Int = 0,
    val preview: AskPreview? = null,
    val failure: AskFailure? = null,
) {
    val busy: Boolean get() = phase == AskPhase.RETRIEVING || phase == AskPhase.GENERATING
}

/** Looks like a question: has a question mark or at least five words. Used to offer "Ask my ideas" next to a search. */
fun looksLikeQuestion(query: String): Boolean {
    val q = query.trim()
    if (q.isEmpty()) return false
    return '?' in q || q.split(Regex("\\s+")).size >= QUESTION_MIN_WORDS
}

const val QUESTION_MIN_WORDS = 5

/**
 * One question, one answer. No history: a new question replaces the last result, and only the question and the last result
 * are kept in the saved state so a rotation or a process restart does not lose them. Cards are retrieved first, so a
 * question without a matching card is refused without calling any model. In the cloud the first use of a provider and model
 * stops at [AskPhase.CONFIRM] with the exact text that would be sent, before any request.
 */
class AskController(
    private val handle: SavedStateHandle,
    private val scope: CoroutineScope,
    private val plan: () -> AskPlan,
    private val retrieve: suspend (question: String, limit: Int) -> List<AnswerSource>,
    private val system: () -> String,
    private val answerer: () -> Answerer,
    /** Remembers that the user saw what is sent for the current provider and model. */
    private val confirmCloud: () -> Unit,
) {
    private val _state = MutableStateFlow(restore())
    val state: StateFlow<AskUiState> = _state.asStateFlow()

    private var job: Job? = null
    private var pending: AnswerRequest? = null

    private fun restore(): AskUiState {
        val question = handle.get<String>(KEY_QUESTION).orEmpty()
        val phase = handle.get<String>(KEY_PHASE)?.let { name -> AskPhase.entries.firstOrNull { it.name == name } }
        if (phase != AskPhase.ANSWERED && phase != AskPhase.REFUSED) return AskUiState(question = question)
        val ids = handle.get<ArrayList<String>>(KEY_SOURCE_IDS).orEmpty()
        val titles = handle.get<ArrayList<String>>(KEY_SOURCE_TITLES).orEmpty()
        return AskUiState(
            question = question,
            phase = phase,
            answer = handle.get<String>(KEY_ANSWER).orEmpty(),
            sources = ids.zip(titles).map { (id, title) -> AskSourceItem(id, title) },
            cited = handle.get<Boolean>(KEY_CITED) ?: true,
            consulted = handle.get<Int>(KEY_CONSULTED) ?: 0,
        )
    }

    private fun publish(state: AskUiState) {
        _state.value = state
        handle[KEY_QUESTION] = state.question
        val kept = state.phase == AskPhase.ANSWERED || state.phase == AskPhase.REFUSED
        handle[KEY_PHASE] = if (kept) state.phase.name else null
        handle[KEY_ANSWER] = if (kept) state.answer else null
        handle[KEY_SOURCE_IDS] = if (kept) ArrayList(state.sources.map { it.id }) else null
        handle[KEY_SOURCE_TITLES] = if (kept) ArrayList(state.sources.map { it.title }) else null
        handle[KEY_CITED] = if (kept) state.cited else null
        handle[KEY_CONSULTED] = if (kept) state.consulted else null
    }

    fun setQuestion(text: String) {
        if (_state.value.busy) return
        publish(_state.value.copy(question = text.take(AnswerPrompt.MAX_QUESTION_CHARS)))
    }

    /** A new question from outside (the search field): replaces the last result. */
    fun begin(question: String) {
        if (_state.value.busy) return
        pending = null
        publish(AskUiState(question = question.take(AnswerPrompt.MAX_QUESTION_CHARS)))
    }

    /** Adds dictated text after what is typed. */
    fun appendQuestion(text: String) {
        val current = _state.value.question.trimEnd()
        setQuestion(if (current.isEmpty()) text.trim() else "$current ${text.trim()}")
    }

    fun ask() {
        val question = AnswerPrompt.clipQuestion(_state.value.question)
        if (question.isEmpty() || _state.value.busy) return
        val p = plan()
        if (p.problem != null) {
            publish(AskUiState(question = question, phase = AskPhase.FAILED, failure = AskFailure.Problem(p.problem)))
            return
        }
        pending = null
        job = scope.launch {
            try {
                publish(AskUiState(question = question, phase = AskPhase.RETRIEVING))
                val limits = if (p.cloud) AnswerLimits.cloud else AnswerLimits.onDevice(system().length, question)
                val found = retrieve(question, limits.maxCards)
                val request = AnswerPrompt.build(question, found, limits)
                if (request.notes.isEmpty()) {
                    publish(AskUiState(question = question, phase = AskPhase.REFUSED))
                    return@launch
                }
                if (p.cloud && p.needsConfirmation) {
                    pending = request
                    publish(
                        AskUiState(question = question, phase = AskPhase.CONFIRM, consulted = request.notes.size, preview = AskPreview(p.provider, p.model, request.question, request.notes)),
                    )
                    return@launch
                }
                generate(request)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                publish(AskUiState(question = question, phase = AskPhase.FAILED, failure = AskFailure.Unexpected))
            }
        }
    }

    /** The user saw what is sent and agrees. The same text is sent now, and not asked again for this provider and model. */
    fun confirm() {
        val request = pending ?: return
        if (_state.value.phase != AskPhase.CONFIRM) return
        pending = null
        confirmCloud()
        job = scope.launch { generate(request) }
    }

    /** Leaves the preview without sending anything. */
    fun cancelConfirm() {
        if (_state.value.phase != AskPhase.CONFIRM) return
        pending = null
        publish(AskUiState(question = _state.value.question))
    }

    /** Stops retrieving or generating. The question stays so the user can change it and ask again. */
    fun stop() {
        if (!_state.value.busy) return
        job?.cancel()
        job = null
        publish(AskUiState(question = _state.value.question, phase = AskPhase.STOPPED))
    }

    private suspend fun generate(request: AnswerRequest) {
        publish(AskUiState(question = _state.value.question, phase = AskPhase.GENERATING, consulted = request.notes.size))
        try {
            val reply = answerer().answer(system(), request.user)
            val titles = request.notes.associate { it.id to it.title }
            when (val outcome = AnswerPrompt.parse(reply, titles.keys)) {
                AnswerOutcome.Refusal -> publish(AskUiState(question = _state.value.question, phase = AskPhase.REFUSED, consulted = request.notes.size))
                is AnswerOutcome.Answer -> {
                    val cited = outcome.cited.isNotEmpty()
                    val ids = if (cited) outcome.cited else request.notes.map { it.id }
                    publish(
                        AskUiState(
                            question = _state.value.question,
                            phase = AskPhase.ANSWERED,
                            answer = outcome.text,
                            sources = ids.map { AskSourceItem(it, titles.getValue(it)) },
                            cited = cited,
                            consulted = request.notes.size,
                        ),
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AiException) {
            publish(AskUiState(question = _state.value.question, phase = AskPhase.FAILED, failure = AskFailure.Ai(e)))
        } catch (e: Exception) {
            publish(AskUiState(question = _state.value.question, phase = AskPhase.FAILED, failure = AskFailure.Unexpected))
        }
    }

    private companion object {
        const val KEY_QUESTION = "ask_question"
        const val KEY_PHASE = "ask_phase"
        const val KEY_ANSWER = "ask_answer"
        const val KEY_SOURCE_IDS = "ask_source_ids"
        const val KEY_SOURCE_TITLES = "ask_source_titles"
        const val KEY_CITED = "ask_cited"
        const val KEY_CONSULTED = "ask_consulted"
    }
}
