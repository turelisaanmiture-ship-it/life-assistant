package cn.afei.jiji.ai

import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.AppSettings
import cn.afei.jiji.domain.*
import kotlinx.serialization.json.*
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.*
import java.time.temporal.ChronoUnit

class BusinessStatistics(private val records: RecordService, private val json: Json, private val clock: Clock) {
    private val dao get() = records.db.dao()
    private fun JsonObject.text(key: String) = this[key]?.jsonPrimitive?.content
    suspend fun query(args: JsonObject, settings: AppSettings): JsonObject {
        require(args.keys.all { it in setOf("module", "from", "until", "group_by", "metric", "target_id", "offset", "limit", "read_serial") })
        val module = args.text("module") ?: error("请指定统计模块")
        require(module in settings.aiModules && module in setOf("ledger", "measurement", "plan")) { "此统计模块未开放" }
        val from = LocalDate.parse(args.text("from") ?: error("请提供开始日期")); val until = LocalDate.parse(args.text("until") ?: error("请提供结束日期"))
        require(from <= until && ChronoUnit.DAYS.between(from, until) <= 3660) { "一次统计最多十年，请分段查询" }
        val grouping = args.text("group_by") ?: "total"
        require(grouping in setOf("total", "day", "week", "month", "category"))
        val offset = (args["offset"]?.jsonPrimitive?.intOrNull ?: 0).also { require(it >= 0) }
        val limit = (args["limit"]?.jsonPrimitive?.intOrNull ?: 20).coerceIn(1, 20)
        var note = ""
        var extra = buildJsonObject { }
        val all: List<JsonObject> = when (module) {
            "ledger" -> {
                note = "按实际发生日期统计所有匹配账目；退款和转账分别列示，不混入普通收入或支出。金额单位元。"
                dao.ledgerStatistics(from.toString(), until.toString(), grouping).map { row -> buildJsonObject {
                    put("bucket", row.bucket); put("count", row.count); put("expense", Money.format(row.expense)); put("income", Money.format(row.income)); put("refunds", Money.format(row.refunds)); put("transfers", Money.format(row.transfers))
                } }
            }
            "measurement" -> {
                require(grouping != "category")
                val metric = args.text("metric") ?: "weight"; require(metric in setOf("weight", "fat"))
                val first = from.toString(); val last = until.toString() + "T23:59:59.999999999"
                val scale = if (metric == "weight") 3 else 2
                val count = dao.measurementToolCount(first, last, metric)
                val latest = dao.measurementToolPage(first, last, metric, 1, 0).firstOrNull()
                val earliest = if (count == 0L) null else dao.measurementToolPage(first, last, metric, 1, (count - 1).toInt()).firstOrNull()
                suspend fun orderKnown(m: Measurement?): Boolean {
                    if (m == null) return false
                    val date = m.measuredAt.take(10); val end = date + "T23:59:59.999999999"
                    return dao.measurementToolCount(date, end, metric) <= 1 || dao.unknownMeasurementTimes(date, end, metric) == 0L
                }
                val firstKnown = orderKnown(earliest); val lastKnown = orderKnown(latest)
                fun value(m: Measurement?) = if (metric == "weight") m?.weightGrams else m?.fatBasisPoints?.toLong()
                extra = buildJsonObject {
                    put("sample_count", count); put("metric", metric); put("unit", if (metric == "weight") "kg" else "%")
                    put("first_value", if (firstKnown) value(earliest)?.let { JsonPrimitive(BigDecimal.valueOf(it, scale).toPlainString()) } ?: JsonNull else JsonNull)
                    put("latest_value", if (lastKnown) value(latest)?.let { JsonPrimitive(BigDecimal.valueOf(it, scale).toPlainString()) } ?: JsonNull else JsonNull)
                    put("first_order_known", firstKnown); put("latest_order_known", lastKnown)
                    put("first_date", earliest?.measuredAt?.take(10)?.let(::JsonPrimitive) ?: JsonNull); put("latest_date", latest?.measuredAt?.take(10)?.let(::JsonPrimitive) ?: JsonNull)
                    put("change", if (!firstKnown || !lastKnown) JsonNull else JsonPrimitive(BigDecimal.valueOf(value(latest)!! - value(earliest)!!, scale).toPlainString()))
                }
                note = "每次有该项读数的有效测量等权平均；未测项目不当作0，不代表每天等权。首末按记录日期时间排序；同日未知时分不能推断实际先后。"
                dao.measurementStatistics(first, last, grouping, metric).map { row -> buildJsonObject {
                    put("bucket", row.bucket); put("sample_count", row.count)
                    put("average", BigDecimal.valueOf(row.total, scale).divide(BigDecimal.valueOf(row.count), scale, RoundingMode.HALF_UP).toPlainString())
                    put("minimum", BigDecimal.valueOf(row.minimum, scale).toPlainString()); put("maximum", BigDecimal.valueOf(row.maximum, scale).toPlainString())
                } }
            }
            else -> {
                require(grouping != "category" && ChronoUnit.DAYS.between(from, until) <= 366) { "计划完成率一次最多统计一年" }
                val last = minOf(until, LocalDate.now(clock))
                val plans = args.text("target_id")?.let { id -> listOf(dao.plan(id)?.takeIf { it.meta.deletedAt == null } ?: error("计划未找到")) } ?: dao.planTargets()
                val counts = linkedMapOf<String, LongArray>()
                var goals = 0; var achieved = 0
                for (plan in plans) {
                    val events = dao.planEvents(plan.meta.id)
                    if (plan.kind in setOf(PlanKind.WEEK, PlanKind.MONTH)) {
                        if (plan.startDate <= last.toString() && plan.endDate.orEmpty() >= from.toString()) {
                            goals++; if (events.filter { it.day <= last.toString() }.maxByOrNull { it.order }?.state == "achieved") achieved++
                        }
                        continue
                    }
                    val progress = dao.queryProgress(plan.meta.id, "0001-01-01", last.toString(), Int.MAX_VALUE)
                    val schedule = PlanSchedule(plan)
                    var day = from
                    while (day <= last) {
                        val event = events.filter { it.day <= day.toString() }.maxByOrNull { it.order }
                        for (row in schedule.rows(day, progress, event).filter { it.visible && it.scheduleState == null }) {
                            if (row.ended && event?.day != day.toString()) continue
                            val arrived = row.displayClock?.let { LocalDateTime.of(day, LocalTime.parse(it)) <= LocalDateTime.now(clock) } ?: true
                            if (!arrived) continue
                            val bucket = when (grouping) { "day" -> day.toString(); "week" -> monday(day).toString(); "month" -> day.toString().take(7); else -> "total" }
                            val tally = counts.getOrPut(bucket) { longArrayOf(0, 0) }
                            tally[0]++; if (row.progress?.done == true) tally[1]++
                        }
                        day = day.plusDays(1)
                    }
                }
                extra = buildJsonObject { put("cutoff", last.toString()); put("goal_count", goals); put("achieved_goals", achieved) }
                note = "仅未回收计划；单日/重复计划按已经到时间的安排计算，暂停、跳过和未来安排不计分母，延期按实际安排日期、同日不同次各算一次。周/月目标另列达成数，不混入执行完成率。未指定时分的当日安排计入。"
                counts.map { (bucket, n) -> buildJsonObject {
                    put("bucket", bucket); put("scheduled_occurrences", n[0]); put("completed_occurrences", n[1])
                    put("completion_rate_percent", if (n[0] == 0L) JsonNull else JsonPrimitive(BigDecimal.valueOf(n[1] * 100).divide(BigDecimal.valueOf(n[0]), 2, RoundingMode.HALF_UP).toPlainString()))
                } }
            }
        }
        val page = all.drop(offset).take(limit)
        return JsonObject(buildJsonObject {
            put("module", module); put("from", from.toString()); put("until", until.toString()); put("group_by", grouping); put("method", note)
            put("records", JsonArray(page)); put("matched_count", all.size); put("offset", offset); put("has_more", all.size > offset + page.size)
            put("next_offset", if (all.size > offset + page.size) JsonPrimitive(offset + page.size) else JsonNull)
            put("business_records_changed", false)
        } + extra)
    }
}
