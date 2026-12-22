package dev.pfongkye.ideas.ui

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.ai.StoredError
import dev.pfongkye.ideas.ai.pipeline.Progress
import dev.pfongkye.ideas.ai.pipeline.ProgressStep
import dev.pfongkye.ideas.ai.pipeline.Where
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProgressTextTest {
    private fun context(tag: String): Context {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val config = Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }
        return base.createConfigurationContext(config)
    }

    @Test
    fun labelsPickTheStringAndNumbers() {
        assertEquals(
            ProgressLabel(R.string.progress_reading_page, listOf(2, 6), R.string.progress_on_device),
            progressLabel(Progress(ProgressStep.ReadingPage(2, 6), Where.DEVICE)),
        )
        assertEquals(R.string.progress_reading, progressLabel(Progress(ProgressStep.ReadingPage(), Where.CLOUD)).stepRes)
        assertEquals(R.string.progress_reading, progressLabel(Progress(ProgressStep.ReadingPage(1, 1), Where.CLOUD)).stepRes)
        assertEquals(R.string.progress_transcribing, progressLabel(Progress(ProgressStep.Transcribing(), Where.CLOUD)).stepRes)
        assertEquals(R.string.progress_transcribing_clip, progressLabel(Progress(ProgressStep.Transcribing(1, 3), Where.DEVICE)).stepRes)
        assertEquals(R.string.progress_in_cloud, progressLabel(Progress(ProgressStep.Diagram, Where.CLOUD)).whereRes)
    }

    @Test
    fun frenchText() {
        val fr = context("fr")
        assertEquals("Lecture de la page 2/6 (sur le téléphone)", progressText(fr, Progress(ProgressStep.ReadingPage(2, 6), Where.DEVICE)))
        assertEquals("Transcription (dans le cloud)", progressText(fr, Progress(ProgressStep.Transcribing(), Where.CLOUD)))
        assertEquals("Diagramme (sur le téléphone)", progressText(fr, Progress(ProgressStep.Diagram, Where.DEVICE)))
        assertEquals("Résumé du chunk 2/4 (sur le téléphone)", progressText(fr, Progress(ProgressStep.Condensing(2, 4), Where.DEVICE)))
        assertEquals("Création de la fiche (dans le cloud)", progressText(fr, Progress(ProgressStep.CreatingCard, Where.CLOUD)))
    }

    @Test
    fun englishText() {
        val en = context("en")
        assertEquals("Reading page 2/6 (on the phone)", progressText(en, Progress(ProgressStep.ReadingPage(2, 6), Where.DEVICE)))
        assertEquals("Creating the card (in the cloud)", progressText(en, Progress(ProgressStep.CreatingCard, Where.CLOUD)))
    }

    @Test
    fun stoppedErrorIsLocalised() {
        val stored = StoredError.encode(StoredError.STOPPED)
        assertEquals("Arrêté", storedErrorText(context("fr"), stored))
        assertEquals("Stopped", storedErrorText(context("en"), stored))
    }
}
