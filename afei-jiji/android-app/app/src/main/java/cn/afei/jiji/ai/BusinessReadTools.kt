package cn.afei.jiji.ai

import androidx.room.deferredTransaction
import androidx.room.useReaderConnection
import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.AppSettings
import cn.afei.jiji.domain.*
import cn.afei.jiji.platform.ReminderInspection
import kotlinx.serialization.json.*
import java.time.*

class BusinessReadTools(private val records: RecordService, private val tools: AiTools, private val json: Json,
    private val clock: Clock, private val reminders: ReminderInspection) {
    private val dao get() = records.db.dao()
    suspend fun invoke(name: String, args: JsonObject, settings: AppSettings): String {
        if (name == "read_operation_guide") {
            require(args.keys == setOf("chapter"))
            return buildJsonObject { put("chapter", args.getValue("chapter")); put("instructions", StewardManual.read(args.getValue("chapter").jsonPrimitive.content, settings)); put("business_records_changed", false) }.toString()
        }
        return records.db.useReaderConnection { connection -> connection.deferredTransaction {
            val serial = dao.state().writeSerial
            require(args["read_serial"]?.jsonPrimitive?.longOrNull?.let { it == serial } != false) { "记录已经变化，请重新查询第一页" }
            val value = when (name) {
                "query_changes" -> changes(args, settings)
                "query_reminders" -> reminderState(args, settings)
                "query_statistics" -> BusinessStatistics(records, json, clock).query(args, settings)
                else -> error("没有这个只读工具")
            }
            JsonObject(value + ("read_serial" to JsonPrimitive(serial))).toString().also { require(it.length <= 32_000) { "结果较多，请减少每页数量" } }
        } }
    }
    private fun JsonObject.text(key: String) = this[key]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content
    private fun JsonObject.offset() = (this["offset"]?.jsonPrimitive?.intOrNull ?: 0).also { require(it >= 0) }
    private fun JsonObject.limit(max: Int) = (this["limit"]?.jsonPrimitive?.intOrNull ?: 5).coerceIn(1, max)
    private suspend fun changes(args: JsonObject, settings: AppSettings): JsonObject {
        require(args.keys.all { it in setOf("module", "target_id", "batch_id", "event_id", "actor", "from", "until", "offset", "limit", "include_body", "read_serial") })
        val module = args.text("module") ?: error("请指定业务模块")
        require(module in settings.aiModules && module != "memory") { "此业务历史未开放" }
        val from = args.text("from")?.let { LocalDate.parse(it).atStartOfDay(clock.zone).toInstant().toEpochMilli() } ?: 0
        val until = args.text("until")?.let { LocalDate.parse(it).plusDays(1).atStartOfDay(clock.zone).toInstant().toEpochMilli() - 1 } ?: clock.millis()
        require(from <= until)
        val target = args.text("target_id").orEmpty(); val batch = args.text("batch_id").orEmpty(); val event = args.text("event_id").orEmpty(); val actor = args.text("actor").orEmpty()
        require(actor in setOf("", "用户", "AI"))
        val offset = args.offset(); val limit = args.limit(10)
        val full = args["include_body"]?.jsonPrimitive?.booleanOrNull == true
        require(!full || event.isNotBlank() || limit <= 2) { "读取完整历史正文时请指定事件或每页最多2项" }
        val rows = dao.changeToolPage(listOf(module), target, batch, event, actor, from, until, limit, offset)
        val count = dao.changeToolCount(listOf(module), target, batch, event, actor, from, until)
        fun snapshot(raw: String?): JsonElement {
            if (raw == null) return JsonNull
            val value = json.decodeFromString<RecordSnapshot>(raw)
            val record = when (val r = value.record) {
                is Note -> if (full) r else r.copy(body = r.body.take(160))
                else -> r
            }
            return buildJsonObject {
                put("snapshot", json.encodeToJsonElement(value.copy(record = record)))
                put("body_truncated", value.record is Note && !full && value.record.body.length > 160)
            }
        }
        return page(buildJsonArray { rows.forEach { e -> add(buildJsonObject {
            put("event_id", e.id); put("batch_id", e.batchId); put("module", module); put("id", e.targetId); put("version", e.afterVersion)
            put("action", e.action); put("actor", e.actor); put("operated_at", Instant.ofEpochMilli(e.at).atZone(ZoneId.of(e.zoneId)).toOffsetDateTime().toString())
            put("undone", e.undone); put("before", snapshot(e.beforeJson)); put("after", snapshot(e.afterJson))
        }) } }, count, offset)
    }
    private suspend fun reminderState(args: JsonObject, settings: AppSettings): JsonObject {
        require(args.keys.all { it in setOf("target_id", "from", "until", "offset", "limit") })
        require(settings.aiModules.any { it in setOf("plan", "quota") }) { "提醒所属模块未开放" }
        val day = LocalDate.now(clock)
        val from = args.text("from") ?: day.toString(); val until = args.text("until") ?: day.plusDays(7).toString()
        require(LocalDate.parse(from) <= LocalDate.parse(until))
        val target = args.text("target_id").orEmpty()
        if (target.isNotBlank()) require(if (target == "quota") "quota" in settings.aiModules else "plan" in settings.aiModules && dao.plan(target)?.meta?.deletedAt == null) { "没有开放该提醒的业务模块或记录不存在" }
        val env = reminders.snapshot(); val offset = args.offset(); val limit = args.limit(20)
        val rows = dao.reminderToolPage(dao.state().epoch, target, from, until, limit, offset, "plan" in settings.aiModules, "quota" in settings.aiModules)
        val count = dao.reminderToolCount(dao.state().epoch, target, from, until, "plan" in settings.aiModules, "quota" in settings.aiModules)
        val now = LocalTime.now(clock); val start = LocalTime.parse(settings.dndStart); val end = LocalTime.parse(settings.dndEnd)
        val quiet = settings.dndEnabled && start != end && if (start < end) now >= start && now < end else now >= start || now < end
        return JsonObject(page(buildJsonArray { rows.forEach { r -> add(buildJsonObject {
            put("module", if (r.objectId == "quota") "quota" else "plan"); put("id", r.objectId); put("version", r.recordVersion)
            put("reminder_id", r.id); put("due_at", Instant.ofEpochMilli(r.dueAt).atZone(clock.zone).toOffsetDateTime().toString())
            put("source_day", r.sourceDay?.let(::JsonPrimitive) ?: JsonNull); put("day", r.day); put("delivered", r.delivered)
            put("pending_record", r.pending); put("alarm_registered", env.scheduledIds?.let { JsonPrimitive(r.id in it) } ?: JsonNull)
        }) } }, count, offset) + buildJsonObject {
            put("app_notifications_enabled", settings.notifications); put("system_notifications_allowed", env.notificationsAllowed?.let(::JsonPrimitive) ?: JsonNull)
            put("channel_enabled", env.channelEnabled?.let(::JsonPrimitive) ?: JsonNull); put("quiet_now", quiet)
            put("quiet_enabled", settings.dndEnabled); put("quiet_start", settings.dndStart); put("quiet_end", settings.dndEnd)
            put("note", "只读检查，不修改开关。记录为空不证明计划没创建；未开启通知时可能没有排队。delivered是App已提交通知，不代表用户已看见。系统状态null表示未读取到。")
        })
    }
    private fun page(rows: JsonArray, count: Long, offset: Int) = buildJsonObject {
        put("records", rows); put("matched_count", count); put("offset", offset); put("has_more", count > offset + rows.size)
        put("next_offset", if (count > offset + rows.size) JsonPrimitive(offset + rows.size) else JsonNull)
        put("business_records_changed", false)
    }
}
