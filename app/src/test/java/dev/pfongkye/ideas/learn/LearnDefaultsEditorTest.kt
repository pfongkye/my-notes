package dev.pfongkye.ideas.learn

import dev.pfongkye.ideas.learn.profile.ContentLanguage
import dev.pfongkye.ideas.learn.profile.LearnerKind
import dev.pfongkye.ideas.learn.profile.LearnerProfile
import dev.pfongkye.ideas.learn.profile.ParentAction
import dev.pfongkye.ideas.learn.profile.ParentGate
import dev.pfongkye.ideas.learn.settings.DefaultsEdit
import dev.pfongkye.ideas.learn.settings.DefaultsField
import dev.pfongkye.ideas.learn.settings.LearnDefaultsEditor
import dev.pfongkye.ideas.learn.settings.LearningDefaults
import dev.pfongkye.ideas.learn.ui.DefaultsDraft
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LearnDefaultsEditorTest {
    private lateinit var fx: LearnFixture
    private val asked = mutableListOf<ParentAction>()
    private var gateAnswer = true
    private lateinit var editor: LearnDefaultsEditor

    @Before
    fun setUp() {
        fx = LearnFixture()
        editor = LearnDefaultsEditor(
            fx.settings,
            object : ParentGate {
                override suspend fun allow(action: ParentAction, profile: LearnerProfile): Boolean {
                    asked += action
                    return gateAnswer
                }
            },
        )
    }

    @After
    fun tearDown() = fx.close()

    private suspend fun adult() = fx.profiles.create("Ana", LearnerKind.ADULT, "", ContentLanguage.EN)!!.id

    private suspend fun child() = fx.profiles.create("Camille", LearnerKind.CHILD, "CM2", ContentLanguage.FR)!!.id

    private suspend fun stored(id: String) = fx.settings.load(id)!!.defaults

    @Test
    fun theChildDailyCapDefaultIsThirtyMinutesAndHardFirstFollowsTheSpec() {
        assertEquals(30, LearningDefaults.forKind(LearnerKind.CHILD).dailyTimeCapMinutes)
        assertEquals(0, LearningDefaults.forKind(LearnerKind.ADULT).dailyTimeCapMinutes)
        assertTrue(LearningDefaults.forKind(LearnerKind.ADULT).hardFirst)
        assertFalse(LearningDefaults.forKind(LearnerKind.CHILD).hardFirst)
    }

    @Test
    fun anAdultSavesEveryEditableValueWithoutAskingTheGate() = runBlocking {
        val id = adult()
        val values = stored(id).copy(
            targetRetentionPercent = 85, newCardsPerDay = 20, maxReviewsPerDay = 150, sessionMinutes = 40, interleavingEnabled = false,
            interleavingMix = 4, quizSize = 12, difficultyAuto = false, fixedDifficultyLevel = 3, remindersEnabled = true,
            streakFreezePerWeek = 3, hardFirst = false, dailyTimeCapMinutes = 60,
        )
        assertEquals(DefaultsEdit.Saved, editor.save(id, values))
        assertEquals(values, stored(id))
        assertTrue(asked.isEmpty())
    }

    @Test
    fun aChildChangeGoesThroughTheParentGateAndIsRefusedWhenItSaysNo() = runBlocking {
        val id = child()
        val values = stored(id).copy(dailyTimeCapMinutes = 45)
        gateAnswer = false
        assertEquals(DefaultsEdit.Denied, editor.save(id, values))
        assertEquals(DefaultsEdit.Denied, editor.reset(id))
        assertEquals(listOf(ParentAction.CHANGE_CHILD_SETTINGS, ParentAction.CHANGE_CHILD_SETTINGS), asked)
        assertEquals(30, stored(id).dailyTimeCapMinutes)
        gateAnswer = true
        assertEquals(DefaultsEdit.Saved, editor.save(id, values))
        assertEquals(45, stored(id).dailyTimeCapMinutes)
    }

    @Test
    fun valuesOutsideTheirRangeAreRefusedAndNothingIsWritten() = runBlocking {
        val id = adult()
        val before = stored(id)
        val bad = before.copy(targetRetentionPercent = 100, newCardsPerDay = 201, maxReviewsPerDay = 0, sessionMinutes = 4, interleavingMix = 5,
            quizSize = 2, fixedDifficultyLevel = 5, streakFreezePerWeek = 8, dailyTimeCapMinutes = 3)
        val result = editor.save(id, bad) as DefaultsEdit.Invalid
        assertEquals(DefaultsField.entries.toSet(), result.fields.toSet())
        assertEquals(before, stored(id))
        assertEquals(DefaultsEdit.Invalid(listOf(DefaultsField.RETENTION)), editor.save(id, before.copy(targetRetentionPercent = 69)))
        assertTrue(asked.isEmpty())
    }

    @Test
    fun boundsAreAcceptedAndZeroMeansNoCap() {
        val d = LearningDefaults.forKind(LearnerKind.ADULT)
        for (field in DefaultsField.entries) {
            assertTrue(field.accepts(field.min))
            assertTrue(field.accepts(field.max))
            assertFalse(field.accepts(field.min - 1))
            assertFalse(field.accepts(field.max + 1))
        }
        assertTrue(DefaultsField.DAILY_CAP.accepts(0))
        assertFalse(DefaultsField.DAILY_CAP.accepts(4))
        assertFalse(DefaultsField.NEW_CARDS.accepts(-1))
        assertTrue(d.invalidFields().isEmpty())
        assertTrue(LearningDefaults.forKind(LearnerKind.CHILD).invalidFields().isEmpty())
    }

    @Test
    fun resetRestoresTheDefaultsOfTheProfileKind() = runBlocking {
        val adultId = adult()
        val childId = child()
        editor.save(adultId, stored(adultId).copy(newCardsPerDay = 99, hardFirst = false))
        editor.save(childId, stored(childId).copy(dailyTimeCapMinutes = 0, quizSize = 20))
        assertEquals(DefaultsEdit.Saved, editor.reset(adultId))
        assertEquals(DefaultsEdit.Saved, editor.reset(childId))
        assertEquals(LearningDefaults.forKind(LearnerKind.ADULT), stored(adultId))
        assertEquals(LearningDefaults.forKind(LearnerKind.CHILD), stored(childId))
        assertEquals(DefaultsEdit.NoProfile, editor.reset("nobody"))
        assertEquals(DefaultsEdit.NoProfile, editor.save("nobody", LearningDefaults.forKind(LearnerKind.ADULT)))
    }

    @Test
    fun theValuesAreStoredPerProfile() = runBlocking {
        val a = adult()
        val b = fx.profiles.create("Bo", LearnerKind.ADULT, "", ContentLanguage.EN)!!.id
        editor.save(a, stored(a).copy(quizSize = 20))
        assertEquals(20, stored(a).quizSize)
        assertEquals(10, stored(b).quizSize)
    }

    @Test
    fun aMissingNewKeyFallsBackToTheKindDefault() = runBlocking {
        // A profile created before these keys existed has none of the three new rows.
        val id = adult()
        fx.db.dao().removeSetting(id, "default.hard_first")
        fx.db.dao().removeSetting(id, "default.interleaving_enabled")
        fx.db.dao().removeSetting(id, "default.fixed_difficulty_level")
        val d = stored(id)
        assertTrue(d.hardFirst)
        assertTrue(d.interleavingEnabled)
        assertEquals(1, d.fixedDifficultyLevel)
    }

    @Test
    fun theDraftOfTheScreenParsesNumbersAndFlagsTypos() {
        val base = LearningDefaults.forKind(LearnerKind.ADULT)
        val draft = DefaultsDraft.from(base)
        assertEquals(base, draft.toDefaults(base))
        assertTrue(draft.invalid(base).isEmpty())
        val typo = draft.copy(numbers = draft.numbers + (DefaultsField.NEW_CARDS to "") + (DefaultsField.QUIZ_SIZE to "999"))
        assertEquals(setOf(DefaultsField.NEW_CARDS, DefaultsField.QUIZ_SIZE), typo.invalid(base))
        assertEquals(-1, typo.toDefaults(base).newCardsPerDay)
        // Hidden fields are not flagged: mix while interleaving is off, level while the difficulty is Auto.
        val hidden = draft.copy(
            numbers = draft.numbers + (DefaultsField.MIX to "9") + (DefaultsField.FIXED_LEVEL to "9"),
            interleaving = false, auto = true,
        )
        assertTrue(hidden.invalid(base).isEmpty())
        assertEquals(setOf(DefaultsField.MIX, DefaultsField.FIXED_LEVEL), hidden.copy(interleaving = true, auto = false).invalid(base))
    }
}
