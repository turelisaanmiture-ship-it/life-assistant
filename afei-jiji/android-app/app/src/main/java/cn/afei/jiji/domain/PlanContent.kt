package cn.afei.jiji.domain

import cn.afei.jiji.data.local.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable data class PlanStep(val id: String, val title: String, val detail: String = "")

object PlanContent {
    fun steps(plan: Plan): List<PlanStep> = Json.decodeFromString(plan.stepsJson)
    fun steps(plan: Plan, progress: PlanProgress?): List<PlanStep> = progress?.stepsSnapshotJson?.let { Json.decodeFromString(it) } ?: steps(plan)
    fun checked(progress: PlanProgress?): Set<String> = progress?.let { Json.decodeFromString<List<String>>(it.completedStepsJson).toSet() } ?: emptySet()
    fun weekdays(plan: Plan): List<Int> = Json.decodeFromString(plan.weekdaysJson)
    fun validateSteps(steps: List<PlanStep>) {
        require(steps.size <= 12 && steps.map { it.id }.distinct().size == steps.size) { "一个计划最多12个动作，动作编号不能重复" }
        require(steps.all { Regex("[A-Za-z0-9_-]{1,40}").matches(it.id) && it.title.isNotBlank() && it.title.length <= 80 && it.detail.length <= 200 }) { "请检查动作名称、说明和编号" }
    }
    fun validate(plan: Plan) {
        validateSteps(steps(plan))
        val days = weekdays(plan)
        require(days.size <= 7 && days.distinct().size == days.size && days.all { it in 1..7 }) { "每周安排日需要在周一至周日内" }
        require(days.isEmpty() || plan.kind == PlanKind.DAILY) { "只有重复计划可指定每周安排日" }
    }
    fun scheduleText(plan: Plan): String = weekdays(plan).takeIf { it.isNotEmpty() }?.sorted()?.joinToString("、", prefix = "每周") { "一二三四五六日"[it - 1].toString() }.orEmpty()
    fun describe(plan: Plan): String = buildString {
        scheduleText(plan).takeIf { it.isNotBlank() }?.let { append("\n$it") }
        steps(plan).forEachIndexed { index, step -> append("\n${index + 1}. ${step.title}${if (step.detail.isBlank()) "" else " · ${step.detail}"}") }
    }
}
