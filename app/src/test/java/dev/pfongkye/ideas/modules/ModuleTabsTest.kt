package dev.pfongkye.ideas.modules

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModuleTabsTest {
    @Test
    fun noOptionalModuleMeansNoTabs() {
        assertEquals(emptyList<AppModule>(), ModuleTabs.visible(emptySet()))
    }

    @Test
    fun unknownAndPrimaryIdsDoNotCreateTabs() {
        assertEquals(emptyList<AppModule>(), ModuleTabs.visible(setOf("notes", "removed_module")))
    }

    @Test
    fun enabledModuleAddsTabAfterNotes() {
        assertEquals(listOf(AppModule.NOTES, AppModule.PDF_FORMS), ModuleTabs.visible(setOf(AppModule.PDF_FORMS.id)))
    }

    @Test
    fun selectionFallsBackToNotes() {
        val tabs = ModuleTabs.visible(setOf(AppModule.PDF_FORMS.id))
        assertEquals(AppModule.PDF_FORMS, ModuleTabs.resolveSelected("pdf_forms", tabs))
        assertEquals(AppModule.NOTES, ModuleTabs.resolveSelected(null, tabs))
        assertEquals(AppModule.NOTES, ModuleTabs.resolveSelected("garbage", tabs))
        // The module was switched off while it was selected.
        assertEquals(AppModule.NOTES, ModuleTabs.resolveSelected("pdf_forms", emptyList()))
    }

    @Test
    fun barOnlyOnTopLevelScreens() {
        val tabs = ModuleTabs.visible(setOf(AppModule.PDF_FORMS.id))
        assertTrue(ModuleTabs.showBar(tabs, AppModule.NOTES, notesAtTopLevel = true))
        assertFalse(ModuleTabs.showBar(tabs, AppModule.NOTES, notesAtTopLevel = false))
        assertTrue(ModuleTabs.showBar(tabs, AppModule.PDF_FORMS, notesAtTopLevel = false))
    }

    @Test
    fun barOnlyOnPdfHomeNotInTheEditor() {
        val tabs = ModuleTabs.visible(setOf(AppModule.PDF_FORMS.id))
        assertTrue(ModuleTabs.showBar(tabs, AppModule.PDF_FORMS, notesAtTopLevel = false, pdfAtHome = true))
        assertFalse(ModuleTabs.showBar(tabs, AppModule.PDF_FORMS, notesAtTopLevel = true, pdfAtHome = false))
        // The state of the other module does not matter.
        assertTrue(ModuleTabs.showBar(tabs, AppModule.NOTES, notesAtTopLevel = true, pdfAtHome = false))
    }

    @Test
    fun expensesTabComesAfterPdfAndKeepsTheBar() {
        val tabs = ModuleTabs.visible(setOf(AppModule.EXPENSES.id, AppModule.PDF_FORMS.id))
        assertEquals(listOf(AppModule.NOTES, AppModule.PDF_FORMS, AppModule.EXPENSES), tabs)
        assertEquals(listOf(AppModule.NOTES, AppModule.EXPENSES), ModuleTabs.visible(setOf(AppModule.EXPENSES.id)))
        assertTrue(ModuleTabs.showBar(tabs, AppModule.EXPENSES, notesAtTopLevel = false, pdfAtHome = false))
        assertEquals(AppModule.EXPENSES, ModuleTabs.resolveSelected("expenses", tabs))
        assertEquals(AppModule.NOTES, ModuleTabs.backTarget(AppModule.EXPENSES))
    }

    @Test
    fun noBarWithoutModules() {
        assertFalse(ModuleTabs.showBar(emptyList(), AppModule.NOTES, notesAtTopLevel = true))
    }

    @Test
    fun backGoesToNotesThenLeaves() {
        assertEquals(AppModule.NOTES, ModuleTabs.backTarget(AppModule.PDF_FORMS))
        assertNull(ModuleTabs.backTarget(AppModule.NOTES))
    }

    @Test
    fun idsAreUniqueAndOnlyNotesIsPrimary() {
        assertEquals(AppModule.entries.size, AppModule.entries.map { it.id }.toSet().size)
        assertEquals(listOf(AppModule.NOTES), AppModule.entries.filter { it.primary })
    }
}
