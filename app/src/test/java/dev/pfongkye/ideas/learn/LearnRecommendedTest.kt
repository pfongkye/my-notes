package dev.pfongkye.ideas.learn

import dev.pfongkye.ideas.learn.profile.LearnerKind
import dev.pfongkye.ideas.learn.settings.LearnProvider
import dev.pfongkye.ideas.learn.settings.LearnRecommended
import dev.pfongkye.ideas.learn.settings.LearnStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LearnRecommendedTest {
    @Test
    fun adultDefaultsFollowTheTableOfSection6() {
        val cheap = LearnRecommended.recommended(LearnStep.CARD_GENERATION, LearnProvider.OPENROUTER)
        assertEquals(2, cheap.size)
        listOf(LearnStep.CARD_GENERATION, LearnStep.DOCUMENT_READING, LearnStep.GRADING, LearnStep.TUTOR, LearnStep.TRANSLATION).forEach {
            val choice = LearnRecommended.defaultFor(it, LearnerKind.ADULT)
            assertEquals(LearnProvider.OPENROUTER, choice.provider)
            assertEquals(cheap.first(), choice.model)
        }
        val tree = LearnRecommended.defaultFor(LearnStep.TREE_SCAFFOLDING, LearnerKind.ADULT)
        assertEquals(LearnProvider.OPENROUTER, tree.provider)
        assertTrue(tree.model.isNotBlank() && tree.model !in cheap)
    }

    @Test
    fun childDefaultsAreOnDeviceAndEmbeddingsAreOffForEveryone() {
        LearnStep.entries.filter { it != LearnStep.EMBEDDINGS }.forEach {
            assertEquals(LearnProvider.ON_DEVICE, LearnRecommended.defaultFor(it, LearnerKind.CHILD).provider)
        }
        LearnerKind.entries.forEach { assertEquals(LearnProvider.OFF, LearnRecommended.defaultFor(LearnStep.EMBEDDINGS, it).provider) }
        assertTrue(LearnStep.EMBEDDINGS.canBeOff)
        assertTrue(LearnStep.entries.filter { it != LearnStep.EMBEDDINGS }.none { it.canBeOff })
    }

    @Test
    fun openAiModelIdsAreTypedByTheUser() {
        assertTrue(LearnStep.entries.all { LearnRecommended.recommended(it, LearnProvider.OPENAI).isEmpty() })
        assertEquals("", LearnRecommended.modelFor(LearnStep.GRADING, LearnProvider.OPENAI))
    }
}
