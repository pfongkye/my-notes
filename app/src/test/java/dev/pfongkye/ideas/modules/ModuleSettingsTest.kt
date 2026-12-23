package dev.pfongkye.ideas.modules

import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.data.Settings
import dev.pfongkye.ideas.ui.Route
import dev.pfongkye.ideas.ui.RouteSaver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ModuleSettingsTest {
    private fun settings() = Settings(ApplicationProvider.getApplicationContext())

    @Test
    fun noModuleIsEnabledByDefault() {
        assertTrue(settings().enabledModuleIds.isEmpty())
    }

    @Test
    fun enabledFlagPersistsAndCanBeSwitchedOff() {
        settings().setModuleEnabled(AppModule.PDF_FORMS.id, true)
        assertEquals(setOf("pdf_forms"), settings().enabledModuleIds)
        settings().setModuleEnabled(AppModule.PDF_FORMS.id, false)
        assertTrue(settings().enabledModuleIds.isEmpty())
    }

    @Test
    fun expensesModuleCanBeSwitchedOnAlongsidePdf() {
        settings().setModuleEnabled(AppModule.EXPENSES.id, true)
        settings().setModuleEnabled(AppModule.PDF_FORMS.id, true)
        assertEquals(setOf("expenses", "pdf_forms"), settings().enabledModuleIds)
        settings().setModuleEnabled(AppModule.EXPENSES.id, false)
        assertEquals(setOf("pdf_forms"), settings().enabledModuleIds)
    }

    @Test
    fun modulesRouteSurvivesSaveAndRestore() {
        val saved = with(RouteSaver) { androidx.compose.runtime.saveable.SaverScope { true }.save(Route.Modules) }
        assertEquals("modules", saved)
        assertEquals(Route.Modules, RouteSaver.restore("modules"))
    }
}
