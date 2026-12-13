package dev.pfongkye.ideas.ui

import dev.pfongkye.ideas.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposerStateTest {
    @Test
    fun attachingIsBlockedWhileRecordingBecauseItBackgroundsTheApp() {
        assertTrue(ComposerState().canAttach)
        assertFalse(ComposerState(recording = true).canAttach)
        assertFalse(ComposerState(saving = true).canAttach)
    }

    @Test
    fun everyComposerMessageHasText() {
        ComposerMessage.values().forEach { composerMessageText(it) }
        assertEquals(R.string.composer_recording_stopped, composerMessageText(ComposerMessage.RECORDING_STOPPED))
    }

    @Test
    fun libraryImportReportsSkippedItems() {
        assertEquals(R.string.import_saved, importOutcomeText(ImportOutcome.SAVED))
        assertEquals(R.string.import_saved_some_skipped, importOutcomeText(ImportOutcome.SAVED_SOME_SKIPPED))
        assertEquals(R.string.import_failed, importOutcomeText(ImportOutcome.FAILED))
    }

    @Test
    fun rotationKeepsRecordingButARealStopEndsIt() {
        assertFalse(shouldStopVoiceOnStop(recording = true, changingConfigurations = true))
        assertTrue(shouldStopVoiceOnStop(recording = true, changingConfigurations = false))
        assertFalse(shouldStopVoiceOnStop(recording = false, changingConfigurations = false))
    }
}
