package dev.pfongkye.ideas.ui

import androidx.compose.runtime.saveable.SaverScope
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
    fun drawingIsAllowedWhileRecordingButNotWhileSaving() {
        assertTrue(ComposerState().canDraw)
        assertTrue(ComposerState(recording = true).canDraw)
        assertFalse(ComposerState(saving = true).canDraw)
    }

    @Test
    fun openingTheCanvasIsNotTheAppLeavingTheForeground() {
        // Navigating to the canvas does not stop the activity, so ON_STOP never fires for it.
        // Only a real stop (home button, another app) ends the voice note, and rotation does not.
        assertTrue(shouldStopVoiceOnStop(recording = true, changingConfigurations = false))
        assertFalse(shouldStopVoiceOnStop(recording = true, changingConfigurations = true))
    }

    @Test
    fun drawRoutesSurviveRotationAndProcessDeath() {
        val routes = listOf(
            Route.Draw(DrawTarget.NewCapture),
            Route.Draw(DrawTarget.Composer()),
            Route.Draw(DrawTarget.Composer("drawing:abc.png")),
            Route.Draw(DrawTarget.Card("card-1", "media-1")),
            Route.Composer,
            Route.CardDetail("card-1"),
            Route.Library,
        )
        routes.forEach { route ->
            assertEquals(route, RouteSaver.restore(with(RouteSaver) { SaverScopeForTest.save(route)!! }))
        }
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

private object SaverScopeForTest : SaverScope {
    override fun canBeSaved(value: Any) = true
}
