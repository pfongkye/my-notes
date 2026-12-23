package dev.pfongkye.ideas.expenses

import dev.pfongkye.ideas.data.BudgetEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class BudgetStatusTest {
    @Test
    fun levelsFollowTheThresholds() {
        assertEquals(BudgetLevel.OK, BudgetStatus(10000, 7999, 80).level)
        assertEquals(BudgetLevel.WARNING, BudgetStatus(10000, 8000, 80).level)
        assertEquals(BudgetLevel.WARNING, BudgetStatus(10000, 9999, 80).level)
        assertEquals(BudgetLevel.OVER, BudgetStatus(10000, 10000, 80).level)
        assertEquals(BudgetLevel.OVER, BudgetStatus(10000, 15000, 80).level)
    }

    @Test
    fun warnPercentIsConfigurable() {
        assertEquals(BudgetLevel.OK, BudgetStatus(10000, 4999, 50).level)
        assertEquals(BudgetLevel.WARNING, BudgetStatus(10000, 5000, 50).level)
    }

    @Test
    fun remainingAndPercent() {
        val status = BudgetStatus(20000, 5000)
        assertEquals(15000, status.remaining)
        assertEquals(25, status.percent)
        assertEquals(-5000, BudgetStatus(10000, 15000).remaining)
        assertEquals(150, BudgetStatus(10000, 15000).percent)
    }

    @Test
    fun noLimitIsAlwaysOk() {
        assertEquals(BudgetLevel.OK, BudgetStatus(0, 500).level)
        assertEquals(0, BudgetStatus(0, 500).percent)
    }

    @Test
    fun monthBudgetReplacesTheRepeatingOneOfTheSameScope() {
        val repeating = BudgetEntity(id = 1, categoryId = null, month = null, limitMinor = 100)
        val march = BudgetEntity(id = 2, categoryId = null, month = "2025-03", limitMinor = 200)
        val food = BudgetEntity(id = 3, categoryId = 7, month = null, limitMinor = 50)
        val other = BudgetEntity(id = 4, categoryId = 9, month = "2025-04", limitMinor = 60)
        val result = effectiveBudgets(listOf(repeating, march, food, other), "2025-03")
        assertEquals(setOf(2L, 3L), result.map { it.id }.toSet())
        assertEquals(setOf(1L, 3L), effectiveBudgets(listOf(repeating, march, food), "2025-04").map { it.id }.toSet())
    }
}
