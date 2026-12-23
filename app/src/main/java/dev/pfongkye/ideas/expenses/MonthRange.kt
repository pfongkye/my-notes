package dev.pfongkye.ideas.expenses

import java.time.LocalDate
import java.time.YearMonth

/** A calendar month, as the range of epoch days it covers. Pure JVM. */
data class MonthRange(val yearMonth: YearMonth) {
    val startDay: Long get() = yearMonth.atDay(1).toEpochDay()
    val endDay: Long get() = yearMonth.atEndOfMonth().toEpochDay()

    /** "2025-03", the key used by budgets and alert state. */
    val key: String get() = yearMonth.toString()

    val daysInMonth: Int get() = yearMonth.lengthOfMonth()

    fun previous() = MonthRange(yearMonth.minusMonths(1))

    fun next() = MonthRange(yearMonth.plusMonths(1))

    operator fun contains(epochDay: Long): Boolean = epochDay in startDay..endDay

    companion object {
        fun of(date: LocalDate) = MonthRange(YearMonth.from(date))

        fun ofEpochDay(day: Long) = of(LocalDate.ofEpochDay(day))

        fun parse(key: String): MonthRange? = runCatching { MonthRange(YearMonth.parse(key)) }.getOrNull()
    }
}
