package dev.pfongkye.ideas.expenses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import dev.pfongkye.ideas.expenses.BudgetLevel.OK
import dev.pfongkye.ideas.expenses.BudgetLevel.OVER
import dev.pfongkye.ideas.expenses.BudgetLevel.WARNING

class BudgetAlertsTest {
    @Test
    fun crossingTheWarningNotifiesOnce() {
        assertEquals(WARNING, BudgetAlerts.evaluate(OK, WARNING, OK))
        assertNull(BudgetAlerts.evaluate(OK, WARNING, WARNING))
        assertNull(BudgetAlerts.evaluate(WARNING, WARNING, WARNING))
    }

    @Test
    fun crossingTheLimitNotifiesEvenAfterTheWarning() {
        assertEquals(OVER, BudgetAlerts.evaluate(WARNING, OVER, WARNING))
        assertEquals(OVER, BudgetAlerts.evaluate(OK, OVER, OK))
        assertNull(BudgetAlerts.evaluate(OVER, OVER, OVER))
    }

    @Test
    fun goingDownAndUpAgainDoesNotRepeat() {
        assertNull(BudgetAlerts.evaluate(OK, WARNING, OVER))
        assertNull(BudgetAlerts.evaluate(WARNING, OVER, OVER))
    }

    @Test
    fun fallingOrStayingOkNeverNotifies() {
        assertNull(BudgetAlerts.evaluate(OVER, OK, OK))
        assertNull(BudgetAlerts.evaluate(OK, OK, OK))
    }
}
