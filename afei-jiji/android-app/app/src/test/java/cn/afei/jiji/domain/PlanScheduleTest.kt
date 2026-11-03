package cn.afei.jiji.domain

import cn.afei.jiji.data.local.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class PlanScheduleTest {
    private val today = LocalDate.parse("2026-11-01")
    private fun daily() = Plan(newMeta("epoch", id = "water"), "喝水", PlanKind.DAILY, today.toString(), clock = "10:00")
    private fun change(op: String, day: String = today.toString(), until: String? = null, target: String? = null, clock: String? = null) = Mutation.Schedule("water", op, day, until, target, clock, expectedVersion = 1)
    @Test fun skippingOneOccurrenceKeepsTomorrowAndCanBeRestoredWithoutInventingCompletion() {
        val skipped = PlanSchedule(daily()).adjusted(change("skip"), today)
        assertEquals("skipped", PlanSchedule(skipped).timing(today).state)
        assertNull(PlanSchedule(skipped).timing(today.plusDays(1)).state)
        val row = PlanSchedule(skipped).rows(today, emptyList(), null).single()
        assertFalse(row.done); assertEquals("这次已跳过", row.scheduleDetail)
        val restored = PlanSchedule(skipped).adjusted(change("reset"), today)
        assertNull(PlanSchedule(restored).timing(today).state)
    }
    @Test fun resumingHalfwayThroughAPausePreservesPausedHistoryAndOtherFuturePauses() {
        var plan = PlanSchedule(daily()).adjusted(change("pause", until = "2026-11-07"), today)
        plan = PlanSchedule(plan).adjusted(change("pause", "2026-11-20", "2026-11-22"), today)
        plan = PlanSchedule(plan).adjusted(change("resume", "2026-11-04"), today)
        val schedule = PlanSchedule(plan)
        assertEquals("paused", schedule.timing(today.plusDays(2)).state)
        assertNull(schedule.timing(today.plusDays(3)).state)
        assertEquals("paused", schedule.timing(LocalDate.parse("2026-11-21")).state)
    }
    @Test fun changingFutureTimesPreservesTheOldTimeAndEarlierDays() {
        val plan = PlanSchedule(daily()).adjusted(change("future_time", "2026-11-02", clock = "21:00"), today)
        assertEquals("10:00", plan.clock)
        assertTrue(cn.afei.jiji.app.recordText(plan).contains("21:00"))
        assertEquals("10:00", PlanSchedule(plan).timing(today).clock)
        assertEquals("21:00", PlanSchedule(plan).timing(today.plusDays(1)).clock)
        val cleared = PlanSchedule(plan).adjusted(change("future_time", "2026-11-03"), today)
        assertNull(PlanSchedule(cleared).timing(today.plusDays(2)).clock)
    }
    @Test fun movingADailyOccurrenceDoesNotMergeItWithTheNextDaysOriginalOccurrence() {
        val plan = PlanSchedule(daily()).adjusted(change("move", target = "2026-11-02", clock = "11:00"), today)
        val schedule = PlanSchedule(plan)
        assertEquals("deferred", schedule.rows(today, emptyList(), null).single().scheduleState)
        val rows = schedule.rows(today.plusDays(1), listOf(PlanProgress("water", "2026-11-01", true, 1, 1, 1)), null)
        assertEquals(2, rows.size)
        assertEquals(2, rows.map { it.sourceDay }.distinct().size)
        assertEquals(1, rows.count { it.done })
        assertEquals("11:00", rows.single { it.sourceDay == today }.displayClock)
        assertEquals("10:00", rows.single { it.sourceDay != today }.displayClock)
    }
    @Test fun aMovedDayPlanIsVisibleBeyondItsOriginalEndDate() {
        val plan = daily().copy(kind = PlanKind.DAY, endDate = today.toString())
        val moved = PlanSchedule(plan).adjusted(change("move", target = "2026-11-03"), today)
        val row = sortedPlans(listOf(moved), emptyList(), emptyList(), today.plusDays(2)).single()
        assertTrue(row.visible); assertEquals(today, row.sourceDay)
        assertFalse(planNeedsAttention(moved, emptyList(), emptyList(), today.plusDays(1)))
    }
    @Test fun anExplicitOneTimeClockOverridesTheFutureRuleOnlyForThatOccurrence() {
        var plan = PlanSchedule(daily()).adjusted(change("future_time", clock = "21:00"), today)
        plan = PlanSchedule(plan).adjusted(change("time", clock = "08:30"), today)
        assertEquals("08:30", PlanSchedule(plan).timing(today).clock)
        assertEquals("21:00", PlanSchedule(plan).timing(today.plusDays(1)).clock)
    }
    @Test fun invalidPastFutureRulesAndBackwardMovesAreRejected() {
        assertTrue(runCatching { PlanSchedule(daily()).adjusted(change("future_time", "2026-10-31", clock = "21:00"), today) }.isFailure)
        assertTrue(runCatching { PlanSchedule(daily()).adjusted(change("move", target = "2026-10-31"), today) }.isFailure)
        assertTrue(runCatching { PlanSchedule(daily()).adjusted(change("pause", until = "2026-10-31"), today) }.isFailure)
    }
}
