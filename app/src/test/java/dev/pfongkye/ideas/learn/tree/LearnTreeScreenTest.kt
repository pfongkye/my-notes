package dev.pfongkye.ideas.learn.tree

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.hasContentDescription
import dev.pfongkye.ideas.learn.tree.model.SampleTrees
import dev.pfongkye.ideas.learn.tree.model.TreeNavState
import dev.pfongkye.ideas.learn.tree.model.TreeView
import dev.pfongkye.ideas.learn.tree.ui.LearnTreeDemoScreen
import dev.pfongkye.ideas.ui.IdeasTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Compose tests of the wheel and list hosts with reduced motion, so no animation has to be waited for. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class LearnTreeScreenTest {
    @get:Rule
    val compose = createComposeRule()
    private val tree = SampleTrees.small()

    private fun show(nav: TreeNavState, opened: MutableList<String> = mutableListOf()) = compose.setContent {
        IdeasTheme { LearnTreeDemoScreen(tree = tree, reducedMotion = true, initialNav = nav, onOpenSkill = { opened += it }) }
    }

    @Test
    fun wheelSectorsCarryTalkBackDescriptions() {
        show(TreeNavState(TreeView.WHEEL, "ai"))
        // Title, mastery percent, level, due count, overdue and locked state in one description.
        compose.onNodeWithContentDescription("Machine learning, 45 percent mastered. Level 2. 3 cards due. Reviews overdue").assertExists()
        compose.onNodeWithContentDescription("Agents, 0 percent mastered. Level 0. Locked").assertExists()
    }

    @Test
    fun tappingALeafSectorOpensTheSkill() {
        val opened = mutableListOf<String>()
        show(TreeNavState(TreeView.WHEEL, "ai"), opened)
        compose.onNode(hasContentDescription("Language models", substring = true)).performClick()
        compose.waitForIdle()
        assertEquals(listOf("llm"), opened)
    }

    @Test
    fun tappingASectorWithChildrenRecentresAndTheBreadcrumbGrows() {
        show(TreeNavState(TreeView.WHEEL, "software"))
        compose.onNode(hasContentDescription("Engineering, ", substring = true)).performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Engineering, centre of the wheel", substring = true).assertExists()
        compose.onNodeWithText("Engineering").assertIsDisplayed()
    }

    @Test
    fun hubGoesUpOneLevel() {
        show(TreeNavState(TreeView.WHEEL, "ai"))
        compose.onNodeWithContentDescription("AI, centre of the wheel", substring = true).performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Engineering, centre of the wheel", substring = true).assertExists()
    }

    @Test
    fun jumpToSkillFromSearchInTheWheel() {
        show(TreeNavState(TreeView.WHEEL, "maths"))
        compose.onNodeWithText("Search a skill").performTextInput("kotl")
        compose.onNodeWithText("Software \u203a Languages \u203a Kotlin").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Languages, centre of the wheel", substring = true).assertExists()
        compose.onNodeWithContentDescription("Selected. Kotlin", substring = true).assertExists()
    }

    @Test
    fun listViewShowsTheNodesAndOpensLeaves() {
        val opened = mutableListOf<String>()
        show(TreeNavState(TreeView.LIST), opened)
        compose.onNodeWithContentDescription("Skill list with ${tree.size} skills").assertExists()
        compose.onNodeWithContentDescription("Maths, 55 percent mastered", substring = true).assertExists()
        compose.onNodeWithContentDescription("Algebra, 70 percent mastered", substring = true).assertExists()
        compose.onAllNodesWithText("Linear equations").assertCountEquals1()
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteractionCollection.assertCountEquals1() =
        assertEquals(1, fetchSemanticsNodes().size)
}
