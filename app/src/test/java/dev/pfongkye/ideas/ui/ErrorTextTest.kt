package dev.pfongkye.ideas.ui

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.LowMemoryReason
import dev.pfongkye.ideas.ai.StructuringDiagnostics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ErrorTextTest {
    private fun context(tag: String): Context {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val config = Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }
        return base.createConfigurationContext(config)
    }

    private val gib = 1024L * 1024 * 1024
    private val lowMemory = AiException.OnDeviceLowMemory(
        "Gemma 4 E4B", (3.2 * gib).toLong(), (3.9 * gib).toLong(), LowMemoryReason.LOW_FREE_MEMORY, "Gemma 4 E2B",
    )

    @Test
    fun lowMemoryIsEnglishWithNumbersAdviceAndTheSmallerModel() {
        val text = storedErrorText(context("en"), lowMemory.toStoredError())
        assertEquals(
            "Not enough free memory to run Gemma 4 E4B: 3.2 GB available, about 3.9 GB needed. Close other apps, then tap Retry. " +
                "Gemma 4 E2B needs less memory. To use it for images and PDFs, choose it in Settings → Image and PDF reading.",
            text,
        )
        assertFalse(text.contains("will retry"))
    }

    @Test
    fun lowMemoryIsFrenchWithDecimalCommaAndFrenchUnits() {
        val text = storedErrorText(context("fr"), lowMemory.toStoredError())
        assertTrue(text, text.startsWith("Pas assez de mémoire libre pour lancer Gemma 4 E4B : 3,2 Go disponibles, environ 3,9 Go nécessaires."))
        assertTrue(text, text.contains("Réessayer"))
        assertTrue(text, text.endsWith("dans Réglages → Lecture d'images et de PDF."))
    }

    @Test
    fun lowMemoryWithoutAnAlternativeHasNoSettingsHint() {
        val none = AiException.OnDeviceLowMemory("Gemma 4 E2B", gib, 2 * gib, LowMemoryReason.LOAD_INTERRUPTED)
        val text = storedErrorText(context("en"), none.toStoredError())
        assertFalse(text.contains("Settings"))
        assertTrue(text.endsWith("tap Retry."))
    }

    @Test
    fun deviceTooSmallHasItsOwnText() {
        val e = AiException.OnDeviceLowMemory("Gemma 4 E4B", (7.5 * gib).toLong(), 12 * gib, LowMemoryReason.DEVICE_TOO_SMALL)
        assertEquals(
            "This phone has too little memory for Gemma 4 E4B: 7.5 GB in total, about 12.0 GB needed.",
            storedErrorText(context("en"), e.toStoredError()),
        )
    }

    @Test
    fun everyKeyedOnDeviceErrorIsTranslatedInBothLanguages() {
        val errors = listOf(
            AiException.OnDeviceInputTooLong(), AiException.OnDeviceVisionUnavailable(), AiException.ModelNotInstalled(Capability.STRUCTURING),
            AiException.OnDeviceBusy(), AiException.AudioDecode(), AiException.EmptyTranscript(), AiException.EmptyContent(),
            AiException.MissingMedia(), AiException.MissingAudio(), AiException.Unexpected(RuntimeException()),
        )
        for (e in errors) {
            val stored = e.toStoredError()
            val en = storedErrorText(context("en"), stored)
            val fr = storedErrorText(context("fr"), stored)
            assertFalse(stored, en.startsWith("ERR:"))
            assertFalse(stored, fr.startsWith("ERR:"))
            assertTrue(stored, en != fr)
        }
        assertEquals("Cette capture est trop longue pour être structurée sur l'appareil.", storedErrorText(context("fr"), "ERR:input_too_long"))
    }

    @Test
    fun unknownKeysAndProviderTextAreShownAsTheyAre() {
        assertEquals("ERR:something_new|1", storedErrorText(context("en"), "ERR:something_new|1"))
        assertEquals("The provider rejected the request (HTTP 400)", storedErrorText(context("fr"), "The provider rejected the request (HTTP 400)"))
    }

    @Test
    fun invalidOutputIsTranslatedAndHasTechnicalDetails() {
        val details = StructuringDiagnostics.of("{\"title\":\"cut", "prompt", 400, retry = true)
        val stored = AiException.InvalidOutput("x", details).toStoredError()
        val en = storedErrorText(context("en"), stored)
        val fr = storedErrorText(context("fr"), stored)
        assertFalse(en.startsWith("ERR:"))
        assertTrue(en != fr)
        assertTrue(fr.contains("réessayez"))
        val enDetails = storedErrorDetails(context("en"), stored)!!
        assertTrue(enDetails.contains("13 characters"))
        assertTrue(enDetails.contains("second attempt"))
        assertTrue(storedErrorDetails(context("fr"), stored)!!.contains("13 caractères"))
        assertEquals(null, storedErrorDetails(context("en"), "ERR:busy"))
        assertEquals(null, storedErrorDetails(context("en"), "plain message"))
    }
}
