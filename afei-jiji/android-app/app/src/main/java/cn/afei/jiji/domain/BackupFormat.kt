package cn.afei.jiji.domain

import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.AppSettings
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate

@Serializable
data class BackupSnapshot(
    val formatVersion: Int = 1,
    val createdAt: Long,
    val sequence: Long,
    val settings: AppSettings,
    val ledger: List<LedgerEntry>,
    val plans: List<Plan>,
    val progress: List<PlanProgress>,
    val planEvents: List<PlanEvent>,
    val notes: List<Note>,
    val drafts: List<NoteDraft>,
    val measurements: List<Measurement>,
    val quotas: List<Quota>,
    val quotaRevisions: List<QuotaRevision>,
    val profiles: List<Profile>,
    val memories: List<Memory>,
    val evidence: List<MemoryEvidence>,
    val exclusions: List<MemoryExclusion>,
    val messages: List<Message>,
    val turns: List<AiTurn>,
    val batches: List<ChangeBatch>,
    val history: List<ChangeEvent>,
    val reminders: List<ReminderTask>,
    val images: List<ChatImage> = emptyList(),
    val contextNotes: List<ConversationNote> = emptyList(),
    val balances: List<BalanceAccount> = emptyList(),
) {
    fun counts(): Map<String, Int> = linkedMapOf("账目" to ledger.size, "计划" to plans.size, "逐日进度" to progress.size,
        "目标状态" to planEvents.size, "字条" to notes.size, "草稿" to drafts.size, "测量" to measurements.size,
        "配额" to quotas.size, "配额规则" to quotaRevisions.size, "个人资料" to profiles.size, "印象" to memories.size,
        "依据" to evidence.size, "遗忘约束" to exclusions.size, "聊天" to messages.size, "对话轮次" to turns.size,
        "操作批次" to batches.size, "操作历史" to history.size, "提醒任务" to reminders.size).apply { if (images.isNotEmpty()) put("聊天图片", images.size); if (contextNotes.isNotEmpty()) put("对话阶段记录", contextNotes.size); if (balances.isNotEmpty()) put("余额校准", balances.size) }

    fun validate(json: Json, today: LocalDate) {
        require(formatVersion == 1) { "暂不支持这个备份版本" }
        require(createdAt >= 0 && sequence >= 0) { "备份元数据无效" }
        validateSettings(settings)
        require(counts().values.sumOf { it.toLong() } <= 2_000_000) { "备份条目超过当前设备处理范围，尚未修改本地数据" }
        require(balances.size <= 1) { "余额校准记录重复" }
        val records: List<BusinessRecord> = balances + ledger + plans + notes + measurements + quotas + profiles + memories + messages
        records.forEach { record ->
            require(record.meta.id.isNotBlank() && record.meta.epoch.isNotBlank()) { "记录身份缺失" }
            java.time.ZoneId.of(record.meta.createdZone); java.time.ZoneId.of(record.meta.updatedZone)
            require((record.meta.deletedAt ?: 0L) >= 0) { "删除时刻无效" }
            if (record !is Memory || record.meta.deletedAt == null || record.content.isNotBlank()) validateRecord(record, today)
            require(record.meta.version > 0 && record.meta.createdAt >= 0 && record.meta.updatedAt >= 0) { "记录版本或时刻无效" }
        }
        fun unique(values: List<String>, label: String) { require(values.size == values.toSet().size) { "$label 有重复身份" } }
        unique(records.map { it.kind + ":" + it.meta.id }, "业务记录")
        unique(memories.filter { it.meta.deletedAt == null }.mapNotNull { it.slot }, "个人资料项")
        unique(progress.map { it.planId + ":" + it.day }, "逐日进度")
        unique(planEvents.map { it.id }, "目标事件"); unique(drafts.map { it.id }, "草稿")
        unique(quotaRevisions.map { it.id }, "配额版本"); unique(exclusions.map { it.id }, "遗忘标记")
        unique(turns.map { it.id }, "对话轮次"); unique(batches.map { it.id }, "操作批次"); unique(history.map { it.id }, "操作历史")
        unique(evidence.map { it.memoryId + ":" + it.sourceType + ":" + it.sourceId }, "记忆依据")
        unique(reminders.map { it.id }, "提醒任务")
        unique(images.map { it.id }, "聊天图片")
        unique(contextNotes.map { it.id }, "对话阶段记录")
        contextNotes.forEach { note ->
            require(note.id.isNotBlank() && note.topic.length in 1..100 && note.summary.length in 1..2000 && note.createdAt >= 0 && note.updatedAt >= note.createdAt)
            val refs = json.decodeFromString<List<ConversationSource>>(note.sourcesJson)
            require(refs.size in 1..40 && refs.all { it.id.isNotBlank() && it.version > 0 })
        }
        val messageIds = messages.filter { it.role == "user" }.map { it.meta.id }.toSet()
        images.forEach { require(it.messageId in messageIds) { "图片没有对应的聊天消息" }; it.validate() }
        images.groupBy { it.messageId }.values.forEach { group -> require(group.map { it.position }.sorted() == group.indices.toList()) { "聊天图片顺序不正确" } }
        val imageCounts = images.groupingBy { it.messageId }.eachCount()
        messages.forEach { require(it.imageCount in 0..3 && it.imageCount == (imageCounts[it.meta.id] ?: 0)) { "聊天图片数量不对应" } }
        val planIds = plans.map { it.meta.id }.toSet()
        val memoryIds = memories.map { it.meta.id }.toSet()
        evidence.forEach { require(it.memoryId in memoryIds && it.sourceId.isNotBlank() && it.sourceVersion > 0) { "印象依据身份不正确" } }
        exclusions.forEach { exclusion ->
            require(exclusion.id.isNotBlank() && exclusion.at >= 0 && Regex("[0-9a-f]{64}").matches(exclusion.contentHash)) { "遗忘约束不正确" }
            json.decodeFromString<List<MemoryEvidence>>(exclusion.evidenceJson)
        }
        progress.forEach {
            require(it.planId in planIds && it.version > 0); LocalDate.parse(it.day)
            val plan = plans.single { plan -> plan.meta.id == it.planId }
            val steps = PlanContent.steps(plan, it); PlanContent.validateSteps(steps)
            val checked = json.decodeFromString<List<String>>(it.completedStepsJson)
            require(checked.distinct().size == checked.size && checked.all { id -> steps.any { step -> step.id == id } }) { "动作进度不对应这次安排" }
            if (steps.isNotEmpty()) require(it.done == (checked.size == steps.size)) { "整体完成状态与动作不一致" }
        }
        planEvents.forEach { require(it.planId in planIds && it.state in setOf("active", "achieved", "ended")); LocalDate.parse(it.day) }
        drafts.forEach { require(it.revision >= 0 && it.body.length <= 2000 && it.title.length <= 50) }
        quotaRevisions.forEach { LocalDate.parse(it.effectiveDate); val rule = json.decodeFromString<BusinessRecord>(it.quotaJson); require(rule is Quota); validateRecord(rule, today) }
        val historyById = history.associateBy { it.id }
        batches.forEach { batch -> json.decodeFromString<List<String>>(batch.eventIdsJson).forEach { id -> require(historyById[id]?.batchId == batch.id) { "执行回执与操作历史不对应" } } }
        history.forEach { event ->
            require(event.beforeVersion == null || event.beforeVersion < event.afterVersion)
            listOfNotNull(event.beforeJson, event.afterJson).forEach { text ->
                val snapshot = json.decodeFromString<RecordSnapshot>(text)
                require(snapshot.record.meta.id == event.targetId && snapshot.record.kind == event.targetType) { "操作快照身份不对应" }
            }
        }
        // Historical target IDs may legitimately be absent after a prior restore.
    }

    fun applyExclusions(all: List<MemoryExclusion>, json: Json, now: Long, includeMemories: Boolean = true): BackupSnapshot {
        val merged = (all + exclusions).groupBy { it.id }.map { (_, values) ->
            require(values.distinct().size == 1) { "遗忘标记身份冲突，未恢复数据" }; values.first()
        }
        val excludedSources = merged.flatMap { json.decodeFromString<List<MemoryEvidence>>(it.evidenceJson) }.map { it.sourceType to it.sourceId }.toSet()
        val sources = (ledger + plans + notes + measurements + quotas + profiles + messages).associateBy { it.kind to it.meta.id }
        val evidenceByMemory = evidence.groupBy { it.memoryId }
        val cleaned = memories.map { memory ->
            val refs = evidenceByMemory[memory.meta.id].orEmpty()
            val reasserted = json.decodeFromString<List<String>>(memory.reassertedExclusionIdsJson).toSet()
            val forgotten = !includeMemories || merged.any { it.contentHash == memoryHash(memory.content) && it.id !in reasserted } || refs.any { (it.sourceType to it.sourceId) in excludedSources }
            if (forgotten) memory.copy(content = "", valid = false, meta = memory.meta.copy(deletedAt = memory.meta.deletedAt ?: now))
            else memory.copy(valid = memory.valid && refs.isNotEmpty() && refs.all { e -> e.sourceType == "manual" || sources[e.sourceType to e.sourceId]?.let { it.meta.deletedAt == null && it.meta.version == e.sourceVersion } == true })
        }
        val erased = cleaned.filter { it.content.isBlank() }.map { it.meta.id }.toSet()
        val redactedHistory = history.map { event ->
            if (event.targetType != "memory") event else {
                fun redact(value: String?): String? = value?.let { json.decodeFromString<RecordSnapshot>(it) }?.let { snapshot ->
                    json.encodeToString(RecordSnapshot.serializer(), snapshot.copy(record = (snapshot.record as Memory).copy(content = "")))
                }
                event.copy(summary = "印象操作", beforeJson = redact(event.beforeJson), afterJson = redact(event.afterJson))
            }
        }
        val cleanedTurns = turns.map { turn ->
            val task = StewardTask.read(json, turn)
            val unfinished = task.intent != null && !task.complete && (task.pending.isNotEmpty() || task.intent.mode == "clarify")
            turn.copy(frozenActions = null, taskJson = "{}", state = if (turn.state in setOf("done", "cancelled", "error", "interrupted")) turn.state else "interrupted",
                error = if (unfinished) "备份中的任务尚未全部完成，已保存内容仍保留。请重新说明要继续的部分。" else turn.error)
        }
        val messagesById = messages.associateBy { it.meta.id }
        val privacyFloor = merged.maxOfOrNull { it.at } ?: 0
        val retainedNotes = contextNotes.filter { note -> runCatching {
            json.decodeFromString<List<ConversationSource>>(note.sourcesJson).all { ref -> messagesById[ref.id]?.let { !it.archived && it.meta.deletedAt == null && it.meta.version == ref.version && it.meta.createdAt > privacyFloor } == true }
        }.getOrDefault(false) }
        return copy(memories = cleaned, evidence = evidence.filter { it.memoryId !in erased }, exclusions = merged, history = redactedHistory, turns = cleanedTurns, contextNotes = retainedNotes)
    }
}

@Serializable data class BackupManifest(val format: String = "afei-jiji-backup", val version: Int = 1, val createdAt: Long, val counts: Map<String, Int>, val payloadSha256: String, val complete: String = "AFEI_JIJI_COMPLETE")

fun mergeHistory(current: List<ChangeEvent>, incoming: List<ChangeEvent>): List<ChangeEvent> {
    val result = current.associateBy { it.id }.toMutableMap()
    for (event in incoming) {
        val old = result[event.id]
        if (old == null) result[event.id] = event else {
            require(old.copy(undone = false, undoEventId = null) == event.copy(undone = false, undoEventId = null)) { "同一操作身份对应不同内容，未恢复数据" }
            result[event.id] = old.copy(undone = old.undone || event.undone, undoEventId = old.undoEventId ?: event.undoEventId)
        }
    }
    return result.values.sortedWith(compareBy({ it.at }, { it.id }))
}
