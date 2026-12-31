package dev.pfongkye.ideas.ui

import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CollapsedSectionsTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun sectionsStartOpenAndToggle() {
        val sections = CollapsedSections()
        assertFalse(sections.isCollapsed("day-1"))
        sections.toggle("day-1")
        assertTrue(sections.isCollapsed("day-1"))
        assertFalse(sections.isCollapsed("day-2"))
        sections.toggle("day-1")
        assertFalse(sections.isCollapsed("day-1"))
    }

    @Test
    fun foldedSectionsSurviveARecreation() {
        lateinit var sections: CollapsedSections
        val tester = StateRestorationTester(compose)
        tester.setContent { sections = rememberCollapsedSections() }
        compose.runOnIdle { sections.toggle("cat-2"); sections.toggle("day-9") }
        tester.emulateSavedInstanceStateRestore()
        compose.runOnIdle {
            assertTrue(sections.isCollapsed("cat-2"))
            assertTrue(sections.isCollapsed("day-9"))
            assertFalse(sections.isCollapsed("cat-1"))
        }
    }
}
