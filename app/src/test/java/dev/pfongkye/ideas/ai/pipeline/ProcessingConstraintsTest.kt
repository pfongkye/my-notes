package dev.pfongkye.ideas.ai.pipeline

import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.FakeConfig
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.data.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProcessingConstraintsTest {
    private val device = ProcessingMode.ON_DEVICE
    private fun config(vararg modes: Pair<Capability, ProcessingMode>) = FakeConfig(modes = mutableMapOf(*modes))

    private val voice = listOf(MediaKind.AUDIO)
    private val images = listOf(MediaKind.IMAGE, MediaKind.PDF)
    private val mixed = listOf(MediaKind.AUDIO, MediaKind.IMAGE)

    @Test
    fun requiredCapabilitiesFollowTheMedia() {
        assertEquals(setOf(Capability.SPEECH_TO_TEXT, Capability.STRUCTURING), ProcessingConstraints.requiredCapabilities(voice))
        assertEquals(setOf(Capability.IMAGE_READING, Capability.STRUCTURING), ProcessingConstraints.requiredCapabilities(images))
        assertEquals(setOf(Capability.STRUCTURING), ProcessingConstraints.requiredCapabilities(listOf(MediaKind.TEXT)))
        // Voice filling of forms is not a step of a capture.
        assertEquals(Capability.captureSteps, ProcessingConstraints.requiredCapabilities(mixed + MediaKind.PDF))
        assertEquals(Capability.captureSteps, ProcessingConstraints.requiredCapabilities(emptyList()))
    }

    @Test
    fun networkIsRequiredByDefault() {
        listOf(voice, images, mixed).forEach { assertTrue(ProcessingConstraints.requiresNetwork(config(), it)) }
    }

    @Test
    fun voiceNeedsNoNetworkWhenSpeechAndStructuringAreOnDevice() {
        val c = config(Capability.SPEECH_TO_TEXT to device, Capability.STRUCTURING to device)
        assertFalse(ProcessingConstraints.requiresNetwork(c, voice))
        assertTrue(ProcessingConstraints.requiresNetwork(config(Capability.SPEECH_TO_TEXT to device), voice))
        assertTrue(ProcessingConstraints.requiresNetwork(config(Capability.STRUCTURING to device), voice))
    }

    @Test
    fun imageAndPdfNeedNoNetworkWhenImageReadingAndStructuringAreOnDevice() {
        val c = config(Capability.IMAGE_READING to device, Capability.STRUCTURING to device)
        assertFalse(ProcessingConstraints.requiresNetwork(c, images))
        assertTrue(ProcessingConstraints.requiresNetwork(config(Capability.IMAGE_READING to device), images))
        assertTrue(ProcessingConstraints.requiresNetwork(config(Capability.STRUCTURING to device), images))
    }

    @Test
    fun mixedNeedsAllThreeOnDevice() {
        val two = config(Capability.SPEECH_TO_TEXT to device, Capability.STRUCTURING to device)
        assertTrue(ProcessingConstraints.requiresNetwork(two, mixed))
        val three = config(Capability.SPEECH_TO_TEXT to device, Capability.STRUCTURING to device, Capability.IMAGE_READING to device)
        assertFalse(ProcessingConstraints.requiresNetwork(three, mixed))
    }

    @Test
    fun aStepTheCaptureDoesNotNeedDoesNotAddTheNetwork() {
        // Image reading stays in the cloud, but a voice note never reads an image.
        val c = config(Capability.SPEECH_TO_TEXT to device, Capability.STRUCTURING to device)
        assertFalse(ProcessingConstraints.requiresNetwork(c, voice))
        assertTrue(ProcessingConstraints.requiresNetwork(c, mixed))
    }

    @Test
    fun sharedTextOnlyNeedsStructuring() {
        assertFalse(ProcessingConstraints.requiresNetwork(config(Capability.STRUCTURING to device), listOf(MediaKind.TEXT)))
    }

    @Test
    fun onDeviceWorkIsForAnyNeededStepOnTheDevice() {
        assertFalse(ProcessingConstraints.runsOnDevice(config(), voice))
        assertTrue(ProcessingConstraints.runsOnDevice(config(Capability.SPEECH_TO_TEXT to device), voice))
        assertTrue(ProcessingConstraints.runsOnDevice(config(Capability.STRUCTURING to device), voice))
        assertTrue(ProcessingConstraints.runsOnDevice(config(Capability.IMAGE_READING to device), images))
        assertFalse(ProcessingConstraints.runsOnDevice(config(Capability.IMAGE_READING to device), voice))
    }
}
