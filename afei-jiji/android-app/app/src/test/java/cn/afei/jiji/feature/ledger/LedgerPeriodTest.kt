package cn.afei.jiji.feature.ledger

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class LedgerPeriodTest {
    @Test fun leapDaysMonthEndsAndYearBoundariesUseCalendarPeriods() {
        val leap = LedgerPeriod(LedgerUnit.DAY, LocalDate.parse("2024-02-29"))
        assertEquals(LocalDate.parse("2024-03-01"), leap.shift(1).anchor)
        assertEquals(LocalDate.parse("2024-02-28"), leap.shift(-1).anchor)
        val month = LedgerPeriod(LedgerUnit.MONTH, LocalDate.parse("2024-01-31"))
        assertEquals(LocalDate.parse("2024-02-01"), month.shift(1).start)
        assertEquals(LocalDate.parse("2024-02-29"), month.shift(1).end)
        assertEquals(LocalDate.parse("2024-01-31"), month.shift(1).shift(-1).end)
        val year = LedgerPeriod(LedgerUnit.YEAR, leap.anchor)
        assertEquals(LocalDate.parse("2023-01-01"), year.shift(-1).start)
        assertEquals(LocalDate.parse("2025-12-31"), year.shift(1).end)
    }
    @Test fun filterDatesCannotEscapeTheCurrentUnitOrUseInvalidFormats() {
        val period = LedgerPeriod(LedgerUnit.MONTH, LocalDate.parse("2024-02-29"))
        period.validateRange("2024-02-01", "2024-02-29")
        for ((from, until) in listOf("2024-01-31" to "", "" to "2024-03-01", "2024-02-29" to "2024-02-01", "2024-02-30" to "", "tomorrow" to "")) assertTrue(runCatching { period.validateRange(from, until) }.isFailure)
    }
    @Test fun labelsReflectBothTheChosenUnitAndTheBrowsedDate() {
        val day = LocalDate.parse("2026-11-09")
        for ((unit, now, past) in listOf(Triple(LedgerUnit.DAY, "今日支出", "当日支出"), Triple(LedgerUnit.MONTH, "本月支出", "当月支出"), Triple(LedgerUnit.YEAR, "本年支出", "当年支出"))) {
            val period = LedgerPeriod(unit, day)
            assertEquals(now, period.expenseLabel(day)); assertEquals(past, period.shift(-1).expenseLabel(day))
        }
        assertTrue(runCatching { LedgerPeriod(LedgerUnit.YEAR, LocalDate.of(1, 1, 1)).shift(-1) }.isFailure)
        assertTrue(runCatching { LedgerPeriod(LedgerUnit.DAY, LocalDate.of(9999, 12, 31)).shift(1) }.isFailure)
    }
}
