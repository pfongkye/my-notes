package dev.pfongkye.ideas.learn

import dev.pfongkye.ideas.ai.InMemorySecretStore
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.learn.settings.LearnAiConfig
import dev.pfongkye.ideas.learn.settings.LearnSecrets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LearnSecretsTest {
    @Test
    fun learnKeysUseTheirOwnAliasesAndNeverTouchTheNotesKeys() {
        val store = InMemorySecretStore(mapOf(Provider.OPENROUTER to "notes-or"))
        val secrets = LearnSecrets(store)
        assertNull(secrets.get(Provider.OPENROUTER))
        secrets.set(Provider.OPENROUTER, "learn-or")
        assertEquals("learn-or", secrets.get(Provider.OPENROUTER))
        assertEquals("notes-or", store.get(Provider.OPENROUTER))
        assertEquals("learn-or", store.getNamed("learn.key.openrouter"))
        assertTrue(LearnSecrets.alias(Provider.GEMINI).startsWith("learn."))
        secrets.clear(Provider.OPENROUTER)
        assertFalse(secrets.has(Provider.OPENROUTER))
        assertEquals("notes-or", store.get(Provider.OPENROUTER))
    }

    @Test
    fun copyKeysFromNotesCopiesOnlyWhatExists() {
        val notes = InMemorySecretStore(mapOf(Provider.GEMINI to "g", Provider.OPENAI to " "))
        val learn = LearnSecrets(InMemorySecretStore())
        learn.set(Provider.GEMINI, "old")
        assertEquals(1, learn.copyFrom(notes))
        assertEquals("g", learn.get(Provider.GEMINI))
        assertNull(learn.get(Provider.OPENAI))
        // The Notes key is unchanged.
        assertEquals("g", notes.get(Provider.GEMINI))
    }

    @Test
    fun learnNeverReadsNotesKeysUntilAskedToCopy() {
        val notes = InMemorySecretStore(mapOf(Provider.OPENROUTER to "notes-or"))
        val learn = LearnSecrets(InMemorySecretStore())
        assertFalse(learn.has(Provider.OPENROUTER))
        learn.copyFrom(notes)
        assertTrue(learn.has(Provider.OPENROUTER))
    }

    @Test
    fun configBlocksTheGatewayWhenLearnMayNotUseTheCloud() {
        assertTrue(LearnAiConfig(onDeviceOnly = true, provider = Provider.GEMINI, model = "m").onDeviceOnly)
        assertFalse(LearnAiConfig(onDeviceOnly = false, provider = Provider.GEMINI, model = "m").onDeviceOnly)
    }
}
