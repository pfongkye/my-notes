package dev.pfongkye.ideas.learn.study

import dev.pfongkye.ideas.learn.LearnFixture
import dev.pfongkye.ideas.learn.engine.DifficultyLevel
import dev.pfongkye.ideas.learn.profile.ContentLanguage
import dev.pfongkye.ideas.learn.profile.LearnerKind
import java.time.Instant
import java.time.ZoneId

/** A Learn database with the study repository and review service, and a clock the test moves. */
class StudyFixture(var zone: ZoneId = ZoneId.of("UTC")) {
    val learn = LearnFixture()
    var now: Instant = Instant.parse("2025-03-10T09:00:00Z")
    val repo = StudyRepository(learn.db, now = { now.toEpochMilli() })
    val service = ReviewService(learn.db, learn.settings, repo, clock = { now }, zone = { zone })
    val dao = learn.db.studyDao()

    suspend fun profile(name: String = "Ana", kind: LearnerKind = LearnerKind.ADULT) =
        learn.profiles.create(name, kind, "", ContentLanguage.EN)!!.id

    suspend fun skill(profileId: String, title: String = "Fractions", parent: Long? = null) =
        repo.createSkill(profileId, title, "en", parent)!!

    suspend fun card(
        profileId: String,
        skillId: Long,
        prompt: String = "Q",
        answer: String = "A",
        level: DifficultyLevel = DifficultyLevel.Recall,
        type: CardType = CardType.SHORT,
        status: CardReviewStatus = CardReviewStatus.ACCEPTED,
    ) = repo.createCard(profileId, skillId, type, level, prompt, answer, status = status)!!

    fun close() = learn.close()
}
