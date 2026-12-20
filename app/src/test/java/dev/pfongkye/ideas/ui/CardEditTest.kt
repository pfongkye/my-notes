package dev.pfongkye.ideas.ui

import dev.pfongkye.ideas.ai.AiConfig
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.data.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CardEditTest {
    private val base = CardEditForm("T", "S", "B", "a, b", "q1\nq2")

    @Test
    fun parseTagsTrimsDropsBlanksAndDuplicates() {
        assertEquals(listOf("a", "b", "c d"), parseTags(" a, b ,, A,\n c d "))
        assertTrue(parseTags("  ,, ").isEmpty())
    }

    @Test
    fun parseQuestionsSplitsLines() {
        assertEquals(listOf("q1", "q2"), parseQuestions("q1\n\n  q2  \r\n"))
        assertTrue(parseQuestions("").isEmpty())
    }

    @Test
    fun textRoundTrips() {
        assertEquals(listOf("x", "y"), parseTags(tagsToText(listOf("x", "y"))))
        assertEquals(listOf("one", "two"), parseQuestions(questionsToText(listOf("one", "two"))))
    }

    @Test
    fun nothingChangedGivesEmptySet() {
        assertTrue(changedFields(base, base.copy(tags = "a,  b", questions = "q1\n\nq2")).isEmpty())
    }

    @Test
    fun changedFieldsNamesEachEditedField() {
        assertEquals(setOf("title"), changedFields(base, base.copy(title = "New")))
        assertEquals(setOf("summary", "body"), changedFields(base, base.copy(summary = "x", body = "y")))
        assertEquals(setOf("tags"), changedFields(base, base.copy(tags = "a, b, c")))
        assertEquals(setOf("questions"), changedFields(base, base.copy(questions = "q1")))
        assertEquals(
            setOf("title", "summary", "body", "tags", "questions"),
            changedFields(base, CardEditForm("1", "2", "3", "4", "5")),
        )
    }

    private class FakeConfig(
        override val onDeviceOnly: Boolean = false,
        private val mode: ProcessingMode = ProcessingMode.CLOUD,
        private val speechMode: ProcessingMode = mode,
    ) : AiConfig {
        override val speechLanguageTag: String? = null
        override fun mode(capability: Capability) = if (capability == Capability.SPEECH_TO_TEXT) speechMode else mode
        override fun provider(capability: Capability) = Provider.GEMINI
        override fun model(capability: Capability, provider: Provider) = "m"
    }

    @Test
    fun queuedReasonPicksTheMostSpecificCause() {
        assertEquals(QueuedReason.ON_DEVICE_ONLY, queuedReason(FakeConfig(onDeviceOnly = true)) { true })
        assertEquals(QueuedReason.ON_DEVICE_MODE, queuedReason(FakeConfig(mode = ProcessingMode.ON_DEVICE), onDeviceReady = { false }) { true })
        assertEquals(QueuedReason.MISSING_KEY, queuedReason(FakeConfig()) { false })
        assertEquals(QueuedReason.WAITING, queuedReason(FakeConfig()) { true })
    }

    @Test
    fun speechOnDeviceNeedsNoKeyAndIsNotReportedAsUnavailable() {
        val config = FakeConfig(speechMode = ProcessingMode.ON_DEVICE)
        val voice = setOf(Capability.SPEECH_TO_TEXT)
        assertEquals(QueuedReason.WAITING, queuedReason(config, voice) { false })
        // Structuring is cloud and has no key.
        assertEquals(QueuedReason.MISSING_KEY, queuedReason(config) { false })
        assertEquals(QueuedReason.ON_DEVICE_ONLY, queuedReason(FakeConfig(onDeviceOnly = true, speechMode = ProcessingMode.ON_DEVICE)) { true })
    }

    @Test
    fun queuedReasonOnlyChecksTheStepsACaptureNeeds() {
        val imageOff = object : AiConfig by FakeConfig() {
            override fun mode(capability: Capability) =
                if (capability == Capability.IMAGE_READING) ProcessingMode.ON_DEVICE else ProcessingMode.CLOUD
        }
        val voice = requiredCapabilities(listOf(MediaKind.AUDIO))
        val image = requiredCapabilities(listOf(MediaKind.IMAGE))
        assertEquals(QueuedReason.WAITING, queuedReason(imageOff, voice) { true })
        assertEquals(QueuedReason.ON_DEVICE_MODE, queuedReason(imageOff, image, onDeviceReady = { false }) { true })
        assertEquals(QueuedReason.ON_DEVICE_MODE, queuedReason(imageOff, onDeviceReady = { false }) { true })
    }

    @Test
    fun onDeviceStepWithAnInstalledModelIsNotHeldUpByTheModeNorByAKey() {
        val onDevice = FakeConfig(mode = ProcessingMode.ON_DEVICE)
        assertEquals(QueuedReason.WAITING, queuedReason(onDevice, onDeviceReady = { true }) { false })
        // Only the steps that are on-device are checked for a model.
        assertEquals(QueuedReason.ON_DEVICE_MODE, queuedReason(onDevice, onDeviceReady = { it != Capability.IMAGE_READING }) { true })
    }

    @Test
    fun requiredCapabilitiesFollowTheMedia() {
        assertEquals(setOf(Capability.STRUCTURING, Capability.SPEECH_TO_TEXT), requiredCapabilities(listOf(MediaKind.AUDIO)))
        assertEquals(setOf(Capability.STRUCTURING), requiredCapabilities(listOf(MediaKind.TEXT)))
        assertEquals(
            setOf(Capability.STRUCTURING, Capability.SPEECH_TO_TEXT, Capability.IMAGE_READING),
            requiredCapabilities(listOf(MediaKind.AUDIO, MediaKind.PDF)),
        )
    }
}
