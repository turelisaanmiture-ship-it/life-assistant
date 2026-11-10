package cn.afei.jiji.domain

import cn.afei.jiji.data.local.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.LocalTime

@Serializable
data class PlanAdjustment(val op: String, val day: String, val until: String? = null, val targetDay: String? = null, val clock: String? = null, val timeHint: String? = null)

/** Exceptions belong to the plan aggregate: versions, backup and undo include them atomically. */
class PlanSchedule(private val plan: Plan) {
    val rules = Json.decodeFromString<List<PlanAdjustment>>(plan.adjustmentsJson)
    data class Timing(val sourceDay: LocalDate, val day: LocalDate, val clock: String?, val timeHint: String?, val state: String?, val pauseUntil: String? = null)
    fun containsSource(day: LocalDate) = day.toString() >= plan.startDate && (plan.endDate == null || day.toString() <= plan.endDate) && (PlanContent.weekdays(plan).isEmpty() || day.dayOfWeek.value in PlanContent.weekdays(plan))
    fun timing(source: LocalDate): Timing {
        val one = rules.lastOrNull { it.op in setOf("skip", "move", "time") && it.day == source.toString() }
        val day = one?.targetDay?.let(LocalDate::parse) ?: source
        val future = rules.filter { it.op == "future_time" && it.day <= day.toString() }.maxByOrNull { it.day }
        val clock = if (one?.op == "time" || one?.clock != null) one.clock else future?.let { it.clock } ?: if (future == null) plan.clock else null
        val hint = if (one?.op == "time" || one?.timeHint != null) one.timeHint else future?.let { it.timeHint } ?: if (future == null) plan.timeHint else null
        val pause = rules.filter { it.op == "pause" && it.day <= day.toString() && (it.until == null || it.until >= day.toString()) }.maxByOrNull { it.until ?: "9999-12-31" }
        return Timing(source, day, clock, hint, if (one?.op == "skip") "skipped" else if (pause != null) "paused" else null, pause?.until)
    }
    fun sources(day: LocalDate): List<LocalDate> = (listOfNotNull(day.takeIf(::containsSource)) + rules.filter { it.op in setOf("move", "time") && it.targetDay == day.toString() }.map { LocalDate.parse(it.day) }).distinct()
    fun rows(day: LocalDate, progress: List<PlanProgress>, event: PlanEvent?): List<PlanDay> = (sources(day) + progress.filter { it.planId == plan.meta.id && it.day == day.toString() }.map { day }).distinct().map { source ->
        val at = timing(source)
        PlanDay(plan, day, progress.firstOrNull { it.planId == plan.meta.id && it.day == source.toString() }, event,
            sourceDay = source, displayClock = at.clock, displayHint = at.timeHint,
            scheduleState = if (at.day != day) "deferred" else at.state,
            scheduleDetail = if (at.day != day) "已推迟至 ${at.day}" else if (at.state == "paused") at.pauseUntil?.let { "暂停至 $it" } ?: "暂停中" else if (at.state == "skipped") "这次已跳过" else if (source != day) "从 $source 推迟到这天" else null)
    }
    fun lastDay(): LocalDate? = plan.endDate?.let(LocalDate::parse)?.let { end -> maxOf(end, rules.mapNotNull { it.targetDay?.let(LocalDate::parse) }.maxOrNull() ?: end) }
    fun nextDay(from: LocalDate): LocalDate? {
        var day = maxOf(from, LocalDate.parse(plan.startDate))
        var regular: LocalDate? = null
        for (attempt in 0..rules.size + 7) {
            val source = (0L..6L).map { day.plusDays(it) }.firstOrNull(::containsSource) ?: break
            val at = timing(source)
            if (at.state == null && at.day == source) { regular = source; break }
            if (at.state == "paused" && at.pauseUntil == null) break
            day = if (at.state == "paused") LocalDate.parse(at.pauseUntil!!).plusDays(1) else source.plusDays(1)
        }
        val moved = rules.filter { it.targetDay != null }.map { LocalDate.parse(it.day) }.filter(::containsSource).map(::timing)
            .filter { it.state == null && it.day >= from }.minOfOrNull { it.day }
        return listOfNotNull(regular, moved).minOrNull()
    }
    fun validate() {
        require(rules.size <= 4000) { "这项计划的调整较多，请拆分后续安排" }
        rules.forEach { rule ->
            require(rule.op in setOf("pause", "skip", "move", "time", "future_time")) { "计划调整类型不正确" }
            val day = LocalDate.parse(rule.day); rule.until?.let { require(LocalDate.parse(it) >= day) }
            rule.clock?.let(LocalTime::parse); require(rule.timeHint == null || rule.timeHint.length <= 100)
            if (rule.op in setOf("skip", "move", "time")) require(containsSource(day)) { "原安排日期不在计划范围内" }
            if (rule.op == "move") require(rule.targetDay != null && LocalDate.parse(rule.targetDay) > day) { "推迟日期需要晚于原安排" }
            rule.targetDay?.let { require(rule.op in setOf("move", "time") && LocalDate.parse(it) > day) { "改期日期不正确" } }
        }
    }
    fun adjusted(change: Mutation.Schedule, today: LocalDate): Plan {
        val day = LocalDate.parse(change.day)
        require(change.op in setOf("pause", "resume", "skip", "reset", "move", "time", "future_time")) { "不支持这种计划调整" }
        if (change.op in setOf("pause", "resume", "future_time")) require(day >= today) { "后续调整不能覆盖过去的安排" }
        if (change.op in setOf("skip", "reset", "move", "time")) require(containsSource(day)) { "请选择这项计划的原安排日期" }
        if (change.op == "move") require(change.targetDay != null && LocalDate.parse(change.targetDay) >= today) { "推迟后的日期不能早于今天" }
        if (change.op == "time") require(timing(day).state != "skipped") { "这次已跳过，请先恢复原安排再改时间" }
        val next = when (change.op) {
            "resume" -> rules.mapNotNull { rule -> if (rule.op == "pause" && rule.day <= change.day && (rule.until == null || rule.until >= change.day)) {
                if (rule.day == change.day) null else rule.copy(until = day.minusDays(1).toString())
            } else rule }
            "reset" -> rules.filterNot { it.day == change.day && it.op in setOf("skip", "move", "time") }
            else -> {
                val before = rules.lastOrNull { it.day == change.day && it.op in setOf("skip", "move", "time") }
                val kept = rules.filterNot { it.day == change.day && if (change.op in setOf("skip", "move", "time")) it.op in setOf("skip", "move", "time") else it.op == change.op }
                kept + PlanAdjustment(change.op, change.day, change.until,
                    if (change.op == "time") before?.targetDay else change.targetDay, change.clock, change.timeHint)
            }
        }
        return plan.copy(adjustmentsJson = Json.encodeToString(next)).also { PlanSchedule(it).validate() }
    }
}

fun Mutation.Schedule.description(): String = when (op) {
    "pause" -> "暂停：$day 起${until?.let { "至 $it" } ?: "直到恢复"}"
    "resume" -> "从 $day 起恢复后续安排"
    "skip" -> "只跳过 $day 这一次"
    "reset" -> "恢复 $day 这一次原安排"
    "move" -> "仅 $day 这一次推迟至 $targetDay ${clock.orEmpty()}"
    "time" -> "仅 $day 这一次改为 ${clock ?: timeHint ?: "不设提醒"}"
    else -> "从 $day 起，后续安排改为 ${clock ?: timeHint ?: "不设提醒"}"
}

fun PlanAdjustment.description(): String = Mutation.Schedule("", op, day, until, targetDay, clock, timeHint, 0).description()
