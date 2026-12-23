package dev.pfongkye.ideas.expenses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class MonthRangeTest {
    @Test
    fun coversTheWholeMonth() {
        val feb = MonthRange.of(LocalDate.of(2024, 2, 10))
        assertEquals(LocalDate.of(2024, 2, 1).toEpochDay(), feb.startDay)
        assertEquals(LocalDate.of(2024, 2, 29).toEpochDay(), feb.endDay)
        assertEquals("2024-02", feb.key)
        assertTrue(LocalDate.of(2024, 2, 29).toEpochDay() in feb)
        assertFalse(LocalDate.of(2024, 3, 1).toEpochDay() in feb)
    }

    @Test
    fun movesAcrossYears() {
        val jan = MonthRange.of(LocalDate.of(2025, 1, 5))
        assertEquals("2024-12", jan.previous().key)
        assertEquals("2025-02", jan.next().key)
        assertEquals(jan, MonthRange.parse("2025-01"))
        assertNull(MonthRange.parse("nope"))
    }
}
