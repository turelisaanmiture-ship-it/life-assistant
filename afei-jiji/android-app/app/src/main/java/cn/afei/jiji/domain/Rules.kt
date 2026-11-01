package cn.afei.jiji.domain

import cn.afei.jiji.data.local.*
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.*
import java.time.temporal.TemporalAdjusters
import java.security.MessageDigest

object Money {
    fun parse(text: String): Long {
        val value = text.trim()
        require(Regex("[0-9]+(?:\\.[0-9]{1,2})?").matches(value)) { "金额请保留最多两位小数" }
        return BigDecimal(value).movePointRight(2).longValueExact().also { require(it in 1..999_999_999_999) { "金额超出可保存范围" } }
    }
    fun format(cents: Long): String = BigDecimal.valueOf(cents, 2).setScale(2).toPlainString()
    fun grams(text: String): Long = BigDecimal(text.trim()).setScale(3, RoundingMode.UNNECESSARY).movePointRight(3).longValueExact().also { require(it in 1..500_000) { "请输入有效体重" } }
    fun fat(text: String): Int = BigDecimal(text.trim()).setScale(2, RoundingMode.UNNECESSARY).movePointRight(2).intValueExact().also { require(it in 1..10_000) { "请输入有效体脂" } }
}

data class DateRange(val start: LocalDate, val end: LocalDate)
fun quotaRange(period: String, day: LocalDate): DateRange = when (period) {
    "day" -> DateRange(day, day)
    "week" -> DateRange(day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)), day.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)))
    "month" -> DateRange(day.withDayOfMonth(1), day.with(TemporalAdjusters.lastDayOfMonth()))
    else -> error("未知配额周期")
}

fun monthCutoff(month: YearMonth, today: LocalDate): LocalDate? = when {
    month > YearMonth.from(today) -> null
    month == YearMonth.from(today) -> today
    else -> month.atEndOfMonth()
}

fun monday(day: LocalDate): LocalDate = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
fun age(birthday: LocalDate, today: LocalDate): Int = Period.between(birthday, today).years.coerceAtLeast(0)
fun sha256(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
fun memoryHash(text: String): String = sha256(text.trim().lowercase().replace(Regex("\\s+"), " "))

data class QuotaStatus(val quota: Quota?, val range: DateRange?, val cutoff: LocalDate, val used: Long) {
    val remaining: Long get() = ((quota?.limitCents ?: 0) - used).coerceAtLeast(0)
    val over: Long get() = (used - (quota?.limitCents ?: 0)).coerceAtLeast(0)
}

data class PlanDay(val plan: Plan, val day: LocalDate, val progress: PlanProgress?, val latestEvent: PlanEvent?) {
    val goalDone: Boolean get() = latestEvent?.state == "achieved"
    val ended: Boolean get() = goalDone || latestEvent?.state == "ended"
    val done: Boolean get() = progress?.done == true || ended
    val order: Long get() = maxOf(progress?.order ?: 0, latestEvent?.order ?: 0)
    val inRange: Boolean get() = day >= LocalDate.parse(plan.startDate) && (plan.endDate == null || day <= LocalDate.parse(plan.endDate))
    val visible: Boolean get() = plan.meta.deletedAt == null && (inRange || progress?.done == true) && !(ended && latestEvent!!.day < day.toString())
}

fun sortedPlans(plans: List<Plan>, progresses: List<PlanProgress>, events: List<PlanEvent>, day: LocalDate): List<PlanDay> {
    val progressByPlan = progresses.filter { it.day == day.toString() }.associateBy { it.planId }
    val latestEvents = events.filter { it.day <= day.toString() }.groupBy { it.planId }.mapValues { (_, rows) -> rows.maxWith(compareBy({ it.at }, { it.order })) }
    return plans.map { PlanDay(it, day, progressByPlan[it.meta.id], latestEvents[it.meta.id]) }.filter { it.visible }
        .sortedWith(compareBy<PlanDay> { it.done }.thenComparator { a, b ->
            if (a.done) a.order.compareTo(b.order)
            else compareValuesBy(a.plan, b.plan, { it.clock == null }, { it.clock ?: "" }, { it.meta.createdAt }, { it.meta.id })
        })
}

fun planNeedsAttention(plan: Plan, progress: List<PlanProgress>, events: List<PlanEvent>, today: LocalDate): Boolean {
    if (plan.meta.deletedAt != null || plan.endDate == null || LocalDate.parse(plan.endDate) >= today) return false
    val last = events.filter { it.planId == plan.meta.id }.maxWithOrNull(compareBy({ it.at }, { it.order }))
    if (last?.state in setOf("achieved", "ended")) return false
    return when (plan.kind) {
        PlanKind.DAILY -> false
        PlanKind.DAY -> progress.none { it.planId == plan.meta.id && it.day == plan.startDate && it.done }
        PlanKind.WEEK, PlanKind.MONTH -> true
    }
}

fun validateRecord(record: BusinessRecord, today: LocalDate) {
    require(record.meta.id.isNotBlank() && record.meta.epoch.isNotBlank()) { "记录身份缺失" }
    when (record) {
        is LedgerEntry -> {
            require(record.cents in 1..999_999_999_999) { "请输入有效金额" }
            LocalDate.parse(record.occurredDate); record.occurredTime?.let(LocalTime::parse); ZoneId.of(record.zoneId)
            require(record.category.isNotBlank() && record.category.length <= 30 && record.note.length <= 500)
        }
        is Plan -> {
            require(record.title.isNotBlank() && record.title.length <= 200) { "请填写计划标题" }
            val start = LocalDate.parse(record.startDate)
            val end = record.endDate?.let(LocalDate::parse)
            require(end == null || end >= start) { "结束日期不能早于开始日期" }
            require(record.kind != PlanKind.DAY || end == start) { "日计划只安排一天" }
            require(record.kind !in setOf(PlanKind.WEEK, PlanKind.MONTH) || end != null) { "目标需要截止日期" }
            record.clock?.let(LocalTime::parse)
            require(record.timeHint == null || record.timeHint.length <= 30)
        }
        is Note -> require(record.title.isNotBlank() && record.title.length <= 50 && record.body.isNotBlank() && record.body.length <= 2000) { "字条正文最多2000字，标题最多50字" }
        is Measurement -> {
            LocalDateTime.parse(record.measuredAt); ZoneId.of(record.zoneId)
            require(record.weightGrams != null || record.fatBasisPoints != null) { "至少填写体重或体脂" }
            require(record.weightGrams == null || record.weightGrams in 1..500_000)
            require(record.fatBasisPoints == null || record.fatBasisPoints in 1..10_000)
        }
        is Quota -> { require(record.meta.id == "quota"); quotaRange(record.period, today); require(record.limitCents in 1..999_999_999_999) }
        is Profile -> {
            require(record.meta.id == "profile")
            require(record.heightMm == null || record.heightMm in 300..3000)
            record.birthday?.let { require(LocalDate.parse(it) <= today) { "出生日期不能在未来" } }
        }
        is Memory -> require(record.content.isNotBlank() && record.content.length <= 500)
        is Message -> require(record.role in setOf("user", "assistant") && record.text.length <= 100_000)
    }
}
