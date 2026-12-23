package dev.pfongkye.ideas.expenses

import android.speech.SpeechRecognizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechErrorsTest {
    @Test
    fun errorsMapToTheMessageTheUserSees() {
        assertEquals(SpeechFailure.NO_MATCH, SpeechErrors.failureOf(SpeechRecognizer.ERROR_NO_MATCH))
        assertEquals(SpeechFailure.NO_MATCH, SpeechErrors.failureOf(SpeechRecognizer.ERROR_SPEECH_TIMEOUT))
        assertEquals(SpeechFailure.NO_PERMISSION, SpeechErrors.failureOf(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS))
        assertEquals(SpeechFailure.NETWORK, SpeechErrors.failureOf(SpeechRecognizer.ERROR_NETWORK))
        assertEquals(SpeechFailure.LANGUAGE, SpeechErrors.failureOf(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED))
        assertEquals(SpeechFailure.OTHER, SpeechErrors.failureOf(SpeechRecognizer.ERROR_AUDIO))
    }

    @Test
    fun missingLanguagePackMakesTheOnDeviceRecogniserUnusable() {
        assertTrue(SpeechErrors.isOnDeviceUnusable(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE))
        assertTrue(SpeechErrors.isOnDeviceUnusable(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED))
        assertFalse(SpeechErrors.isOnDeviceUnusable(SpeechRecognizer.ERROR_NO_MATCH))
    }
}
