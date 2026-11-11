package cn.afei.jiji.ai

import cn.afei.jiji.data.local.*
import cn.afei.jiji.domain.*
import kotlinx.serialization.json.*
import java.time.Clock
import java.util.UUID

/** Resolve once against real objects; a module permission is not a completed user goal. */
class TaskPlanner(private val records: RecordService, private val tools: AiTools, private val json: Json, private val clock: Clock) {
    private val dao get() = records.db.dao()

    suspend fun resolve(intent: TaskIntent): TaskIntent {
        require(intent.goals.count { it.module == "quota" && it.op in setOf("add", "update") } <= 1) { "总配额和各分类限额属于同一份设置，请合成一个quota目标，用amount保存总额、category_limits保存分项，不要创建互相覆盖的配额目标" }
        val goals = intent.goals.map { raw ->
            val goal = if (raw.module == "quota" && raw.op in setOf("add", "update")) {
                require(raw.expectedCount == 1 && raw.expected.isNotEmpty()) { "配额是一个对象，请明确最终要求的总额、分类限额或开关，再一次提交" }
                raw.copy(expected = QuotaInput.expected(raw.expected))
            } else raw
            if (goal.op == "add") goal else {
                require(!goal.allMatching || goal.module != "plan" || goal.op == "delete_all" || goal.groupId != null || goal.text.isNotBlank() || goal.targetIds.isNotEmpty()) { "仅取消某套计划时，需要实际分组、关键词或目标ID，不能使用全库空范围" }
                val rows = if (goal.targetIds.isNotEmpty()) goal.targetIds.map { dao.getRecord(goal.module, it) ?: error("目标记录未找到，请先核对真实对象") }
                else if (goal.module == "plan" && (goal.allMatching || goal.groupId != null || goal.text.isNotBlank()))
                    dao.planTargets(literalLike(goal.text), goal.groupId.orEmpty())
                else if (goal.allMatching && goal.module in setOf("ledger", "measurement", "note")) tools.matchingTargets(goal)
                else emptyList()
                val selected = rows.filter { it.meta.id !in goal.excludeIds }
                require(goal.targetIds.isNotEmpty() || goal.allMatching || goal.groupId != null || selected.size <= 1) { "这个范围匹配多项，请按完整用户要求声明all_matching或列明目标ID；不必让用户逐条批准" }
                if (goal.allMatching || goal.groupId != null || goal.targetIds.isNotEmpty() || selected.size == 1) goal.copy(
                    targetIds = selected.map { it.meta.id }.distinct(), targetVersions = selected.associate { it.meta.id to it.meta.version }, resolved = true)
                else goal
            }
        }
        return intent.copy(goals = goals)
    }

    fun needsReview(intent: TaskIntent) = intent.goals.size > 1 || intent.goals.any { it.allMatching || it.expectedCount > 1 || it.targetIds.size > 1 } ||
        Regex("然后|另外|还有|同时|以及|全部|所有|都删|也不").containsMatchIn(intent.quote)

    suspend fun review(args: JsonObject, turn: AiTurn): StewardTask {
        require(args.keys == setOf("source_quote", "goals"))
        val task = StewardTask.read(json, dao.turn(turn.id) ?: turn)
        val intent = task.intent ?: error("先理解完整需求")
        val user = dao.message(turn.userMessageId) ?: error("原话不存在")
        require(args["source_quote"]!!.jsonPrimitive.content == user.text) { "核对必须覆盖当前完整原话，不能只引用第一段" }
        require(intent.goals.all { it.op == "add" || it.resolved }) { "先读取并解析每个目标的真实对象，再核对完整数量" }
        val counts = args["goals"]!!.jsonArray.associate { item ->
            val value = item.jsonObject; require(value.keys == setOf("goal_id", "count"))
            value["goal_id"]!!.jsonPrimitive.content to value["count"]!!.jsonPrimitive.int
        }
        require(counts.keys == intent.goals.map { it.id }.toSet() && counts.size == args["goals"]!!.jsonArray.size)
        require(intent.goals.all { counts[it.id] == if (it.op == "add" || !it.resolved) it.expectedCount else it.targetIds.size }) { "目标数量与实际对象清单不一致，请补全全部目标" }
        return task.copy(coverageReviewed = true, revision = task.revision + 1)
    }

    suspend fun bind(turn: AiTurn, calls: List<RawToolCall>, changes: List<Mutation>): StewardTask {
        require(changes.count { it is Mutation.Put && it.record is Quota } <= 1) { "同一份配额只提交一次最终完整设置，不分次覆盖" }
        val task = StewardTask.read(json, dao.turn(turn.id) ?: turn)
        val intent = task.intent ?: return task
        if (intent.goals.isEmpty()) return task
        require(!needsReview(intent) || task.coverageReviewed) { "先用review_task对照完整原话核对各目标和实际数量，再执行；无需让用户重复批准" }
        val goals = intent.goals.toMutableList()
        val actions = calls.filter { it.name == "submit_operations" }.flatMap { json.parseToJsonElement(it.arguments).jsonObject["actions"]!!.jsonArray }.map { it.jsonObject }
        val bindings = changes.flatMap { mutation ->
            if (mutation is Mutation.Revert) dao.batchEvents(mutation.batchId).filter { !it.undone && (mutation.eventId == null || it.id == mutation.eventId) }
                .map { Triple(TaskPermission(it.targetType, "undo"), it.targetId, it.afterVersion) }
            else listOf(Triple(mutation.taskPermission(), mutation.target.second, mutation.expectedVersion))
        }
        for ((permission, target, expectedVersion) in bindings) {
            val declared = actions.firstOrNull { action ->
                val id = if (action["op"]?.jsonPrimitive?.content == "add") {
                    if (action["module"]?.jsonPrimitive?.content in setOf("profile", "quota")) action["module"]!!.jsonPrimitive.content
                    else UUID.nameUUIDFromBytes((turn.id + ":" + action["client_ref"]!!.jsonPrimitive.content).toByteArray()).toString()
                } else action["id"]?.jsonPrimitive?.contentOrNull
                id == target && action["module"]?.jsonPrimitive?.content == permission.module
            }?.get("goal_id")?.jsonPrimitive?.contentOrNull
            val candidates = goals.withIndex().filter { (_, goal) ->
                (declared == null || goal.id == declared) && goal.module == permission.module &&
                    (goal.op == permission.op || goal.op == "delete_all" && permission.op == "delete" || goal.op == "add" && permission.op == "update" && goal.contains(target))
            }
            val chosen = candidates.firstOrNull { it.value.contains(target) } ?: candidates.firstOrNull { (_, goal) ->
                !goal.resolved && (goal.op == "add" && goal.targetIds.size < goal.expectedCount || goal.op != "add" && goal.targetIds.isEmpty() && goal.expectedCount == 1)
            } ?: error("这项操作不在已核对的具体对象范围，或已超过该目标的数量")
            val goal = chosen.value
            val quota = changes.filterIsInstance<Mutation.Put>().map { it.record }.filterIsInstance<Quota>().firstOrNull { it.meta.id == target && permission.module == "quota" }
            if (quota != null) {
                val differences = QuotaInput.differences(goal.expected, tools.document(quota), "提交内容为")
                require(differences.isEmpty()) { "配额尚未保存：${differences.joinToString("；")}。请修正为最终完整设置后一次提交" }
            }
            require(!goal.resolved || goal.contains(target)) { "不能把新对象加入已经冻结的操作范围" }
            if (goal.resolved) continue // Frozen IDs/versions are the scope snapshot; no O(n) copy for every batch item.
            goals[chosen.index] = goal.copy(targetIds = (goal.targetIds + target).distinct(),
                targetVersions = goal.targetVersions + (target to expectedVersion), resolved = if (goal.op == "add") (goal.targetIds + target).distinct().size >= goal.expectedCount else true)
        }
        return task.copy(intent = intent.copy(goals = goals), checks = emptyList(), revision = task.revision + 1)
    }

    suspend fun verify(turn: AiTurn): StewardTask {
        val task = StewardTask.read(json, dao.turn(turn.id) ?: turn)
        val goals = task.intent?.goals.orEmpty()
        if (goals.isEmpty()) return task
        val pendingReminderIds = dao.allReminders().filter { it.pending }.map { it.objectId }.toSet()
        val checks = goals.map { goal ->
            val effects = task.effects.filter { it.goalId == goal.id }
            val latestEffects = effects.associateBy { it.id }
            val ids = if (goal.op == "add") effects.filter { it.op == "add" }.map { it.id }.distinct() else goal.targetIds
            val missing = mutableListOf<String>()
            val mismatched = linkedSetOf<String>()
            val details = linkedSetOf<String>()
            if (!goal.resolved || goal.op == "add" && ids.size < goal.expectedCount) missing += "unresolved:${goal.id}"
            for (id in ids) {
                val current = dao.getRecord(goal.module, id)
                var satisfied = current != null && when (goal.op) {
                    "delete", "delete_all", "forget" -> current.meta.deletedAt != null
                    "add", "restore" -> current.meta.deletedAt == null
                    "update" -> latestEffects[id]?.version == current.meta.version || current is Quota && current.meta.deletedAt == null && effects.isEmpty() && goal.expected.isNotEmpty() && goal.targetVersions[id] == current.meta.version
                    else -> latestEffects[id]?.version == current.meta.version
                }
                if (satisfied && current is Plan && goal.op in setOf("delete", "delete_all"))
                    satisfied = id !in pendingReminderIds
                if (satisfied && current != null && goal.expected.isNotEmpty() && goal.op !in setOf("delete", "delete_all", "forget")) {
                    val actual = expectedDocument(current, goal, turn.localDate)
                    val fields = goal.expected.filter { (key, value) -> !ExpectedValues.matches(key, value, actual[key]) }.keys
                    mismatched += fields
                    if (current is Quota && fields.isNotEmpty()) details += QuotaInput.differences(goal.expected, actual)
                    satisfied = fields.isEmpty()
                }
                if (!satisfied) missing += id
            }
            GoalCheck(goal.id, missing.isEmpty(), missing, ids.size, when {
                mismatched.isNotEmpty() -> "value_mismatch"
                !goal.resolved -> "unresolved_scope"
                missing.isNotEmpty() && effects.isNotEmpty() -> "state_changed"
                missing.isNotEmpty() -> "not_completed"
                effects.isEmpty() -> "already_satisfied"
                else -> "verified"
            }, mismatched.toList(), details.toList())
        }
        return task.copy(checks = checks, revision = task.revision + 1)
    }

    private suspend fun expectedDocument(record: BusinessRecord, goal: TaskGoal, sourceDay: String): JsonObject {
        val day = (goal.expected["on_date"] ?: goal.expected["age_as_of"])?.takeUnless { it is JsonNull }?.jsonPrimitive?.content?.let(java.time.LocalDate::parse) ?: java.time.LocalDate.parse(sourceDay)
        val actual = tools.document(record, onDate = day).toMutableMap()
        if (record is Plan) {
            actual["on_date"] = JsonPrimitive(day.toString())
            if (goal.op == "schedule") {
                val timing = PlanSchedule(record).timing(day)
                actual["clock"] = timing.clock?.let(::JsonPrimitive) ?: JsonNull
                actual["time_hint"] = timing.timeHint?.let(::JsonPrimitive) ?: JsonNull
                actual["day"] = JsonPrimitive(timing.day.toString())
                actual["state"] = JsonPrimitive(timing.state ?: "active")
            }
            if (goal.op == "goal") actual["state"] = JsonPrimitive(dao.lastPlanEvent(record.meta.id, day.toString())?.state ?: "active")
            if (goal.expected.keys.any { it in setOf("done", "completed_steps") }) {
                val progress = dao.progress(record.meta.id, day.toString())
                actual["done"] = JsonPrimitive(progress?.done == true)
                actual["completed_steps"] = json.encodeToJsonElement(PlanContent.checked(progress).sorted())
            }
        }
        return JsonObject(actual)
    }

    fun factReply(task: StewardTask): String {
        val goals = task.intent?.goals.orEmpty()
        val complete = goals.filter { goal -> task.checks.any { it.goalId == goal.id && it.satisfied } }
        val parts = complete.groupBy { it.module to it.op }.map { (key, list) ->
            val count = list.flatMap { it.targetIds }.distinct().size
            val noun = when (key.first) { "plan" -> "计划"; "note" -> "备忘"; "ledger" -> "账目"; "measurement" -> "测量记录"; "profile" -> "资料"; "quota" -> "配额"; else -> "记录" }
            val action = when (key.second) { "add" -> "创建"; "delete", "delete_all" -> "取消"; "restore" -> "恢复"; "forget" -> "遗忘"; "undo" -> "撤销"; else -> "更新" }
            if (count == 0) "核对过了，当前没有需要处理的匹配${noun}" else if (task.effects.none { e -> list.any { it.id == e.goalId } }) "核对过了，${count}项${noun}已经是要求的状态" else "已${action}${count}项${noun}"
        }
        val pending = goals.size - complete.size
        val mismatches = task.checks.filter { !it.satisfied && it.status in setOf("value_mismatch", "state_changed") }
        val details = mismatches.flatMap { it.details }.distinct()
        if (details.isNotEmpty()) return "已有配额保存，当前核对有差异：${details.take(4).joinToString("；")}。原记录已保留。"
        if (mismatches.isNotEmpty()) return parts.joinToString("；").let { if (it.isBlank()) "已有记录保存" else it } +
            "；${mismatches.size}项目标的当前结果核对未通过，已保存内容保留。" +
            if (mismatches.any { it.mismatchedFields.isNotEmpty() }) "需要核对的内容：${mismatches.flatMap { it.mismatchedFields }.distinct().joinToString("、") { ExpectedValues.label(it) }}。" else "请核对后来发生的修改。"
        return parts.joinToString("；").ifBlank { "本轮目标尚未全部完成" } + if (pending > 0) "；还有${pending}项目标未完成，已保存部分保留。" else "。实际结果见记录卡。"
    }
}
