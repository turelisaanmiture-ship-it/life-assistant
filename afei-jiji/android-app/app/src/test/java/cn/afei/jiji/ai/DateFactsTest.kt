package cn.afei.jiji.ai

import cn.afei.jiji.data.local.*
import cn.afei.jiji.domain.PlanSchedule
import java.time.*
import org.junit.Test
import org.junit.Assert.*
import kotlinx.serialization.json.*

class DateFactsTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-10T02:49:00Z"), ZoneId.of("Asia/Shanghai"))
    @Test fun aTuesdayHasOneProgramComputedWeekdayAndTheNextWeeklyOccurrenceIsWednesday() {
        val time = DateFacts.snapshot(clock)
        assertEquals("2026-11-10T10:49:00+08:00", time["local_datetime"]!!.jsonPrimitive.content)
        assertEquals(2, time["weekday"]!!.jsonPrimitive.int); assertEquals("星期二", time["weekday_name"]!!.jsonPrimitive.content)
        assertNotNull(DateFacts.issue("今天正好是周一，已经建好了。", clock)); assertNull(DateFacts.issue("今天是星期二。", clock))
        assertNotNull(DateFacts.issue("首次是2026-11-11 星期一。", clock)); assertNull(DateFacts.issue("“今天是周一”这个说法有误。", clock))
        val plan = Plan(newMeta("test"), "测试", PlanKind.DAILY, "2026-11-10", weekdaysJson = "[1,3,5]")
        assertEquals(LocalDate.parse("2026-11-11"), PlanSchedule(plan).nextDay(LocalDate.parse("2026-11-10")))
    }
    @Test fun allSevenDaysAndTimeZoneBoundariesUseTheSameCalendarRules() {
        for (offset in 0L..6L) {
            val day = LocalDate.parse("2026-11-09").plusDays(offset)
            val snapshot = DateFacts.snapshot(Clock.fixed(day.atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant(), ZoneId.of("Asia/Shanghai")))
            assertEquals(day.dayOfWeek.value, snapshot["weekday"]!!.jsonPrimitive.int)
            assertNull(DateFacts.issue("今天是${DateFacts.weekday(day)}。", Clock.fixed(day.atStartOfDay(ZoneOffset.UTC).toInstant(), ZoneOffset.UTC)))
        }
        val instant = Instant.parse("2026-11-09T16:30:00Z")
        assertEquals("2026-11-10", DateFacts.snapshot(Clock.fixed(instant, ZoneId.of("Asia/Shanghai")))["date"]!!.jsonPrimitive.content)
        assertEquals("2026-11-09", DateFacts.snapshot(Clock.fixed(instant, ZoneId.of("America/New_York")))["date"]!!.jsonPrimitive.content)
    }
    @Test fun nextDateHonorsSkipsPausesAndMovesInsteadOfJustLookingAtTheRepeatDays() {
        val plan = Plan(newMeta("test"), "测试", PlanKind.DAILY, "2026-11-10", weekdaysJson = "[1,3,5]", adjustmentsJson = """[{"op":"skip","day":"2026-11-11"},{"op":"pause","day":"2026-11-13","until":"2026-12-01"}]""")
        assertEquals(LocalDate.parse("2026-12-02"), PlanSchedule(plan).nextDay(LocalDate.parse("2026-11-10")))
    }
}
