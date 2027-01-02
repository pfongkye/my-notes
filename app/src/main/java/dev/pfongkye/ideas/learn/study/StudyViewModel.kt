package dev.pfongkye.ideas.learn.study

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.learn.LearnComponents
import dev.pfongkye.ideas.learn.engine.BreakReason
import dev.pfongkye.ideas.learn.engine.Confidence
import dev.pfongkye.ideas.learn.engine.DifficultyLevel
import dev.pfongkye.ideas.learn.srs.Rating
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * State of the step 2 screens: the Learn home summary, review sessions, the skill list and the card form. It follows the
 * active profile set by [setProfile]. Every rating is written to the database at once, so stopping a session loses
 * nothing. A stopped session is kept in memory and resumed when the screen opens again.
 */
class StudyViewModel(application: Application) : AndroidViewModel(application) {
    private val learn: LearnComponents = (application as IdeasApp).container.learn
    private val mutex = Mutex()

    private var profileId: String? = null
    private var screen: StudyScreen? = null
    private var skillId: Long? = null
    private var review = ReviewUi()
    private var session: ReviewSession? = null

    private val _state = MutableStateFlow(StudyState())
    val state: StateFlow<StudyState> = _state.asStateFlow()

    fun setProfile(id: String?) = act {
        if (id != profileId) {
            profileId = id
            screen = null
            skillId = null
            session = null
            review = ReviewUi()
        }
    }

    fun actions() = StudyActions(
        onOpenReview = { act { screen = StudyScreen.REVIEW; openReview() } },
        onOpenSkills = { act { screen = StudyScreen.SKILLS } },
        onBack = ::back,
        onConfidence = { c -> act { review = review.copy(confidence = c) } },
        onAttempt = { t -> act { review = review.copy(attempt = t) } },
        onPick = { i -> act { review = review.copy(picked = i) } },
        onReveal = ::reveal,
        onRate = ::rate,
        onNewSession = { act { session = null; startSession() } },
        onAddSkill = { title -> act { profileId?.let { learn.study.createSkill(it, title, language(it)) } } },
        onRenameSkill = { id, title -> act { profileId?.let { learn.study.renameSkill(it, id, title) } } },
        onDeleteSkill = { id -> act { profileId?.let { learn.study.deleteSkill(it, id) } } },
        onOpenCards = { id -> act { skillId = id; screen = StudyScreen.CARDS } },
        onNewCard = { act { screen = StudyScreen.CARD_FORM } },
        onSaveCard = ::saveCard,
        onDeleteCard = { id -> act { profileId?.let { learn.study.deleteCard(it, id) } } },
    )

    private fun back() = act {
        screen = when (screen) {
            StudyScreen.CARD_FORM -> StudyScreen.CARDS
            StudyScreen.CARDS -> StudyScreen.SKILLS
            else -> null
        }
    }

    /** Runs [block] one at a time, then publishes the state. A failed write leaves the database as it was. */
    private fun act(block: suspend () -> Unit) {
        viewModelScope.launch {
            mutex.withLock {
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
                publish()
            }
        }
    }

    private suspend fun language(id: String): String = learn.profiles.get(id)?.contentLanguage?.tag ?: "en"

    private suspend fun openReview() {
        val id = profileId ?: return
        val current = session
        if (current != null && current.profileId == id && current.remaining.isNotEmpty() && review.stage != ReviewStage.FINISHED) {
            showCard(current.remaining.first())
        } else {
            startSession()
        }
    }

    private suspend fun startSession() {
        val id = profileId ?: return
        when (val start = learn.reviews.startSession(id)) {
            is StartResult.Empty -> {
                session = null
                review = ReviewUi(stage = ReviewStage.EMPTY, emptyReason = start.reason)
            }
            is StartResult.Started -> {
                session = start.session
                review = ReviewUi(total = start.session.cardIds.size)
                showCard(start.session.cardIds.first())
            }
        }
    }

    private suspend fun showCard(cardId: Long) {
        val id = profileId ?: return
        val card = learn.study.card(id, cardId) ?: return
        val s = session ?: return
        review = review.copy(
            stage = ReviewStage.ASKING,
            card = ReviewCardUi(card.id, card.prompt, card.answer, card.options, card.type, card.level),
            done = s.reviews,
            total = s.cardIds.size,
            confidence = null,
            attempt = "",
            picked = null,
            intervals = emptyMap(),
            breakReason = null,
        )
    }

    private fun reveal() = act {
        val id = profileId ?: return@act
        val card = review.card ?: return@act
        if (review.stage != ReviewStage.ASKING || !review.canReveal) return@act
        review = review.copy(stage = ReviewStage.ANSWER, intervals = learn.reviews.intervals(id, card.id))
    }

    private fun rate(rating: Rating) = act {
        val s = session ?: return@act
        val card = review.card ?: return@act
        if (review.stage != ReviewStage.ANSWER) return@act
        val confidence = if (card.asksConfidence) review.confidence else null
        val result = learn.reviews.rate(s, card.id, rating, confidence)
        session = result.session
        review = review.copy(
            feedback = ReviewFeedback(result.xp, result.calibration),
            sessionXp = result.session.sessionXp,
            totalXp = result.totalXp,
            streak = result.streak,
            done = result.session.reviews,
        )
        val next = result.session.remaining.firstOrNull()
        when {
            result.breakReason != null -> review = review.copy(stage = ReviewStage.BREAK, breakReason = result.breakReason, card = null)
            next == null -> review = review.copy(stage = ReviewStage.FINISHED, card = null)
            else -> showCard(next)
        }
    }

    private fun saveCard(type: CardType, level: DifficultyLevel, prompt: String, answer: String, options: String) = act {
        val id = profileId ?: return@act
        val skill = skillId ?: return@act
        val created = learn.study.createCard(id, skill, type, level, prompt, answer, options.lines())
        if (created != null) screen = StudyScreen.CARDS
    }

    private suspend fun publish() {
        val id = profileId
        if (id == null) {
            _state.value = StudyState()
            return
        }
        val summary = learn.reviews.summary(id)
        val skills = learn.study.skills(id)
        val cards = skillId?.let { learn.study.cards(id, it) }.orEmpty()
        if (skillId != null && skills.none { it.id == skillId }) {
            skillId = null
            if (screen == StudyScreen.CARDS || screen == StudyScreen.CARD_FORM) screen = StudyScreen.SKILLS
        }
        _state.value = StudyState(screen, summary, skills, skillId, cards, review.copy(totalXp = summary.totalXp, streak = summary.streak))
    }
}
