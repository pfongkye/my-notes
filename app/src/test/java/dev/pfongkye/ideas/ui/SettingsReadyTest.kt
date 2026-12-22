package dev.pfongkye.ideas.ui

import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.ai.Provider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsReadyTest {
    private val cap = CapabilityState(ProcessingMode.ON_DEVICE, Provider.GEMINI, "m")

    private fun state(modelReady: Boolean, imageReady: Boolean) = SettingsUiState(
        onDeviceOnly = false,
        speechToText = cap,
        structuring = cap,
        imageReading = cap,
        keySaved = emptyMap(),
        onDeviceModelReady = modelReady,
        onDeviceImageReady = imageReady,
    )

    @Test
    fun imageReadingIsReadyOnlyWhenAModelCanReadImages() {
        val textOnly = state(modelReady = true, imageReady = false)
        assertTrue(textOnly.onDeviceReady(Capability.STRUCTURING))
        assertFalse(textOnly.onDeviceReady(Capability.IMAGE_READING))
        assertTrue(state(modelReady = true, imageReady = true).onDeviceReady(Capability.IMAGE_READING))
    }
}
