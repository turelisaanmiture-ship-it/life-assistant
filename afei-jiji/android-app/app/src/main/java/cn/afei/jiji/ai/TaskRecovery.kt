package cn.afei.jiji.ai

import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.AppSettings
import cn.afei.jiji.domain.*
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import java.time.Clock

class TaskRecovery(private val records: RecordService, private val tools: AiTools, private val gate: WriteGate,
    private val json: Json, private val clock: Clock) {
    private val dao get() = records.db.dao()
    private val planner = TaskPlanner(records, tools, json, clock)
    private suspend fun source(args: JsonObject, current: AiTurn, settings: AppSettings): AiTurn {
        val id = args["task_id"]?.jsonPrimitive?.content ?: error("请提供真实旧任务编号")
        val old = dao.turn(id) ?: error("旧任务未找到")
        require(old.id != current.id && old.epoch == current.epoch && old.createdAt <= current.createdAt) { "此任务不在可衔接范围" }
        val message = dao.message(old.userMessageId) ?: error("旧任务原话已不存在")
        require(message.role == "user" && tools.conversation.readable(message, current, settings)) { "此任务原话已清空、遗忘或不再可读取" }
        val intent = StewardTask.read(json, old).intent ?: error("旧任务没有可核对的目标清单")
        require(intent.goals.isNotEmpty()) { "这个旧版本任务没有目标明细，请读取原话、当前记录与回执核对，不自动重放" }
        require(intent.sourceVersion == message.meta.version && intent.operations.all { it.module in settings.aiModules }) { "旧任务来源或开放范围已变化" }
        return old
    }
    suspend fun inspect(args: JsonObject, current: AiTurn, settings: AppSettings): String {
        require(args.keys.all { it in setOf("task_id", "offset", "limit", "goal_id", "target_offset", "target_limit", "recheck") })
        val old = source(args, current, settings)
        val serial = dao.state().writeSerial
        val verified = planner.verify(old)
        val oldIntent = requireNotNull(verified.intent)
        val originalTask = StewardTask.read(json, old)
        val historicallyComplete = originalTask.complete && originalTask.checks.isNotEmpty() && originalTask.checks.all { it.satisfied }
        val complete = verified.checks.isNotEmpty() && verified.checks.all { it.satisfied }
        val recheck = args["recheck"]?.jsonPrimitive?.booleanOrNull == true
        if (recheck && !historicallyComplete) gate.mutex.withLock {
            gate.checkWritable()
            records.db.writeTransaction {
                val state = dao.state(); val latest = dao.turn(old.id) ?: error("旧任务不存在")
                check(state.epoch == current.epoch && state.generation == current.generation && state.writeSerial == serial && latest.taskJson == old.taskJson) { "核对期间记录变化，请重新检查" }
                dao.put(latest.copy(taskJson = json.encodeToString(verified.copy(complete = complete)),
                    state = if (complete) "done" else latest.state, error = if (complete) null else latest.error))
            }
        }
        val offset = args["offset"]?.jsonPrimitive?.intOrNull ?: 0; val limit = (args["limit"]?.jsonPrimitive?.intOrNull ?: 5).coerceIn(1, 20)
        val targetOffset = args["target_offset"]?.jsonPrimitive?.intOrNull ?: 0; val targetLimit = (args["target_limit"]?.jsonPrimitive?.intOrNull ?: 10).coerceIn(1, 20)
        require(offset >= 0 && targetOffset >= 0)
        val goals = oldIntent.goals.filter { args["goal_id"]?.jsonPrimitive?.content?.let { id -> it.id == id } != false }
        return buildJsonObject {
            put("task_id", old.id); put("source_message_id", old.userMessageId); put("goal", oldIntent.goal)
            put("usage", json.encodeToJsonElement(verified.usage)); put("usage_note", "estimated为本地估算；provider为服务商返回，若providerUsageResponses少于responses则仅覆盖部分响应，不是完整计费。")
            put("read_serial", serial); put("program_verified_complete", complete); put("state_rechecked", recheck); put("business_records_changed", false)
            put("historically_complete", historicallyComplete); put("historical_completion_preserved", historicallyComplete)
            put("matched_count", goals.size); put("offset", offset); put("has_more", goals.size > offset + limit); put("next_offset", if (goals.size > offset + limit) JsonPrimitive(offset + limit) else JsonNull)
            put("goals", buildJsonArray { goals.drop(offset).take(limit).forEach { goal ->
                val check = verified.checks.first { it.goalId == goal.id }
                add(buildJsonObject {
                    put("goal_id", goal.id); put("module", goal.module); put("op", goal.op); put("source_quote", goal.quote.take(500)); put("quote_truncated", goal.quote.length > 500)
                    put("expected", goal.expected); put("expected_count", goal.expectedCount); put("satisfied", check.satisfied); put("check_status", check.status)
                    put("mismatched_fields", json.encodeToJsonElement(check.mismatchedFields)); put("differences", json.encodeToJsonElement(check.details)); put("remaining_count", check.remainingIds.size)
                    put("remaining_ids", json.encodeToJsonElement(check.remainingIds.drop(targetOffset).take(targetLimit)))
                    put("targets", buildJsonArray { goal.targetIds.drop(targetOffset).take(targetLimit).forEach { id -> add(buildJsonObject {
                        put("module", goal.module); put("id", id)
                        dao.getRecord(goal.module, id)?.let { put("version", it.meta.version); put("deleted", it.meta.deletedAt != null) }
                    }) } }); put("target_count", goal.targetIds.size); put("target_has_more", goal.targetIds.size > targetOffset + targetLimit)
                    put("target_next_offset", if (goal.targetIds.size > targetOffset + targetLimit) JsonPrimitive(targetOffset + targetLimit) else JsonNull)
                })
            } })
            put("note", "程序按当前记录核对；旧助手的成功说法不是凭据。继续前读取未完成对象当前版本，不重做有回执的新增。状态不同不证明程序发生某种内部故障。")
        }.toString().also { require(it.length <= 32_000) { "任务较多，请减少每页目标数量" } }
    }
    suspend fun continued(args: JsonObject, current: AiTurn, settings: AppSettings): Pair<StewardTask, String> {
        require(args.keys == setOf("task_id", "source_quote") && settings.fullAccess) { "接续任务需要完整权限与当前原话" }
        val user = dao.message(current.userMessageId) ?: error("本轮原话不存在")
        val quote = args["source_quote"]!!.jsonPrimitive.content
        require(quote.isNotBlank() && user.text.contains(quote)) { "继续操作必须引用当前用户原话" }
        val declared = StewardTask.intent(json, current) ?: error("先判断当前继续意图和操作范围")
        require(declared.mode == "execute") { "当前仅聊天或查询，不能接续执行" }
        require(StewardTask.read(json, current).effects.isEmpty()) { "本轮已经保存了操作，请在当前目标内继续，不切换旧任务" }
        val old = source(args, current, settings)
        val verified = planner.verify(old)
        val oldIntent = requireNotNull(verified.intent)
        val originalTask = StewardTask.read(json, old)
        val historicallyComplete = originalTask.complete && originalTask.checks.isNotEmpty() && originalTask.checks.all { it.satisfied }
        if (historicallyComplete || verified.checks.isNotEmpty() && verified.checks.all { it.satisfied }) {
            if (!historicallyComplete) inspect(buildJsonObject { put("task_id", old.id); put("recheck", true) }, current, settings)
            val task = verified.copy(intent = declared.copy(mode = "chat", goal = "核对旧任务：${oldIntent.goal}", operations = emptyList(), goals = emptyList()),
                complete = true, continuedFrom = old.id, revision = verified.revision + 1)
            return task to buildJsonObject {
                put("continued_task_id", old.id); put("already_complete", true); put("current_values_match", verified.checks.all { it.satisfied }); put("business_records_changed", false)
                put("note", "旧任务已有完成依据。后续正常修改不使它重新待办，本轮不能重放新增或恢复旧值。")
            }.toString()
        }
        val pending = oldIntent.goals.filter { goal -> verified.checks.none { it.goalId == goal.id && it.satisfied } }
        require(pending.all { declared.permits(it.module, it.op) }) { "当前声明范围没有覆盖旧任务剩余工作，请先补全当前意图" }
        val goalIds = pending.map { it.id }.toSet()
        val task = verified.copy(intent = oldIntent.copy(sourceMessageId = user.meta.id, sourceVersion = user.meta.version,
            generation = current.generation, quote = user.text, goals = if (pending.isEmpty()) oldIntent.goals else pending,
            operations = if (pending.isEmpty()) emptyList() else pending.map { TaskPermission(it.module, it.op) }.distinct()),
            effects = if (pending.isEmpty()) verified.effects else verified.effects.filter { it.goalId in goalIds },
            checks = if (pending.isEmpty()) verified.checks else verified.checks.filter { it.goalId in goalIds },
            complete = pending.isEmpty(), formatRepairs = 0, failure = null, continuedFrom = old.id, coverageReviewed = false, revision = verified.revision + 1)
        return task to buildJsonObject {
            put("continued_task_id", old.id); put("pending_goals", pending.size); put("already_complete", pending.isEmpty()); put("business_records_changed", false)
            put("note", "原目标与真实回执已接到本轮；不要重建目标或重做新增。需要review_task时核对当前完整原话，然后查询真实版本、仅提交剩余部分。")
        }.toString()
    }

    suspend fun finishOrigins(current: AiTurn, settings: AppSettings) {
        val seen = mutableSetOf(current.id)
        var id = StewardTask.read(json, current).continuedFrom
        while (id != null) {
            val currentId = id
            check(seen.add(currentId)) { "接续任务关联异常" }
            inspect(buildJsonObject { put("task_id", currentId); put("recheck", true) }, current, settings)
            id = dao.turn(currentId)?.let { StewardTask.read(json, it).continuedFrom }
        }
    }
}
