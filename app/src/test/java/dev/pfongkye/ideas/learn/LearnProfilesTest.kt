package dev.pfongkye.ideas.learn

import dev.pfongkye.ideas.learn.profile.ContentLanguage
import dev.pfongkye.ideas.learn.profile.LearnAvatar
import dev.pfongkye.ideas.learn.profile.LearnerKind
import dev.pfongkye.ideas.learn.settings.GeneratedCardsReview
import dev.pfongkye.ideas.learn.settings.LearnProvider
import dev.pfongkye.ideas.learn.settings.LearnStep
import dev.pfongkye.ideas.learn.settings.LearningDefaults
import dev.pfongkye.ideas.learn.settings.ModulePrivacy
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LearnProfilesTest {
    private lateinit var fx: LearnFixture

    @Before
    fun setUp() {
        fx = LearnFixture()
    }

    @After
    fun tearDown() = fx.close()

    @Test
    fun createStoresTheProfileFieldsTrimmed() = runBlocking {
        val p = fx.profiles.create("  Camille ", LearnerKind.CHILD, " CM2 ", ContentLanguage.FR, LearnAvatar.TEAL)!!
        val read = fx.profiles.get(p.id)!!
        assertEquals("Camille", read.name)
        assertEquals("CM2", read.level)
        assertEquals(LearnerKind.CHILD, read.kind)
        assertEquals(ContentLanguage.FR, read.contentLanguage)
        assertEquals(LearnAvatar.TEAL, read.avatar)
        assertEquals(listOf(read), fx.profiles.list())
    }

    @Test
    fun blankNameIsRefused() = runBlocking {
        assertNull(fx.profiles.create("   ", LearnerKind.ADULT, "", ContentLanguage.EN))
        assertTrue(fx.profiles.list().isEmpty())
    }

    @Test
    fun renameChangesOnlyTheName() = runBlocking {
        val p = fx.profiles.create("Ana", LearnerKind.ADULT, "L2", ContentLanguage.EN, LearnAvatar.RED)!!
        assertTrue(fx.profiles.rename(p.id, " Anaïs "))
        val read = fx.profiles.get(p.id)!!
        assertEquals("Anaïs", read.name)
        assertEquals("L2", read.level)
        assertEquals(ContentLanguage.EN, read.contentLanguage)
        assertEquals(LearnAvatar.RED, read.avatar)
        assertFalse(fx.profiles.rename(p.id, " "))
        assertFalse(fx.profiles.rename("missing", "X"))
        assertEquals("Anaïs", fx.profiles.get(p.id)!!.name)
    }

    @Test
    fun updateChangesLevelLanguageAndAvatarButNotTheKind() = runBlocking {
        val p = fx.profiles.create("Ana", LearnerKind.ADULT, "L2", ContentLanguage.EN)!!
        assertTrue(fx.profiles.update(p.id, "Ana", "M1", ContentLanguage.FR, LearnAvatar.GREEN))
        val read = fx.profiles.get(p.id)!!
        assertEquals("M1", read.level)
        assertEquals(ContentLanguage.FR, read.contentLanguage)
        assertEquals(LearnAvatar.GREEN, read.avatar)
        assertEquals(LearnerKind.ADULT, read.kind)
    }

    @Test
    fun deleteRemovesTheProfileAndItsSettingsOnly() = runBlocking {
        val a = fx.profiles.create("A", LearnerKind.ADULT, "", ContentLanguage.FR)!!
        val b = fx.profiles.create("B", LearnerKind.CHILD, "", ContentLanguage.FR)!!
        fx.profiles.delete(a.id)
        assertNull(fx.profiles.get(a.id))
        assertTrue(fx.db.dao().settings(a.id).isEmpty())
        assertNotNull(fx.profiles.get(b.id))
        assertFalse(fx.db.dao().settings(b.id).isEmpty())
    }

    @Test
    fun adultProfileGetsTheAdultDefaults() = runBlocking {
        val p = fx.profiles.create("Ana", LearnerKind.ADULT, "", ContentLanguage.EN)!!
        val s = fx.settings.load(p.id)!!
        val d = s.defaults
        assertEquals(LearningDefaults.forKind(LearnerKind.ADULT), d)
        assertEquals(90, d.targetRetentionPercent)
        assertEquals(10, d.newCardsPerDay)
        assertEquals(100, d.maxReviewsPerDay)
        assertEquals(25, d.sessionMinutes)
        assertEquals(3, d.interleavingMix)
        assertEquals(10, d.quizSize)
        assertEquals(GeneratedCardsReview.OWNER, d.generatedCardsReview)
        assertFalse(d.remindersEnabled)
        assertEquals(1, d.streakFreezePerWeek)
        assertEquals(ModulePrivacy.FOLLOW, s.privacy)
        assertEquals(LearnProvider.OPENROUTER, s.step(LearnStep.CARD_GENERATION).provider)
    }

    @Test
    fun childProfileGetsTheChildDefaultsOnDevice() = runBlocking {
        val p = fx.profiles.create("Léo", LearnerKind.CHILD, "CE2", ContentLanguage.FR)!!
        val s = fx.settings.load(p.id)!!
        val d = s.defaults
        assertEquals(LearningDefaults.forKind(LearnerKind.CHILD), d)
        assertEquals(90, d.targetRetentionPercent)
        assertEquals(5, d.newCardsPerDay)
        assertEquals(40, d.maxReviewsPerDay)
        assertEquals(15, d.sessionMinutes)
        assertEquals(2, d.interleavingMix)
        assertEquals(8, d.quizSize)
        assertEquals(GeneratedCardsReview.PARENT, d.generatedCardsReview)
        assertFalse(d.remindersEnabled)
        assertEquals(2, d.streakFreezePerWeek)
        assertTrue(d.simplerExplanations)
        assertFalse(d.urlImportAllowed)
        assertTrue(d.dailyTimeCapMinutes > 0)
        assertEquals(ModulePrivacy.ON_DEVICE_ONLY, s.privacy)
        LearnStep.entries.filter { it != LearnStep.EMBEDDINGS }.forEach { assertEquals(LearnProvider.ON_DEVICE, s.step(it).provider) }
        assertEquals(LearnProvider.OFF, s.step(LearnStep.EMBEDDINGS).provider)
    }

    @Test
    fun aChangedDefaultSurvivesAndOthersKeepTheirValue() = runBlocking {
        val p = fx.profiles.create("Ana", LearnerKind.ADULT, "", ContentLanguage.EN)!!
        fx.settings.put(p.id, mapOf(LearningDefaults.PREFIX + "new_cards_per_day" to "20"))
        val d = fx.settings.load(p.id)!!.defaults
        assertEquals(20, d.newCardsPerDay)
        assertEquals(100, d.maxReviewsPerDay)
    }

    @Test
    fun aMissingOrBrokenRowFallsBackToTheDefaultOfTheKind() = runBlocking {
        val p = fx.profiles.create("Léo", LearnerKind.CHILD, "", ContentLanguage.FR)!!
        fx.db.dao().removeSetting(p.id, LearningDefaults.PREFIX + "quiz_size")
        fx.settings.put(p.id, mapOf(LearningDefaults.PREFIX + "session_minutes" to "not a number"))
        val d = fx.settings.load(p.id)!!.defaults
        assertEquals(8, d.quizSize)
        assertEquals(15, d.sessionMinutes)
    }

    @Test
    fun aPrivacyChoiceIsKeptPerProfile() = runBlocking {
        val a = fx.profiles.create("A", LearnerKind.ADULT, "", ContentLanguage.FR)!!
        val b = fx.profiles.create("B", LearnerKind.ADULT, "", ContentLanguage.FR)!!
        fx.settings.setPrivacy(a.id, ModulePrivacy.ON_DEVICE_ONLY, globalOnDeviceOnly = false, confirmed = false)
        assertEquals(ModulePrivacy.ON_DEVICE_ONLY, fx.settings.load(a.id)!!.privacy)
        assertEquals(ModulePrivacy.FOLLOW, fx.settings.load(b.id)!!.privacy)
    }
}
