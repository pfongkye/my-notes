package dev.pfongkye.ideas.ui

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.data.ExpenseCategoryEntity
import dev.pfongkye.ideas.expenses.CategoryResult
import dev.pfongkye.ideas.expenses.categoryLabel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The categories screen: add, rename and remove with confirmation, and the labels of removed categories. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h900dp-xxhdpi")
class CategoriesScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val food = ExpenseCategoryEntity(1, "Food", "restaurant", 1, 0, true, key = "Food")
    private val pets = ExpenseCategoryEntity(2, "Pets", "pet", 2, 1, false)
    private val water = ExpenseCategoryEntity(3, "Water", "water", 3, 2, true, key = "Water", archived = true)
    private val calls = mutableListOf<String>()

    private fun typeInto(text: String, clear: Boolean = false) {
        if (clear) compose.onNodeWithText("Name").performTextClearance()
        compose.onNodeWithText("Name").performTextInput(text)
    }

    private fun tap(label: String) = compose.onNodeWithText(label).performClick()

    private fun show(categories: List<ExpenseCategoryEntity>, answer: CategoryResult = CategoryResult.OK) = compose.setContent {
        IdeasTheme {
            CategoriesScreen(
                state = ExpensesState(categories = categories),
                onAdd = { name, done -> calls += "add:$name"; done(answer) },
                onRename = { id, name, done -> calls += "rename:$id:$name"; done(answer) },
                onRemove = { id, done -> calls += "remove:$id"; done(answer) },
                onBack = { calls += "back" },
            )
        }
    }

    @Test
    fun listsActiveCategoriesOnly() {
        show(listOf(food, pets, water))
        compose.onNodeWithText("Food").assertIsDisplayed()
        compose.onNodeWithText("Pets").assertIsDisplayed()
        compose.onAllNodesWithText("Water").assertCountEquals(0)
    }

    @Test
    fun addsACategory() {
        show(listOf(food))
        tap("Add a category")
        typeInto("Gifts")
        tap("Save")
        assertEquals(listOf("add:Gifts"), calls)
        compose.onAllNodesWithText("Name").assertCountEquals(0)
    }

    @Test
    fun showsTheValidationErrorAndKeepsTheEditorOpen() {
        show(listOf(food), CategoryResult.DUPLICATE)
        tap("Add a category")
        typeInto("food")
        tap("Save")
        compose.onNodeWithText("A category with this name already exists.").assertIsDisplayed()
        compose.onNodeWithText("Name").assertIsDisplayed()
    }

    @Test
    fun renamesACategory() {
        show(listOf(food, pets))
        compose.onAllNodesWithText("Rename")[1].performClick()
        compose.onNodeWithText("Rename category").assertIsDisplayed()
        typeInto("Animals", clear = true)
        tap("Save")
        assertEquals(listOf("rename:2:Animals"), calls)
    }

    @Test
    fun removalAsksForConfirmationAndExplainsHistoryKeepsTheName() {
        show(listOf(food, pets))
        compose.onAllNodesWithText("Remove")[1].performClick()
        assertEquals(emptyList<String>(), calls)
        compose.onNodeWithText("Remove Pets?").assertIsDisplayed()
        compose.onNodeWithText("Past expenses keep the name Pets. It will no longer be offered for new expenses, and its budget is deleted.").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(emptyList<String>(), calls)
        compose.onAllNodesWithText("Remove")[1].performClick()
        compose.onAllNodesWithText("Remove").onLast().performClick()
        assertEquals(listOf("remove:2"), calls)
    }

    @Test
    fun theLastCategoryCannotBeRemoved() {
        show(listOf(food, water))
        compose.onNodeWithText("Remove").assertIsNotEnabled()
        compose.onNodeWithText("Rename").assertIsEnabled()
    }

    @Test
    fun archivedCategoriesKeepTheirLabelInEnglishAndFrench() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Water", categoryLabel(base.resources, water))
        val fr = base.createConfigurationContext(android.content.res.Configuration(base.resources.configuration).apply { setLocale(java.util.Locale.FRENCH) })
        assertEquals("Eau", categoryLabel(fr.resources, water))
        // A renamed default shows the typed text.
        assertEquals("Snacks", categoryLabel(fr.resources, food.copy(name = "Snacks", builtin = false)))
    }
}
