package dev.pfongkye.ideas.data

import dev.pfongkye.ideas.expenses.ExpenseGrouping
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The grouping of the expenses list is kept between starts of the app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExpenseGroupingSettingsTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)

    @Test
    fun theDefaultIsByDate() {
        assertEquals(ExpenseGrouping.DATE, Settings(context).expenseGrouping)
    }

    @Test
    fun theChoiceSurvivesANewSettingsInstance() {
        Settings(context).expenseGrouping = ExpenseGrouping.CATEGORY
        assertEquals(ExpenseGrouping.CATEGORY, Settings(context).expenseGrouping)
        Settings(context).expenseGrouping = ExpenseGrouping.DATE
        assertEquals(ExpenseGrouping.DATE, Settings(context).expenseGrouping)
    }

    @Test
    fun anUnknownStoredValueFallsBackToDate() {
        prefs.edit().putString("expense_grouping", "WEEK").commit()
        assertEquals(ExpenseGrouping.DATE, Settings(context).expenseGrouping)
    }
}
