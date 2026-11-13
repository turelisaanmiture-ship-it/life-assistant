package cn.afei.jiji.domain

import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.*
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RecordService @Inject constructor(
    val db: AppDatabase,
    private val settings: SettingsStore,
    private val gate: WriteGate,
    private val json: Json,
    private val clock: Clock,
    private val privacy: MemoryPrivacy = MemoryPrivacy(),
) {
    private val dao get() = db.dao()
    private val _ledgerMoneyEvents = MutableSharedFlow<LedgerMoneyEvent>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val ledgerMoneyEvents = _ledgerMoneyEvents.asSharedFlow()
    private fun now() = clock.millis()
    private fun today() = LocalDate.now(clock)
    suspend fun epoch(): String = withContext(Dispatchers.IO) { dao.state().epoch }
    suspend fun allowedModules(): Set<String> = settings.read().aiModules
    suspend fun settingsSnapshot() = settings.read()

    private suspend fun hasSimilarAddition(mutations: List<Mutation>): Boolean {
        for (mutation in mutations.filterIsInstance<Mutation.Put>()) {
            val entry = mutation.record as? LedgerEntry ?: continue
            if (mutation.expectedVersion == 0L && dao.hasSimilarLedger(entry.type, entry.cents, entry.occurredDate, entry.note)) return true
        }
        return false
    }
    suspend fun needsAdditionReview(mutations: List<Mutation>): Boolean = withContext(Dispatchers.IO) {
        if (mutations.none { it is Mutation.Put && it.expectedVersion == 0L && it.record is LedgerEntry }) return@withContext false
        require("ledger" in settings.read().aiModules) { "管家没有操作此模块的权限" }
        hasSimilarAddition(mutations)
    }

    suspend fun execute(batch: MutationBatch): Receipt = withContext(Dispatchers.IO) {
        var committed = false
        val revert = batch.mutations.singleOrNull() as? Mutation.Revert
        if (revert != null) return@withContext undo(revert.batchId, revert.eventId, batch.id, batch.epoch, batch.actor, batch.turnId, batch.generation, batch.confirmationId)
        require(batch.mutations.none { it is Mutation.Revert }) { "撤销请作为单独任务处理" }
        gate.mutex.withLock {
            gate.checkWritable()
            val preferences = settings.read()
            db.writeTransaction {
                val bulkPlans = preferences.fullAccess && batch.actor == "AI" && batch.expectedSerial != null && batch.mutations.all { it is Mutation.Delete && it.kind == "plan" }
                require(batch.mutations.isNotEmpty() && (bulkPlans || (preferences.fullAccess && batch.actor == "AI") || batch.mutations.size <= 20)) { "一次最多处理20项操作" }
                require(batch.actor in setOf("用户", "AI")) { "未知操作来源" }
                val state = dao.state()
                check(state.epoch == batch.epoch) { "数据已恢复过，请重新打开并核对这次操作" }
                val fingerprint = sha256(json.encodeToString(batch.mutations))
                dao.batch(batch.id)?.let {
                    require(it.fingerprint == fingerprint) { "操作编号已被不同内容使用" }
                    return@writeTransaction Receipt(it, dao.batchEvents(it.id))
                }
                batch.confirmationId?.let { id -> dao.confirmedBatch(id)?.let { old ->
                    require(old.fingerprint == fingerprint) { "确认内容已变化" }
                    return@writeTransaction Receipt(old, dao.batchEvents(old.id))
                } }
                check(batch.expectedSerial == null || batch.expectedSerial == state.writeSerial) { "依据刚刚发生变化，请重新整理" }
                check(batch.generation == null || batch.generation == state.generation) { "操作已停止或权限已变化" }
                batch.turnId?.let { id ->
                    val turn = dao.turn(id) ?: error("原任务已不存在")
                    check(turn.epoch == state.epoch && turn.generation == state.generation && turn.state !in setOf("cancelled", "interrupted")) { "原任务已停止或确认已失效" }
                    if (batch.actor == "AI") {
                        checkTaskSource(turn)
                        val intent = StewardTask.intent(json, turn)
                        if (intent != null) require(batch.mutations.all { val action = it.taskPermission(); intent.permits(action.module, action.op) }) { "操作不在当前需求范围" }
                        if (!intent?.goals.isNullOrEmpty()) require(batch.mutations.all { mutation ->
                            val action = mutation.taskPermission()
                            intent!!.goals.any { it.permits(action.module, action.op, mutation.target.second) }
                        }) { "操作对象不在当前目标的已核对范围" }
                        require(dao.taskBatches(listOf(id)).isEmpty() || (preferences.fullAccess && intent?.mode == "execute")) { "继续新步骤前需要重新核对当前目标，已保存内容不能重复提交" }
                    }
                }
                checkLinkedConfirmation(batch.turnId, batch.confirmationId, batch.mutations, state)
                require(batch.mutations.map { it.target }.distinct().size == batch.mutations.size) { "同一批次对同一记录有冲突操作，请重新核对" }
                if (batch.actor == "AI") {
                    require(batch.mutations.all { it.target.first in preferences.aiModules }) { "管家没有操作此模块的权限" }
                    require(preferences.fullAccess || batch.confirmationId != null || !hasSimilarAddition(batch.mutations)) { "发现与已有账目日期、金额和备注相同的新增项，请核对是否已记过；确实是另一笔时需由用户确认" }
                    val guided = batch.turnId?.let { dao.turn(it)?.guidanceId } != null
                    val destructive = batch.mutations.any { it is Mutation.Delete || it is Mutation.Schedule || (it is Mutation.Put && it.record is Plan && (guided || PlanContent.steps(it.record).isNotEmpty() || PlanContent.weekdays(it.record).isNotEmpty())) } || batch.mutations.count { it.expectedVersion > 0 && it !is Mutation.Forget } > 1
                    require(preferences.fullAccess || !destructive || batch.confirmationId != null) { "这些操作需要先确认具体记录" }
                }
                var sequence = state.writeSerial
                val affectedDays = mutableSetOf(today().toString())
                for (m in batch.mutations) {
                    (dao.getRecord(m.target.first, m.target.second) as? LedgerEntry)?.let { affectedDays += it.occurredDate }
                    ((m as? Mutation.Put)?.record as? LedgerEntry)?.let { affectedDays += it.occurredDate }
                }
                val beforeQuota = affectedDays.associateWith { quotaStatus(LocalDate.parse(it)).excessSignal }
                val events = mutableListOf<ChangeEvent>()
                for (mutation in batch.mutations) {
                    val old = dao.getRecord(mutation.target.first, mutation.target.second)
                    checkVersion(old, mutation.expectedVersion)
                    val progressDay = when (mutation) { is Mutation.Progress -> mutation.day; is Mutation.StepProgress -> mutation.day; else -> null }
                    val goalChanged = mutation is Mutation.Goal
                    val before = old?.let { snapshot(it, progressDay, goalChanged) }
                    val timestamp = now()
                    var action = "修改"
                    var summary: String? = null
                    val changed: BusinessRecord? = when (mutation) {
                        is Mutation.Put -> {
                            require(mutation.record !is Memory) { "印象必须提供有效依据" }
                            check(mutation.record.meta.epoch == state.epoch) { "编辑内容属于恢复前的数据，请重新核对" }
                            require(mutation.record.meta.deletedAt == null) { "删除必须使用明确的删除操作" }
                            require(old?.meta?.deletedAt == null || old is Quota || old is Profile || old is BalanceAccount) { "这条记录在回收站，请先恢复" }
                            validateRecord(mutation.record, today())
                            val normalized = when (val value = mutation.record) {
                                is BalanceAccount -> {
                                    require(batch.actor == "用户") { "当前余额需由你核对后设置" }
                                    value.copy(baselineNetCents = dao.ledgerNet())
                                }
                                is Quota -> QuotaRules.normalized(value)
                                else -> value
                            }
                            if (old != null && sameFields(old, normalized)) null else {
                                action = if (old == null) "添加" else "修改"
                                if (normalized is BalanceAccount) action = "校准余额"
                                normalized
                            }
                        }
                        is Mutation.Delete -> {
                            require(old != null) { "记录已不存在" }
                            require(old !is Memory) { "请使用遗忘操作" }
                            action = "删除"
                            if (old.meta.deletedAt != null) null else old.withMeta(old.meta.copy(deletedAt = timestamp))
                        }
                        is Mutation.Restore -> {
                            require(old != null && old !is Memory) { "这条记录无法恢复" }
                            action = "恢复"
                            if (old.meta.deletedAt == null) null else old.withMeta(old.meta.copy(deletedAt = null))
                        }
                        is Mutation.Progress -> {
                            val plan = activePlan(old)
                            val day = LocalDate.parse(mutation.day)
                            require(PlanSchedule(plan).containsSource(day) || dao.progress(plan.meta.id, mutation.day) != null) { "这一天不在计划安排内" }
                            val scheduled = PlanSchedule(plan).timing(day)
                            require(scheduled.day <= today() || plan.kind == PlanKind.DAY) { "这次安排还没到" }
                            require(!mutation.done || scheduled.state == null) { "这次已跳过或处于暂停中，请先恢复安排" }
                            require(dao.lastPlanEvent(plan.meta.id, scheduled.day.toString())?.state !in setOf("achieved", "ended")) { "计划已经结束，请先撤回目标状态" }
                            val previous = dao.progress(plan.meta.id, mutation.day)
                            action = if (mutation.done) "完成" else "取消完成"
                            if ((previous?.done ?: false) == mutation.done && (mutation.done || PlanContent.checked(previous).isEmpty())) null else {
                                sequence++
                                val steps = PlanContent.steps(plan, previous)
                                dao.put(PlanProgress(plan.meta.id, mutation.day, mutation.done, if (mutation.done) timestamp else null, if (mutation.done) sequence else 0, (previous?.version ?: 0) + 1,
                                    json.encodeToString(if (mutation.done) steps.map { it.id } else emptyList<String>()), previous?.stepsSnapshotJson ?: plan.stepsJson.takeIf { steps.isNotEmpty() }))
                                plan
                            }
                        }
                        is Mutation.StepProgress -> {
                            val plan = activePlan(old)
                            val day = LocalDate.parse(mutation.day)
                            val schedule = PlanSchedule(plan)
                            require(schedule.containsSource(day) || dao.progress(plan.meta.id, mutation.day) != null) { "这一天不在计划安排内" }
                            val scheduled = schedule.timing(day)
                            require(scheduled.day <= today() || plan.kind == PlanKind.DAY) { "这次安排还没到" }
                            require(mutation.checks.none { it.done } || scheduled.state == null) { "这次已跳过或暂停，请先恢复安排" }
                            require(dao.lastPlanEvent(plan.meta.id, scheduled.day.toString())?.state !in setOf("achieved", "ended")) { "计划已经结束" }
                            val previous = dao.progress(plan.meta.id, mutation.day)
                            val steps = PlanContent.steps(plan, previous)
                            require(mutation.checks.size in 1..12 && mutation.checks.map { it.id }.distinct().size == mutation.checks.size) { "动作打卡需要1至12个不同动作" }
                            require(mutation.checks.all { check -> steps.any { it.id == check.id } }) { "这次安排没有这个动作，请重新查看" }
                            val checked = if (previous?.done == true) steps.map { it.id }.toSet() else PlanContent.checked(previous)
                            var next = checked
                            mutation.checks.forEach { next = if (it.done) next + it.id else next - it.id }
                            action = "更新动作打卡"
                            summary = plan.title + " · " + mutation.checks.joinToString("、") { check -> (if (check.done) "完成" else "取消") + steps.single { it.id == check.id }.title }
                            if (next == checked) null else {
                                sequence++
                                val done = next.size == steps.size
                                dao.put(PlanProgress(plan.meta.id, mutation.day, done, if (done) timestamp else null, if (done) sequence else 0, (previous?.version ?: 0) + 1,
                                    json.encodeToString(next.sorted()), previous?.stepsSnapshotJson ?: json.encodeToString(steps)))
                                plan
                            }
                        }
                        is Mutation.Goal -> {
                            val plan = activePlan(old)
                            require(mutation.state in setOf("active", "achieved", "ended"))
                            require(mutation.state != "achieved" || plan.kind in setOf(PlanKind.WEEK, PlanKind.MONTH)) { "只有周／月目标使用目标达成" }
                            action = when (mutation.state) { "achieved" -> "达成目标"; "ended" -> "结束计划"; else -> "撤回目标状态" }
                            if ((dao.lastPlanEvent(plan.meta.id, today().toString())?.state ?: "active") == mutation.state) null else {
                                sequence++
                                dao.put(PlanEvent(UUID.randomUUID().toString(), plan.meta.id, today().toString(), mutation.state, timestamp, sequence))
                                plan
                            }
                        }
                        is Mutation.Schedule -> {
                            val plan = activePlan(old)
                            if (mutation.op in setOf("skip", "move", "time")) require(dao.progress(plan.meta.id, mutation.day)?.done != true) { "这次已经完成，请先取消完成再调整" }
                            val next = PlanSchedule(plan).adjusted(mutation, today())
                            action = mutation.description()
                            if (next == plan) null else next
                        }
                        is Mutation.Remember -> {
                            check(mutation.record.meta.epoch == state.epoch) { "印象内容属于恢复前的数据" }
                            validateRecord(mutation.record, today())
                            mutation.record.slot?.let { slot ->
                                require(dao.memoryBySlot(slot)?.let { it.meta.id == mutation.record.meta.id } != false) { "这项个人资料已有旧值，请更新原印象" }
                            }
                            require(mutation.evidence.isNotEmpty()) { "印象需要有效依据" }
                            if (mutation.record.kind == MemoryKind.OBSERVATION) {
                                require(batch.expectedSerial == state.writeSerial || mutation.basedOnSerial == state.writeSerial) { "观察依据在查询后发生变化，请重新统计" }
                                require(mutation.evidence.any { it.sourceType in setOf("ledger", "plan", "note", "measurement", "quota", "profile") }) { "记录观察需要真实业务依据，不能只凭聊天推断" }
                                val modules = mutation.evidence.map { it.module }.toSet()
                                require(batch.mutations.none { it !is Mutation.Remember && it.target.first in modules }) { "先保存本轮记录，再按新的完整窗口整理观察" }
                            }
                            val exclusions = dao.exclusions()
                            val prior = exclusions.filter { it.contentHash == memoryHash(mutation.record.content) }
                            val intentTurn = batch.turnId?.let { dao.turn(it) }?.let { it.confirmationOf?.let { source -> dao.turn(source) } ?: it }
                            val trustedMessage = intentTurn?.userMessageId?.let { dao.message(it) }
                            val renewed = batch.actor == "用户" || (trustedMessage?.role == "user" &&
                                mutation.evidence.any { it.sourceType == "message" && it.sourceId == trustedMessage.meta.id } &&
                                Regex("重新记住|再记住|请记住|记住我|现在记住").containsMatchIn(trustedMessage.text))
                            require(prior.isEmpty() || renewed) { "这条印象已被遗忘，需要用户重新明确提供" }
                            val excludedSources = exclusions.flatMap { json.decodeFromString<List<MemoryEvidence>>(it.evidenceJson) }.map { it.sourceType to it.sourceId }.toSet()
                            require(mutation.evidence.none { (it.sourceType to it.sourceId) in excludedSources }) { "这些依据已被排除，不会立即重新建立印象" }
                            for (e in mutation.evidence) {
                                if (e.sourceType == "manual") {
                                    require(batch.actor == "用户" && e.module == "memory" && e.sourceVersion == 1L && e.sourceId.isNotBlank()) { "只有你主动提供的纠正才能作为直接依据" }
                                    continue
                                }
                                if (batch.actor == "AI") require(e.sourceType == "message" || e.sourceType in preferences.aiModules) { "印象依据包含未授权模块" }
                                val source = dao.getRecord(e.sourceType, e.sourceId)
                                require(source != null && source.meta.deletedAt == null && source.meta.version == e.sourceVersion) { "印象依据已失效" }
                                require(source !is Memory && (source !is Message || source.role == "user")) { "管家自己的回复不能作为个人事实依据" }
                            }
                            if (batch.actor == "AI" && mutation.record.kind == MemoryKind.FACT) {
                                require(mutation.evidence.any { e -> e.sourceType == "message" && dao.message(e.sourceId)?.let { it.role == "user" && it.text.contains(mutation.record.content) } == true }) { "个人事实必须保留用户原话，不能扩写推测" }
                            }
                            dao.clearEvidence(mutation.record.meta.id)
                            mutation.evidence.forEach { dao.put(it.copy(memoryId = mutation.record.meta.id)) }
                            action = if (old == null) "建立印象" else "纠正印象"
                            mutation.record.copy(valid = true, reassertedExclusionIdsJson = json.encodeToString(
                                if (renewed) prior.map { it.id } else emptyList<String>()))
                        }
                        is Mutation.Forget -> {
                            val memory = old as? Memory ?: error("印象已不存在")
                            dao.put(MemoryExclusion(UUID.randomUUID().toString(), memoryHash(memory.content), json.encodeToString(dao.evidence(memory.meta.id)), timestamp))
                            dao.clearEvidence(memory.meta.id)
                            dao.clearFrozenActions()
                            action = "遗忘印象"
                            dao.unfinishedTurns().forEach { dao.put(it.copy(state = "cancelled", frozenActions = null, error = "已遗忘相关内容，旧请求不再继续")) }
                            memory.copy(content = "", valid = false, meta = memory.meta.copy(deletedAt = timestamp))
                        }
                        is Mutation.Revert -> error("撤销不能与其他变化混在一起")
                    }
                    if (changed == null) continue
                    sequence++
                    val newMeta = changed.meta.copy(epoch = state.epoch, version = (old?.meta?.version ?: 0) + 1, createdAt = old?.meta?.createdAt ?: timestamp, updatedAt = timestamp, source = old?.meta?.source ?: batch.actor, createdZone = old?.meta?.createdZone ?: clock.zone.id, updatedZone = clock.zone.id)
                    val record = changed.withMeta(newMeta)
                    dao.putRecord(record)
                    dao.invalidateEvidence(record.kind, record.meta.id)
                    dao.invalidateObservations(if (record is BalanceAccount) "ledger" else record.kind)
                    if (record is Quota) dao.put(QuotaRevision(UUID.randomUUID().toString(), today().toString(), sequence, json.encodeToString<BusinessRecord>(record), timestamp))
                    if (record is Plan) enqueuePlan(record)
                    val after = snapshot(record, progressDay, goalChanged)
                    val event = ChangeEvent(UUID.randomUUID().toString(), batch.id, batch.actor, record.kind, record.kind, record.meta.id, action, if (record is Memory) action else summary ?: record.label,
                        before?.let { json.encodeToString(it.redacted()) }, json.encodeToString(after.redacted()), old?.meta?.version, newMeta.version, timestamp, zoneId = clock.zone.id)
                    dao.put(event)
                    events += event
                }
                for (day in affectedDays) {
                    val status = quotaStatus(LocalDate.parse(day))
                    if (status.quota?.remind == true && status.excessSignal > (beforeQuota[day] ?: 0)) {
                        dao.put(ReminderTask("quota:${batch.id}", "quota", day, state.epoch, status.quota.meta.version, now()))
                        break
                    }
                }
                val receipt = ChangeBatch(batch.id, fingerprint, batch.turnId, batch.confirmationId, batch.actor, state.epoch, now(), json.encodeToString(events.map { it.id }))
                dao.put(receipt)
                for (draft in batch.completedDrafts) {
                    val saved = dao.draft(draft.id)
                    if (saved?.epoch == draft.epoch && saved.revision <= draft.revision) dao.dismissDraft(draft.id, draft.revision)
                }
                val forgetting = batch.mutations.any { it is Mutation.Forget }
                val deletedSources = batch.mutations.any { it is Mutation.Delete }
                val invalidateRequest = forgetting || (deletedSources && batch.actor != "AI")
                val nextState = state.copy(writeSerial = sequence, generation = state.generation + if (invalidateRequest) 1 else 0, contextCutoffAt = if (forgetting) now() else state.contextCutoffAt, contextBoundaryReason = if (forgetting) "forget" else state.contextBoundaryReason)
                if (forgetting) { dao.clearGuidance(); dao.clearConversationNotes() }
                else {
                    batch.mutations.filterIsInstance<Mutation.Delete>().filter { it.kind == "message" }.forEach { dao.invalidateGuidanceMessage(it.id) }
                    if (invalidateRequest) dao.rebindGuidance(state.epoch, state.generation, nextState.generation)
                }
                dao.put(nextState)
                batch.turnId?.let { id -> dao.turn(id)?.let { turn ->
                    val actions = if (bulkPlans) listOf(TaskPermission("plan", "delete_all")) else batch.mutations.map { it.taskPermission() }
                    dao.put(turn.copy(batchId = receipt.id, frozenActions = null, state = if (forgetting) "done" else "replying", generation = nextState.generation,
                        taskJson = progressedTask(turn, actions, batch.mutations.map { it.taskPermission() to it.target.second }, receipt.id)))
                    if (forgetting) dao.message(turn.assistantMessageId)?.let { message -> dao.put(message.copy(text = "已经忘记相关印象，并停止沿用旧上下文。原始账目、字条和聊天仍保留。", meta = message.meta.copy(updatedAt = now(), version = message.meta.version + 1))) }
                } }
                propagateContinuation(batch.turnId)
                finishLinkedConfirmation(batch.turnId, batch.mutations.map { it.taskPermission() }, batch.mutations.map { it.taskPermission() to it.target.second }, receipt.id)
                committed = true
                Receipt(receipt, events)
            }.also { receipt ->
                if (committed) receipt.events.filter { it.targetType == "ledger" && it.action == "添加" && it.beforeJson == null }.forEach { event ->
                    val record = event.afterJson?.let { json.decodeFromString<RecordSnapshot>(it).record } as? LedgerEntry
                    if (record != null && record.type != LedgerType.TRANSFER)
                        _ledgerMoneyEvents.tryEmit(LedgerMoneyEvent(event.id, receipt.batch.epoch, record.type, record.cents))
                }
                if (receipt.events.any { it.action == "遗忘印象" }) privacy.erase(dao.exclusions())
            }
        }
    }

    suspend fun undo(batchId: String, eventId: String? = null, commandId: String = UUID.randomUUID().toString(), expectedEpoch: String,
        actor: String = "用户", turnId: String? = null, generation: Long? = null, confirmationId: String? = null): Receipt = withContext(Dispatchers.IO) {
        gate.mutex.withLock {
            gate.checkWritable()
            db.writeTransaction {
                val state = dao.state()
                check(state.epoch == expectedEpoch) { "数据代次已经改变，请重新核对" }
                dao.batch(commandId)?.let { require(it.fingerprint == sha256("undo:$batchId:$eventId")) { "撤销编号已被不同内容使用" }; return@writeTransaction Receipt(it, dao.batchEvents(it.id)) }
                confirmationId?.let { id -> dao.confirmedBatch(id)?.let { old ->
                    require(old.fingerprint == sha256("undo:$batchId:$eventId")) { "确认内容已变化" }
                    return@writeTransaction Receipt(old, dao.batchEvents(old.id))
                } }
                check(generation == null || generation == state.generation) { "操作已停止或权限已变化" }
                turnId?.let { id -> val turn = dao.turn(id); require(turn?.state !in setOf(null, "cancelled", "interrupted")) { "原任务已停止或确认已失效" }; if (actor == "AI") checkTaskSource(turn!!) }
                checkLinkedConfirmation(turnId, confirmationId, listOf(Mutation.Revert(batchId, eventId)), state)
                val source = dao.batch(batchId) ?: error("找不到原操作回执")
                val candidates = dao.batchEvents(source.id).filter { !it.undone && (eventId == null || it.id == eventId) }
                if (actor == "AI") {
                    val preferences = settings.read()
                    require((preferences.fullAccess || confirmationId != null) && candidates.all { it.targetType in preferences.aiModules && it.targetType != "memory" }) { "撤销需要确认或完整权限，且管家必须获准操作全部相关模块；印象请使用明确的遗忘操作" }
                    require(candidates.isNotEmpty()) { "这次操作已经撤销，没有待撤销的记录" }
                    turnId?.let { id ->
                        val intent = StewardTask.intent(json, dao.turn(id)!!)
                        if (intent != null) require(candidates.all { event -> intent.permits(event.targetType, "undo") &&
                            (intent.goals.isEmpty() || intent.goals.any { it.permits(event.targetType, "undo", event.targetId) }) }) { "撤销对象不在当前目标的已核对范围" }
                    }
                }
                val conflicts = candidates.filter {
                    val current = dao.getRecord(it.targetType, it.targetId)
                    val after = it.afterJson?.let { value -> json.decodeFromString<RecordSnapshot>(value).record }
                    current == null || after == null || current.meta.version != it.afterVersion || !sameFields(current, after) || (it.targetType == "memory" && it.beforeJson != null)
                }
                if (conflicts.isNotEmpty()) throw RecordConflict(conflicts.map { it.summary })
                var sequence = state.writeSerial
                val events = mutableListOf<ChangeEvent>()
                var privacyChanged = false
                var contextChanged = false
                for (event in candidates) {
                    val current = dao.getRecord(event.targetType, event.targetId)!!
                    val beforeSnapshot = event.beforeJson?.let { json.decodeFromString<RecordSnapshot>(it) }
                    val currentSnapshot = snapshot(current, beforeSnapshot?.progressDay, beforeSnapshot?.goalChanged == true)
                    var restored = beforeSnapshot?.record ?: current.withMeta(current.meta.copy(deletedAt = now()))
                    if (current is Memory) {
                        dao.put(MemoryExclusion(UUID.randomUUID().toString(), memoryHash(current.content), json.encodeToString(dao.evidence(current.meta.id)), now()))
                        dao.clearEvidence(current.meta.id); dao.clearFrozenActions()
                        restored = current.copy(content = "", valid = false, meta = current.meta.copy(deletedAt = now()))
                    }
                    if (restored is Message && current is Message) restored = restored.copy(text = current.text, archived = current.archived, imageCount = current.imageCount)
                    val metadata = current.meta.copy(version = current.meta.version + 1, updatedAt = now(), updatedZone = clock.zone.id, deletedAt = restored.meta.deletedAt)
                    restored = restored.withMeta(metadata)
                    privacyChanged = privacyChanged || current is Memory
                    contextChanged = contextChanged || current is Memory || current is Message || restored.meta.deletedAt != null
                    dao.putRecord(restored)
                    sequence++
                    if (restored is Plan) {
                        beforeSnapshot?.progressDay?.let { day ->
                            val previous = beforeSnapshot.progress
                            dao.put((previous ?: PlanProgress(restored.meta.id, day, false, null, 0, 0)).copy(version = (dao.progress(restored.meta.id, day)?.version ?: 0) + 1))
                        }
                        if (beforeSnapshot?.goalChanged == true) dao.put(PlanEvent(UUID.randomUUID().toString(), restored.meta.id, today().toString(), beforeSnapshot.goalState ?: "active", now(), sequence))
                        enqueuePlan(restored)
                    }
                    if (restored is Quota) dao.put(QuotaRevision(UUID.randomUUID().toString(), today().toString(), sequence, json.encodeToString<BusinessRecord>(restored), now()))
                    dao.invalidateEvidence(restored.kind, restored.meta.id)
                    dao.invalidateObservations(if (restored is BalanceAccount) "ledger" else restored.kind)
                    val undoEvent = ChangeEvent(UUID.randomUUID().toString(), commandId, actor, restored.kind, restored.kind, restored.meta.id, "撤销" + event.action, event.summary,
                        json.encodeToString(currentSnapshot.redacted()), json.encodeToString(snapshot(restored, beforeSnapshot?.progressDay, beforeSnapshot?.goalChanged == true).redacted()), current.meta.version, restored.meta.version, now(), zoneId = clock.zone.id, relatedEventId = event.id)
                    dao.put(undoEvent)
                    dao.put(event.copy(undone = true, undoEventId = undoEvent.id))
                    events += undoEvent
                }
                val receipt = ChangeBatch(commandId, sha256("undo:$batchId:$eventId"), turnId, confirmationId, actor, state.epoch, now(), json.encodeToString(events.map { it.id }))
                dao.put(receipt)
                val invalidateRequest = contextChanged && actor != "AI"
                if (privacyChanged) { dao.clearGuidance(); dao.clearConversationNotes() }
                else {
                    candidates.filter { it.targetType == "message" }.forEach { dao.invalidateGuidanceMessage(it.targetId) }
                    if (invalidateRequest) dao.rebindGuidance(state.epoch, state.generation, state.generation + 1)
                }
                dao.put(state.copy(writeSerial = sequence, generation = state.generation + if (invalidateRequest) 1 else 0,
                    contextCutoffAt = if (privacyChanged) now() else state.contextCutoffAt, contextBoundaryReason = if (privacyChanged) "forget" else state.contextBoundaryReason))
                turnId?.let { id -> dao.turn(id)?.let { dao.put(it.copy(batchId = receipt.id, frozenActions = null, state = "replying", generation = state.generation + if (invalidateRequest) 1 else 0,
                    taskJson = progressedTask(it, candidates.map { event -> TaskPermission(event.targetType, "undo") }, candidates.map { TaskPermission(it.targetType, "undo") to it.targetId }, receipt.id))) } }
                propagateContinuation(turnId)
                finishLinkedConfirmation(turnId, candidates.map { TaskPermission(it.targetType, "undo") }, candidates.map { TaskPermission(it.targetType, "undo") to it.targetId }, receipt.id)
                Receipt(receipt, events)
            }.also { receipt -> if (receipt.events.any { it.targetType == "memory" }) privacy.erase(dao.exclusions()) }
        }
    }

    private suspend fun progressedTask(turn: AiTurn, actions: List<TaskPermission>, targets: List<Pair<TaskPermission, String>> = emptyList(), batchId: String? = null): String {
        val task = StewardTask.read(json, turn)
        if (task.intent?.let { it.appliesTo(turn) && it.mode == "execute" } != true) return turn.taskJson
        val effects = mutableListOf<TaskEffect>()
        if (batchId != null) for ((action, id) in targets) {
            val version = dao.getRecord(action.module, id)?.meta?.version ?: continue
            for (goal in task.intent.goals.filter { it.permits(action.module, action.op, id) })
                effects += TaskEffect(goal.id, action.module, action.op, id, version, batchId)
        }
        return json.encodeToString(task.applied(actions).copy(effects = (task.effects + effects).distinct(), checks = emptyList()))
    }

    /** Share actual receipts with the original task in the same transaction as the write. */
    private suspend fun propagateContinuation(turnId: String?) {
        var child = turnId?.let { dao.turn(it) } ?: return
        val seen = mutableSetOf(child.id)
        while (true) {
            val childTask = StewardTask.read(json, child)
            val parentId = childTask.continuedFrom ?: return
            check(seen.add(parentId)) { "接续任务关联异常" }
            val parent = dao.turn(parentId) ?: error("原任务已不存在")
            val parentTask = StewardTask.read(json, parent)
            val intent = parentTask.intent ?: error("原任务目标已不存在")
            val childGoals = childTask.intent?.goals.orEmpty().associateBy { it.id }
            val affected = childGoals.keys
            val goals = intent.goals.map { goal -> childGoals[goal.id]?.let { current ->
                goal.copy(targetIds = (goal.targetIds + current.targetIds).distinct(), targetVersions = goal.targetVersions + current.targetVersions, resolved = current.resolved)
            } ?: goal }
            val merged = parentTask.copy(intent = intent.copy(goals = goals), complete = false,
                effects = (parentTask.effects + childTask.effects.filter { e -> intent.goals.any { it.id == e.goalId } }).distinct(),
                checks = parentTask.checks.filter { it.goalId !in affected }, revision = parentTask.revision + 1)
            child = parent.copy(taskJson = json.encodeToString(merged))
            dao.put(child)
        }
    }

    private suspend fun checkTaskSource(turn: AiTurn) {
        val intent = StewardTask.intent(json, turn) ?: return
        val source = dao.message(turn.userMessageId)
        check(source?.let { it.role == "user" && !it.archived && it.meta.deletedAt == null && it.meta.version == intent.sourceVersion && it.text.contains(intent.quote) } == true) { "需求原话已变化，请重新核对" }
        val floor = maxOf(dao.state().contextCutoffAt, dao.exclusions().maxOfOrNull { it.at } ?: 0)
        val visited = mutableSetOf(turn.id)
        var previousId = StewardTask.read(json, turn).continuedFrom
        while (previousId != null) {
            check(visited.add(previousId)) { "接续任务关联异常" }
            val previous = dao.turn(previousId) ?: error("接续来源已不存在")
            val previousTask = StewardTask.read(json, previous)
            val previousSource = dao.message(previous.userMessageId)
            check(previous.epoch == turn.epoch && previousSource?.let { it.role == "user" && !it.archived && it.meta.deletedAt == null && it.meta.createdAt > floor && it.meta.version == previousTask.intent?.sourceVersion } == true) { "接续来源已清空、遗忘或变化，请重新核对" }
            previousId = previousTask.continuedFrom
        }
    }

    private suspend fun checkLinkedConfirmation(turnId: String?, confirmationId: String?, mutations: List<Mutation>, state: AppMeta) {
        val execution = turnId?.let { dao.turn(it) } ?: return
        val sourceId = execution.confirmationOf ?: return
        require(confirmationId == sourceId) { "确认没有关联到原操作" }
        val source = dao.turn(sourceId) ?: error("原确认已不存在")
        checkTaskSource(source)
        check(source.state == "confirming" && source.epoch == state.epoch && source.generation == state.generation && source.frozenActions != null) { "原操作已停止或确认已失效" }
        val intent = dao.message(source.userMessageId)
        check(intent != null && intent.role == "user" && intent.meta.deletedAt == null) { "原操作消息已移除" }
        require(json.decodeFromString<List<Mutation>>(source.frozenActions) == mutations) { "确认内容与待执行操作不一致" }
    }

    private suspend fun finishLinkedConfirmation(turnId: String?, actions: List<TaskPermission>, targets: List<Pair<TaskPermission, String>> = emptyList(), batchId: String? = null) {
        val sourceId = turnId?.let { dao.turn(it)?.confirmationOf } ?: return
        dao.turn(sourceId)?.let { source ->
            val progressed = progressedTask(source, actions, targets, batchId)
            val task = runCatching { json.decodeFromString<StewardTask>(progressed) }.getOrDefault(StewardTask())
            val remaining = task.intent != null && task.pending.isNotEmpty()
            dao.put(source.copy(state = if (remaining) "interrupted" else "done", frozenActions = null,
                error = if (remaining) "本次保存已完成，原目标仍有未完成部分，可以继续处理。" else null,
                taskJson = if (task.intent == null) source.taskJson else json.encodeToString(task.copy(complete = !remaining, revision = task.revision + 1))))
            dao.message(source.assistantMessageId)?.let { message -> dao.put(message.copy(text = "已按你的确认执行，结果见后面的记录卡。", meta = message.meta.copy(updatedAt = now(), version = message.meta.version + 1))) }
        }
    }

    suspend fun quotaStatus(day: LocalDate): QuotaStatus = withContext(Dispatchers.IO) {
        val revision = dao.quotaRevision(day.toString()) ?: return@withContext QuotaStatus(null, null, day, 0)
        val quota = json.decodeFromString<BusinessRecord>(revision.quotaJson) as Quota
        if (quota.meta.deletedAt != null) return@withContext QuotaStatus(null, null, day, 0)
        val range = quotaRange(quota.period, day)
        val categories = LedgerCategories.matching(QuotaRules.categories(quota))
        val details = QuotaRules.limits(quota).map { (category, limit) ->
            CategoryQuotaStatus(category, limit, dao.quotaSpent(range.start.toString(), day.toString(), false, LedgerCategories.matching(listOf(category))))
        }
        QuotaStatus(quota, range, day, dao.quotaSpent(range.start.toString(), day.toString(), categories.isEmpty(), categories.ifEmpty { listOf("") }), details)
    }

    suspend fun saveDraft(value: NoteDraft): Boolean = withContext(Dispatchers.IO) {
        gate.mutex.withLock {
            gate.checkWritable()
            db.writeTransaction {
                if (dao.state().epoch != value.epoch) return@writeTransaction false
                val old = dao.draft(value.id)
                if (old?.dismissed == true || (old != null && old.revision >= value.revision)) return@writeTransaction false
                dao.put(value)
                true
            }
        }
    }

    suspend fun dismissDraft(id: String, revision: Long) = withContext(Dispatchers.IO) { gate.mutex.withLock {
        gate.checkWritable()
        val draft = dao.draft(id)
        if (draft != null && draft.epoch == dao.state().epoch) dao.dismissDraft(id, revision)
    } }

    suspend fun discardDraft(value: NoteDraft, expectedEpoch: String) = withContext(Dispatchers.IO) { gate.mutex.withLock {
        gate.checkWritable()
        check(dao.state().epoch == expectedEpoch) { "数据刚刚恢复，请重新核对草稿" }
        val saved = dao.draft(value.id)
        if (saved?.epoch == value.epoch && saved.revision <= value.revision) dao.dismissDraft(value.id, value.revision)
    } }

    private fun checkVersion(record: BusinessRecord?, expected: Long) {
        if ((record?.meta?.version ?: 0) != expected) throw RecordConflict(listOf(record?.label ?: "记录已不存在"))
    }

    private fun activePlan(record: BusinessRecord?): Plan = (record as? Plan)?.also { require(it.meta.deletedAt == null) { "计划已删除" } } ?: error("找不到计划")

    private fun sameFields(a: BusinessRecord, b: BusinessRecord): Boolean {
        fun normalized(record: BusinessRecord): BusinessRecord {
            val value = when (record) { is Message -> record.copy(text = ""); is Memory -> record.copy(content = ""); is Quota -> QuotaRules.normalized(record); else -> record }
            return value.withMeta(value.meta.copy(epoch = "", version = 0, createdAt = 0, updatedAt = 0, source = "", createdZone = "", updatedZone = ""))
        }
        return normalized(a) == normalized(b)
    }

    private suspend fun snapshot(record: BusinessRecord, progressDay: String? = null, goalChanged: Boolean = false): RecordSnapshot = RecordSnapshot(record, progressDay,
        if (record is Plan && progressDay != null) dao.progress(record.meta.id, progressDay) else null,
        goalChanged, if (record is Plan && goalChanged) dao.lastPlanEvent(record.meta.id, today().toString())?.state ?: "active" else null)

    private fun RecordSnapshot.redacted(): RecordSnapshot = when (val r = record) {
        is Memory -> copy(record = r.copy(content = ""))
        is Message -> copy(record = r.copy(text = ""))
        else -> this
    }

    private suspend fun enqueuePlan(plan: Plan) {
        dao.removeReminders(plan.meta.id)
        for (task in nextPlanReminders(plan)) dao.put(task)
    }

    suspend fun nextPlanReminders(plan: Plan): List<ReminderTask> {
        if (plan.meta.deletedAt != null) return emptyList()
        val schedule = PlanSchedule(plan)
        var day = maxOf(today(), LocalDate.parse(plan.startDate))
        repeat(32) {
            if (schedule.lastDay()?.let { day > it } == true) return emptyList()
            if (dao.lastPlanEvent(plan.meta.id, day.toString())?.state in setOf("achieved", "ended")) return emptyList()
            val tasks = mutableListOf<ReminderTask>()
            for (source in schedule.sources(day)) {
                val at = schedule.timing(source)
                if (at.day != day || at.state != null || at.clock == null || dao.progress(plan.meta.id, source.toString())?.done == true) continue
                val due = LocalDateTime.of(day, LocalTime.parse(at.clock)).atZone(clock.zone).toInstant().toEpochMilli()
                if (due > now()) tasks += ReminderTask("${plan.meta.id}:$source:${plan.meta.version}", plan.meta.id, day.toString(), plan.meta.epoch, plan.meta.version, due, sourceDay = source.toString())
            }
            if (tasks.isNotEmpty()) return tasks
            day = day.plusDays(1)
        }
        return emptyList()
    }
}
