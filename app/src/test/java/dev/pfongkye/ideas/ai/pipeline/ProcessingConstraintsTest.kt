package dev.pfongkye.ideas.ai.pipeline

import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.FakeConfig
import dev.pfongkye.ideas.ai.ProcessingMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProcessingConstraintsTest {
    private fun config(vararg modes: Pair<Capability, ProcessingMode>) = FakeConfig(modes = mutableMapOf(*modes))

    @Test
    fun networkIsRequiredByDefault() {
        assertTrue(ProcessingConstraints.requiresNetwork(config()))
    }

    @Test
    fun speechOnDeviceAloneStillNeedsTheNetworkForStructuring() {
        assertTrue(ProcessingConstraints.requiresNetwork(config(Capability.SPEECH_TO_TEXT to ProcessingMode.ON_DEVICE)))
    }

    @Test
    fun structuringOnDeviceAloneStillNeedsTheNetworkForSpeech() {
        assertTrue(ProcessingConstraints.requiresNetwork(config(Capability.STRUCTURING to ProcessingMode.ON_DEVICE)))
    }

    @Test
    fun noNetworkWhenBothStepsRunOnTheDevice() {
        val both = config(Capability.SPEECH_TO_TEXT to ProcessingMode.ON_DEVICE, Capability.STRUCTURING to ProcessingMode.ON_DEVICE)
        assertFalse(ProcessingConstraints.requiresNetwork(both))
    }

    @Test
    fun onDeviceWorkIsOnlyForOnDeviceSpeech() {
        assertFalse(ProcessingConstraints.runsOnDevice(config()))
        assertTrue(ProcessingConstraints.runsOnDevice(config(Capability.SPEECH_TO_TEXT to ProcessingMode.ON_DEVICE)))
        assertFalse(ProcessingConstraints.runsOnDevice(config(Capability.STRUCTURING to ProcessingMode.ON_DEVICE)))
    }
}
