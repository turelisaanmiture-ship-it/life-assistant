package cn.afei.jiji.domain

import cn.afei.jiji.data.local.*
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.*
import java.time.temporal.TemporalAdjusters
import java.security.MessageDigest
import cn.afei.jiji.data.settings.AppSettings
import kotlinx.serialization.json.Json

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

data class QuotaStatus(val quota: Quota?, val range: DateRange?, val cutoff: LocalDate, val used: Long, val categories: List<CategoryQuotaStatus> = emptyList()) {
    val remaining: Long get() = ((quota?.limitCents ?: 0) - used).coerceAtLeast(0)
    val over: Long get() = (used - (quota?.limitCents ?: 0)).coerceAtLeast(0)
    val excessSignal: Long get() = maxOf(over, categories.sumOf { it.over })
}

data class PlanDay(val plan: Plan, val day: LocalDate, val progress: PlanProgress?, val latestEvent: PlanEvent?, val sourceDay: LocalDate = day, val displayClock: String? = plan.clock, val displayHint: String? = plan.timeHint, val scheduleState: String? = null, val scheduleDetail: String? = null) {
    val goalDone: Boolean get() = latestEvent?.state == "achieved"
    val ended: Boolean get() = goalDone || latestEvent?.state == "ended"
    val done: Boolean get() = progress?.done == true || ended
    val order: Long get() = maxOf(progress?.order ?: 0, latestEvent?.order ?: 0)
    val inRange: Boolean get() = sourceDay >= LocalDate.parse(plan.startDate) && (plan.endDate == null || sourceDay <= LocalDate.parse(plan.endDate))
    val visible: Boolean get() = plan.meta.deletedAt == null && (inRange || progress != null) && !(ended && latestEvent!!.day < day.toString())
}

fun sortedPlans(plans: List<Plan>, progresses: List<PlanProgress>, events: List<PlanEvent>, day: LocalDate): List<PlanDay> {
    val latestEvents = events.filter { it.day <= day.toString() }.groupBy { it.planId }.mapValues { (_, rows) -> rows.maxWith(compareBy({ it.order }, { it.at })) }
    return plans.flatMap { PlanSchedule(it).rows(day, progresses, latestEvents[it.meta.id]) }.filter { it.visible }
        .sortedWith(compareBy<PlanDay> { it.done }.thenComparator { a, b ->
            if (a.done) a.order.compareTo(b.order)
            else compareValuesBy(a, b, { it.scheduleState != null }, { it.displayClock == null }, { it.displayClock ?: "" }, { it.plan.meta.createdAt }, { it.plan.meta.id }, { it.sourceDay })
        })
}

fun planNeedsAttention(plan: Plan, progress: List<PlanProgress>, events: List<PlanEvent>, today: LocalDate): Boolean {
    if (plan.meta.deletedAt != null || PlanSchedule(plan).lastDay()?.let { it >= today } != false) return false
    val last = events.filter { it.planId == plan.meta.id }.maxWithOrNull(compareBy({ it.order }, { it.at }))
    if (last?.state in setOf("achieved", "ended")) return false
    return when (plan.kind) {
        PlanKind.DAILY -> false
        PlanKind.DAY -> progress.none { it.planId == plan.meta.id && it.day == plan.startDate && it.done }
        PlanKind.WEEK, PlanKind.MONTH -> true
    }
}

fun validateRecord(record: BusinessRecord, today: LocalDate) {
    require(record.meta.id.isNotBlank() && record.meta.epoch.isNotBlank()) { "记录身份缺失" }
    ZoneId.of(record.meta.createdZone); ZoneId.of(record.meta.updatedZone)
    when (record) {
        is BalanceAccount -> {
            require(record.meta.id == "balance") { "余额身份不正确" }
            require(record.calibratedCents in -BalanceRules.MAX_CALIBRATION..BalanceRules.MAX_CALIBRATION) { "余额超出可保存范围" }
        }
        is LedgerEntry -> {
            require(record.cents in 1..999_999_999_999) { "请输入有效金额" }
            LocalDate.parse(record.occurredDate); record.occurredTime?.let(LocalTime::parse); ZoneId.of(record.zoneId)
            require(record.category.isNotBlank() && record.category.length <= 30 && record.note.length <= 500)
        }
        is Plan -> {
            require(record.title.isNotBlank() && record.title.length <= 200) { "请填写计划标题" }
            require(record.groupId == null || record.groupId.length in 1..200) { "计划分组编号不正确" }
            require(record.groupLabel == null || record.groupLabel.length <= 200) { "计划分组名称过长" }
            val start = LocalDate.parse(record.startDate)
            val end = record.endDate?.let(LocalDate::parse)
            require(end == null || end >= start) { "结束日期不能早于开始日期" }
            require(record.kind != PlanKind.DAY || end == start) { "日计划只安排一天" }
            require(record.kind !in setOf(PlanKind.WEEK, PlanKind.MONTH) || end != null) { "目标需要截止日期" }
            record.clock?.let(LocalTime::parse)
            require(record.timeHint == null || record.timeHint.length <= 30)
            PlanContent.validate(record)
            PlanSchedule(record).validate()
        }
        is Note -> require(record.title.isNotBlank() && record.title.length <= 50 && record.body.isNotBlank() && record.body.length <= 2000) { "字条正文最多2000字，标题最多50字" }
        is Measurement -> {
            LocalDateTime.parse(record.measuredAt); ZoneId.of(record.zoneId)
            require(record.timeKnown || LocalDateTime.parse(record.measuredAt).toLocalTime() == LocalTime.MIDNIGHT) { "未提供时分的测量只保留日期" }
            require(record.weightGrams != null || record.fatBasisPoints != null) { "至少填写体重或体脂" }
            require(record.weightGrams == null || record.weightGrams in 1..500_000)
            require(record.fatBasisPoints == null || record.fatBasisPoints in 1..10_000)
        }
        is Quota -> {
            require(record.meta.id == "quota"); quotaRange(record.period, today); require(record.limitCents in 1..999_999_999_999)
            QuotaRules.validate(record)
        }
        is Profile -> {
            require(record.meta.id == "profile")
            require(record.heightMm == null || record.heightMm in 300..3000)
            HealthDetails.validate(record, today)
        }
        is Memory -> {
            require(record.content.isNotBlank() && record.content.length <= 1000)
            require(record.slot == null || (record.slot in MemorySlot.labels && record.kind == MemoryKind.FACT)) { "个人资料只保存明确事实" }
            require(Json.decodeFromString<List<String>>(record.reassertedExclusionIdsJson).size <= 10_000)
            if (record.kind == MemoryKind.OBSERVATION) {
                val start = LocalDate.parse(record.windowStart ?: error("观察缺少开始日期"))
                val end = LocalDate.parse(record.windowEnd ?: error("观察缺少结束日期"))
                require(start <= end) { "观察窗口不正确" }
            }
        }
        is Message -> require(record.role in setOf("user", "assistant") && record.text.length <= 100_000)
    }
}

fun validateSettings(value: AppSettings) {
    require(value.stewardControlVersion in 0..1)
    require(value.revision >= 0 && value.defaultPage in setOf("ledger", "plan", "ai", "health", "me")) { "设置中的默认页面不正确" }
    require(value.provider in setOf("deepseek", "custom") && value.apiBase.length <= 2048 && value.model.length <= 200 && value.smartModel.length <= 200)
    val url = java.net.URI(value.apiBase)
    require(url.scheme == "https" && !url.host.isNullOrBlank() && url.userInfo == null && url.query == null && url.fragment == null) { "设置中的服务地址不正确" }
    require(value.personality.isNotBlank() && value.personality.length <= 2000 && value.chatDraft.length <= 5000)
    require(value.contextMode in setOf("economy", "balanced")) { "上下文用量设置不正确" }
    with(value.persona) {
        require(name.isNotBlank() && name.length <= 20 && identity.isNotBlank() && identity.length <= 160)
        require(boundaries.isNotBlank() && boundaries.length <= 200 && examples.size <= 2)
        require(examples.all { it.user.isNotBlank() && it.user.length <= 100 && it.assistant.isNotBlank() && it.assistant.length <= 160 }) { "角色示例过长或不完整" }
    }
    require(value.allowedModules.all { it in setOf("ledger", "plan", "note", "measurement", "profile", "quota", "memory") }) { "设置中存在未知授权模块" }
    LocalTime.parse(value.dndStart); LocalTime.parse(value.dndEnd)
    value.browsedWeek?.let { require(monday(LocalDate.parse(it)).toString() == it) }
    value.weekSelections.forEach { (week, selected) ->
        val start = LocalDate.parse(week); val day = LocalDate.parse(selected)
        require(monday(start) == start && day in start..start.plusDays(6)) { "周浏览设置不正确" }
    }
}
