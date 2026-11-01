package cn.afei.jiji.domain

import cn.afei.jiji.data.local.*
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class RulesTest {
    private val epoch = "test-epoch"
    private fun meta(id: String) = newMeta(epoch, id = id, now = 1)
    @Test fun decimalAmountsRemainExact() {
        assertEquals("0.30", Money.format(Money.parse("0.10") + Money.parse("0.20")))
        listOf("0", "-1", "1.001", "NaN", "1e2", "999999999999999999999").forEach { assertTrue(it, runCatching { Money.parse(it) }.isFailure) }
    }
    @Test fun naturalQuotaPeriodsAndCutoffs() {
        val day = LocalDate.parse("2026-11-01")
        assertEquals(DateRange(LocalDate.parse("2026-10-26"), day), quotaRange("week", day))
        assertEquals(LocalDate.parse("2026-10-31"), monthCutoff(YearMonth.of(2026, 10), day))
        assertEquals(day, monthCutoff(YearMonth.of(2026, 11), day))
        assertNull(monthCutoff(YearMonth.of(2026, 12), day))
    }
    @Test fun completionMovesAfterAllExistingCompletedRows() {
        val day = LocalDate.parse("2026-11-01")
        val plans = listOf("a", "b", "c").map { Plan(meta(it), it, PlanKind.DAILY, "2026-10-01", clock = "08:00") }
        val progress = listOf(PlanProgress("a", day.toString(), true, 5, 1, 1), PlanProgress("c", day.toString(), true, 5, 2, 1))
        assertEquals(listOf("b", "a", "c"), sortedPlans(plans, progress, emptyList(), day).map { it.plan.meta.id })
        val cancelled = progress.map { if (it.planId == "a") it.copy(done = false) else it }
        assertEquals(listOf("a", "b", "c"), sortedPlans(plans, cancelled, emptyList(), day).map { it.plan.meta.id })
    }
    @Test fun goalStateDoesNotRewritePastDailyProgress() {
        val plan = Plan(meta("p"), "跑7公里", PlanKind.WEEK, "2026-11-01", "2026-11-07")
        val events = listOf(PlanEvent("e", "p", "2026-11-04", "achieved", 10, 5))
        assertEquals(1, sortedPlans(listOf(plan), emptyList(), events, LocalDate.parse("2026-11-03")).size)
        assertTrue(sortedPlans(listOf(plan), emptyList(), events, LocalDate.parse("2026-11-04")).single().done)
        assertTrue(sortedPlans(listOf(plan), emptyList(), events, LocalDate.parse("2026-11-05")).isEmpty())
    }
    @Test fun dailyPlanEndsNaturallyAndUnknownTimesStayNull() {
        val today = LocalDate.parse("2026-11-01")
        val daily = Plan(meta("p"), "走一走", PlanKind.DAILY, "2026-10-01", "2026-10-31", timeHint = "早晨")
        assertFalse(planNeedsAttention(daily, emptyList(), emptyList(), today))
        assertTrue(planNeedsAttention(daily.copy(kind = PlanKind.MONTH), emptyList(), emptyList(), today))
        assertNull(daily.clock)
        validateRecord(daily, today)
    }
    @Test fun measurementsAllowMissingMetricWithoutInventingZero() {
        val value = Measurement(meta("m"), "2026-11-01T08:10", "Asia/Shanghai", weightGrams = 71200)
        validateRecord(value, LocalDate.parse("2026-11-01"))
        assertNull(value.fatBasisPoints)
        assertTrue(runCatching { validateRecord(value.copy(weightGrams = null), LocalDate.now()) }.isFailure)
    }
}
