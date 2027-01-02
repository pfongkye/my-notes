package dev.pfongkye.ideas.learn.study

import dev.pfongkye.ideas.learn.data.ReviewStateEntity
import dev.pfongkye.ideas.learn.engine.CardStatus
import dev.pfongkye.ideas.learn.engine.DifficultyLevel
import dev.pfongkye.ideas.learn.engine.StreakState
import dev.pfongkye.ideas.learn.srs.CardPhase
import dev.pfongkye.ideas.learn.srs.MemoryState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StudyRepositoryTest {
    private val fx = StudyFixture()

    @After
    fun tearDown() = fx.close()

    private fun count(table: String): Int =
        fx.learn.db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table").use { it.moveToFirst(); it.getInt(0) }

    private fun foreignKeyViolations(): Int =
        fx.learn.db.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { it.count }

    @Test
    fun skillsCreateRenameDeleteAndRejectBlankTitles() = runBlocking {
        val p = fx.profile()
        assertNull(fx.repo.createSkill(p, "   ", "en"))
        val s = fx.repo.createSkill(p, "  Fractions ", "en")!!
        assertEquals("Fractions", s.title)
        assertTrue(fx.repo.renameSkill(p, s.id, "Decimals"))
        assertFalse(fx.repo.renameSkill(p, s.id, " "))
        assertEquals(listOf("Decimals"), fx.repo.skills(p).map { it.title })
        assertTrue(fx.repo.deleteSkill(p, s.id))
        assertTrue(fx.repo.skills(p).isEmpty())
    }

    @Test
    fun cardValidationAndMultipleChoiceOptions() = runBlocking {
        val p = fx.profile()
        val s = fx.skill(p)
        assertNull(fx.repo.createCard(p, s.id, CardType.SHORT, DifficultyLevel.Recall, " ", "A"))
        assertNull(fx.repo.createCard(p, s.id, CardType.SHORT, DifficultyLevel.Recall, "Q", ""))
        assertNull(fx.repo.createCard(p, 999, CardType.SHORT, DifficultyLevel.Recall, "Q", "A"))
        assertNull(fx.repo.createCard(p, s.id, CardType.MULTIPLE_CHOICE, DifficultyLevel.Recognition, "Q", "A", listOf("A")))
        val mc = fx.repo.createCard(p, s.id, CardType.MULTIPLE_CHOICE, DifficultyLevel.Recognition, "Q", "B", listOf("A", "C"))!!
        assertEquals(listOf("A", "C", "B"), mc.options)
        // Manual cards are accepted at once.
        assertEquals(CardReviewStatus.ACCEPTED, mc.status)
        // Options are dropped for other types.
        assertEquals(emptyList<String>(), fx.repo.createCard(p, s.id, CardType.CLOZE, DifficultyLevel.Recall, "2 + __ = 4", "2", listOf("x"))!!.options)
    }

    @Test
    fun foreignKeysAreDeclaredAndHold() = runBlocking {
        val p = fx.profile()
        val s = fx.skill(p)
        val c = fx.card(p, s.id)
        fx.dao.putReviewState(ReviewStateEntity(c.id, p, 1.0, 5.0, 10, 0, "Review", null, 5))
        assertEquals(0, foreignKeyViolations())
        assertEquals(1, count("review_state"))
    }

    @Test
    fun deletingASkillCascadesToChildrenCardsAndStateButKeepsXp() = runBlocking {
        val p = fx.profile()
        val parent = fx.skill(p, "Maths")
        val child = fx.skill(p, "Fractions", parent.id)
        val card = fx.card(p, child.id)
        fx.service.startSession(p)
        val session = (fx.service.startSession(p) as StartResult.Started).session
        fx.service.rate(session, card.id, dev.pfongkye.ideas.learn.srs.Rating.Good)
        val xp = fx.dao.totalXp(p)
        assertTrue(xp > 0)

        assertTrue(fx.repo.deleteSkill(p, parent.id))

        assertEquals(0, count("skill"))
        assertEquals(0, count("card"))
        assertEquals(0, count("review_state"))
        assertEquals(0, count("review_log"))
        // XP events stay with a null skill and card (my choice).
        assertEquals(xp, fx.dao.totalXp(p))
        assertEquals(0, foreignKeyViolations())
    }

    @Test
    fun deletingAProfileCascadesToEveryTable() = runBlocking {
        val p = fx.profile()
        val s = fx.skill(p)
        val c = fx.card(p, s.id)
        fx.repo.createSource(p, "text", "Notes")
        val session = (fx.service.startSession(p) as StartResult.Started).session
        fx.service.rate(session, c.id, dev.pfongkye.ideas.learn.srs.Rating.Good)
        fx.dao.insertQuizAttempt(dev.pfongkye.ideas.learn.data.QuizAttemptEntity(profileId = p, skillId = s.id, quizKey = "k", startedAt = 1))
        for (t in STUDY_TABLES) assertTrue("$t is empty before", count(t) > 0)

        fx.learn.profiles.delete(p)

        for (t in STUDY_TABLES) assertEquals("$t after profile delete", 0, count(t))
    }

    @Test
    fun deleteAllClearsEveryLearnTable() = runBlocking {
        val p = fx.profile()
        val s = fx.skill(p)
        val c = fx.card(p, s.id)
        fx.repo.createSource(p, "text", "Notes")
        val session = (fx.service.startSession(p) as StartResult.Started).session
        fx.service.rate(session, c.id, dev.pfongkye.ideas.learn.srs.Rating.Good)

        fx.learn.profiles.deleteAll()

        for (t in STUDY_TABLES + listOf("learner_profile", "learn_settings")) assertEquals(t, 0, count(t))
    }

    @Test
    fun aDeletedSourceLeavesItsCards() = runBlocking {
        val p = fx.profile()
        val s = fx.skill(p)
        val src = fx.repo.createSource(p, "url", "Page", uri = "https://example.org", licenseId = "CC-BY-SA-4.0", attribution = "Example", retrievedOn = "2027-01-01", changedNote = "shortened", shareAlike = true, nonCommercial = false)
        val c = fx.repo.createCard(p, s.id, CardType.SHORT, DifficultyLevel.Recall, "Q", "A", sourceId = src)!!
        fx.learn.db.openHelper.writableDatabase.execSQL("DELETE FROM source")
        assertNull(fx.repo.card(p, c.id)!!.sourceId)
    }

    @Test
    fun sourceRowKeepsTheLicenceFields() = runBlocking {
        val p = fx.profile()
        val id = fx.repo.createSource(
            p, "url", "Page", uri = "https://example.org/p", licenseId = "CC-BY-NC-SA-4.0", attribution = "by Example",
            retrievedOn = "2027-01-01", changedNote = "shortened", shareAlike = true, nonCommercial = true,
        )
        val row = fx.repo.source(p, id)!!
        assertEquals("CC-BY-NC-SA-4.0", row.licenseId)
        assertEquals("by Example", row.attribution)
        assertEquals("https://example.org/p", row.uri)
        assertEquals("2027-01-01", row.retrievedOn)
        assertEquals("shortened", row.changedNote)
        assertTrue(row.shareAlike && row.nonCommercial)
        // Licence unknown until read on the source itself.
        assertEquals("unknown", fx.repo.source(p, fx.repo.createSource(p, "pdf", "Scan"))!!.licenseId)
    }

    @Test
    fun aCardRoundTripsToTheEngineSnapshotAndBack() = runBlocking {
        val p = fx.profile()
        val s = fx.skill(p)
        val c = fx.card(p, s.id)
        // Never reviewed: new, due from creation.
        var snap = fx.repo.snapshots(p).first.single()
        assertTrue(snap.memory.isNew)
        assertEquals(Instant.ofEpochMilli(c.createdAt), snap.memory.dueAt)
        assertEquals(CardStatus.Accepted, snap.status)

        val memory = MemoryState(CardPhase.Relearning, 0, 3.25, 6.5, Instant.parse("2025-03-12T10:00:00Z"), 2, Instant.parse("2025-03-10T08:00:00Z"))
        fx.dao.putReviewState(memory.toEntity(c.id, p))
        snap = fx.repo.snapshots(p).first.single()
        assertEquals(memory, snap.memory)
        assertEquals(memory, fx.dao.reviewState(p, c.id)!!.toMemory())

        val review = MemoryState(CardPhase.Review, null, 40.0, 3.0, Instant.parse("2025-05-01T00:00:00Z"), 0, Instant.parse("2025-03-10T08:00:00Z"))
        assertEquals(review, review.toEntity(c.id, p).toMemory())
    }

    @Test
    fun streakStateRoundTrips() {
        val state = StreakState(4, LocalDate.of(2025, 3, 9), LocalDate.of(2025, 3, 3), 1)
        assertEquals(state, state.toEntity("p").toState())
        assertEquals(StreakState(), StreakState().toEntity("p").toState())
    }

    @Test
    fun optionsEncodingHandlesQuotesNewlinesAndBadJson() {
        val options = listOf("a \"b\"", "line1\nline2", "é")
        assertEquals(options, decodeOptions(encodeOptions(options)))
        assertEquals(emptyList<String>(), decodeOptions("not json"))
    }

    @Test
    fun profilesNeverSeeEachOthersRows() = runBlocking {
        val a = fx.profile("A")
        val b = fx.profile("B")
        val sa = fx.skill(a, "Only A")
        val ca = fx.card(a, sa.id)
        assertTrue(fx.repo.skills(b).isEmpty())
        assertTrue(fx.repo.cards(b, sa.id).isEmpty())
        assertNull(fx.repo.card(b, ca.id))
        assertEquals(0, fx.dao.countDue(b, Long.MAX_VALUE))
        assertTrue(fx.repo.snapshots(b).first.isEmpty())
        // Profile B cannot rename, delete or accept profile A's rows.
        assertFalse(fx.repo.renameSkill(b, sa.id, "Mine"))
        assertFalse(fx.repo.deleteSkill(b, sa.id))
        assertFalse(fx.repo.setCardStatus(b, ca.id, CardReviewStatus.REJECTED))
        assertFalse(fx.repo.deleteCard(b, ca.id))
        // B cannot add a card or a child to A's skill.
        assertNull(fx.repo.createCard(b, sa.id, CardType.SHORT, DifficultyLevel.Recall, "Q", "A"))
        assertNull(fx.repo.createSkill(b, "child", "en", parentId = sa.id))
        assertNotNull(fx.repo.card(a, ca.id))
        // And cannot review it.
        val session = (fx.service.startSession(a) as StartResult.Started).session
        val hijacked = session.copy(profileId = b)
        val failure = runCatching { fx.service.rate(hijacked, ca.id, dev.pfongkye.ideas.learn.srs.Rating.Good) }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }

    @Test
    fun aSkillFromAPackIsUniquePerProfile() = runBlocking {
        val a = fx.profile("A")
        val b = fx.profile("B")
        assertNotNull(fx.repo.createSkill(a, "Eq", "fr", packId = "fr-en", packSkillId = "maths-eq"))
        assertNotNull(fx.repo.createSkill(b, "Eq", "fr", packId = "fr-en", packSkillId = "maths-eq"))
        val duplicate = runCatching { fx.repo.createSkill(a, "Eq again", "fr", packId = "fr-en", packSkillId = "maths-eq") }
        assertTrue(duplicate.isFailure)
        // Skills typed by hand have no pack ids and never clash.
        assertNotNull(fx.repo.createSkill(a, "x", "fr"))
        assertNotNull(fx.repo.createSkill(a, "x", "fr"))
    }

    private companion object {
        val STUDY_TABLES = listOf("skill", "source", "card", "review_state", "review_log", "xp_event", "quiz_attempt", "day_progress", "streak_state")
    }
}
