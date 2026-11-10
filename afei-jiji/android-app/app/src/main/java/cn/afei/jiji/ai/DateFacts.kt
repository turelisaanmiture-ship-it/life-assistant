package cn.afei.jiji.ai

import java.time.Clock
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.*

object DateFacts {
    fun weekday(day: LocalDate) = "星期" + "一二三四五六日"[day.dayOfWeek.value - 1]
    fun label(day: LocalDate) = "$day ${weekday(day)}"
    fun snapshot(clock: Clock): JsonObject = ZonedDateTime.now(clock).let { now -> buildJsonObject {
        val day = now.toLocalDate()
        put("local_datetime", now.withNano(0).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)); put("date", day.toString())
        put("time", now.toLocalTime().withSecond(0).withNano(0).toString()); put("zone_id", now.zone.id); put("utc_offset", now.offset.id)
        put("weekday", day.dayOfWeek.value); put("weekday_name", weekday(day))
        put("tomorrow", label(day.plusDays(1))); put("yesterday", label(day.minusDays(1))); put("source", "用户手机系统时钟与程序日历计算")
    } }
    fun issue(answer: String, clock: Clock): String? {
        val prose = answer.replace(Regex("“[^”]*”|‘[^’]*’|\"[^\"]*\"|```[\\s\\S]*?```"), "")
        val day = LocalDate.now(clock)
        val current = Regex("(?:今天|今日)(?:正好|刚好|恰好)?(?:是|为)?[，,\\s]*(?:星期|周|礼拜)([一二三四五六日天])")
        val wrongCurrent = current.findAll(prose).any { "一二三四五六日".indexOf(it.groupValues[1].replace('天', '日')) + 1 != day.dayOfWeek.value }
        val dated = Regex("(\\d{4}-\\d{2}-\\d{2})[（(，,、\\s]*(?:星期|周|礼拜)([一二三四五六日天])")
        val wrongDated = dated.findAll(prose).any { match -> runCatching {
            LocalDate.parse(match.groupValues[1]).dayOfWeek.value != "一二三四五六日".indexOf(match.groupValues[2].replace('天', '日')) + 1
        }.getOrDefault(false) }
        return if (wrongCurrent || wrongDated) "日期与星期不一致。手机当前是${label(day)}，时区${clock.zone.id}。日期、星期和首次执行日只引用程序结果，不自行猜测。" else null
    }
}
