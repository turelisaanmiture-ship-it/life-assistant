package cn.afei.jiji.app

import cn.afei.jiji.feature.ledger.LedgerPeriod
import cn.afei.jiji.feature.ledger.LedgerUnit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.*
import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.SettingsStore
import cn.afei.jiji.domain.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.Json
import java.time.*
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class UndoRef(val batchId: String, val epoch: String, val eventId: String? = null)
data class UiNotice(val text: String, val undo: UndoRef? = null)
@Singleton class NoticeBus @Inject constructor() {
    private val _events = MutableSharedFlow<UiNotice>(extraBufferCapacity = 16)
    val events = _events.asSharedFlow()
    suspend fun show(text: String, undo: UndoRef? = null) { _events.emit(UiNotice(text, undo)) }
}
@Singleton class DateTicker @Inject constructor(private val clock: Clock) {
    private val _today = MutableStateFlow(LocalDate.now(clock))
    val today = _today.asStateFlow()
    fun refresh() { _today.value = LocalDate.now(clock) }
}

open class FeatureModel(protected val service: RecordService, protected val notices: NoticeBus) : ViewModel() {
    protected val dao get() = service.db.dao()
    private val _busy = MutableStateFlow<Set<String>>(emptySet())
    private val jobs = mutableMapOf<String, Job>()
    val busy = _busy.asStateFlow()
    val editor = MutableStateFlow<BusinessRecord?>(null)
    fun action(key: String, work: suspend () -> Unit) {
        if (key in _busy.value) return
        _busy.value += key
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try { work() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { notices.show(e.message ?: "保存没有成功，内容已保留，请重试") }
            finally { _busy.value -= key; jobs.remove(key) }
        }
        jobs[key] = job; job.start()
    }
    fun cancelAction(key: String) { jobs[key]?.cancel() }
    fun save(value: BusinessRecord) = action(value.meta.id) {
        val receipt = service.execute(MutationBatch(UUID.randomUUID().toString(), value.meta.epoch, listOf(Mutation.Put(value, value.meta.version))))
        editor.value = null
        if (receipt.events.isNotEmpty()) notices.show(if (value.meta.version == 0L) "已保存" else "已更新", UndoRef(receipt.batch.id, receipt.batch.epoch))
    }
    fun delete(value: BusinessRecord) = action(value.meta.id) {
        val receipt = service.execute(MutationBatch(UUID.randomUUID().toString(), value.meta.epoch, listOf(Mutation.Delete(value.kind, value.meta.id, value.meta.version))))
        editor.value = null
        notices.show("已移到回收站", UndoRef(receipt.batch.id, receipt.batch.epoch))
    }
    fun edit(value: BusinessRecord) { editor.value = value }
    fun closeEditor() { editor.value = null }
}

data class LedgerSummary(val period: LedgerPeriod, val filter: LedgerFilter = LedgerFilter(), val totals: LedgerTotals? = null)

data class LedgerFilter(val type: String = "", val query: String = "", val from: String = "", val until: String = "")
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class LedgerViewModel @Inject constructor(service: RecordService, notices: NoticeBus, private val ticker: DateTicker, private val clock: Clock) : FeatureModel(service, notices) {
    val balance = dao.observeBalance().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val moneyEvents = service.ledgerMoneyEvents
    val today = ticker.today
    val period = MutableStateFlow(LedgerPeriod(anchor = ticker.today.value))
    val month = period.map { YearMonth.from(it.anchor) }.stateIn(viewModelScope, SharingStarted.Eagerly, YearMonth.from(ticker.today.value))
    val filter = MutableStateFlow(LedgerFilter())
    private var followsToday = true
    init { viewModelScope.launch { ticker.today.collect { day ->
        if (followsToday) {
            val next = period.value.copy(anchor = day)
            if (next.start != period.value.start || next.end != period.value.end) filter.value = filter.value.copy(from = "", until = "")
            period.value = next
        }
    } } }
    private val selection = combine(period, filter) { p, f -> p to f }
    private fun bounds(p: LedgerPeriod, f: LedgerFilter): Pair<String, String> =
        maxOf(p.start.toString(), f.from.ifBlank { p.start.toString() }) to minOf(p.end.toString(), f.until.ifBlank { p.end.toString() })
    private fun query(f: LedgerFilter) = "%${f.query.replace("!", "!!").replace("%", "!%").replace("_", "!_")}%"
    val summary = selection.flatMapLatest { (p, f) ->
        val (start, end) = bounds(p, f)
        dao.observeFilteredTotals(start, end, f.type, query(f)).map { LedgerSummary(p, f, it) }.onStart { emit(LedgerSummary(p, f)) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LedgerSummary(period.value))
    /** Spending by category for the period on screen, largest first, for the little bar chart under the summary. */
    val categories = period.flatMapLatest { p -> dao.observeExpenseByCategory(p.start.toString(), p.end.toString()).map { p to it } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), period.value to emptyList())
    val rows = selection.flatMapLatest { (p, f) ->
        val (start, end) = bounds(p, f)
        Pager(PagingConfig(pageSize = 50, initialLoadSize = 50, prefetchDistance = 10, maxSize = 250, enablePlaceholders = false)) { dao.ledgerPages(start, end, f.type, query(f)) }.flow
    }.cachedIn(viewModelScope)
    val quotaDate = combine(period, ticker.today) { p, day -> if (p.start > day) null else minOf(p.end, day) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ticker.today.value)
    val quota = combine(period, ticker.today, service.db.invalidationTracker.createFlow("transactions", "quota_revisions")) { p, day, _ -> if (p.start > day) null else minOf(p.end, day) }
        .mapLatest { cutoff -> cutoff?.let { service.quotaStatus(it) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val currentQuota = dao.observeQuota().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    fun shiftPeriod(offset: Long) = action("period") {
        val next = period.value.shift(offset)
        followsToday = false; filter.value = LedgerFilter(); period.value = next
    }
    fun choosePeriod(unit: LedgerUnit) {
        followsToday = true; filter.value = LedgerFilter(); period.value = LedgerPeriod(unit, ticker.today.value)
    }
    fun shiftMonth(offset: Long) = shiftPeriod(offset)
    fun thisMonth() = choosePeriod(LedgerUnit.MONTH)
    fun search(value: LedgerFilter, completed: () -> Unit = {}) {
        action("filter") {
            val p = period.value
            p.validateRange(value.from, value.until)
            require(value.query.length <= 200) { "搜索词最多200字" }
            require(value.type in setOf("", "EXPENSE", "INCOME", "REFUND", "TRANSFER"))
            filter.value = value
            completed()
        }
    }
    fun newEntry() = action("new") {
        editor.value = LedgerEntry(newMeta(service.epoch(), now = clock.millis()), LedgerType.EXPENSE, 0, "伙食", "", LocalDate.now(clock).toString(), zoneId = clock.zone.id)
    }
    fun configureQuota() = action("quota") {
        editor.value = dao.quota()?.let { it.copy(meta = it.meta.copy(deletedAt = null)) } ?: Quota(newMeta(service.epoch(), id = "quota", now = clock.millis()), "day", 2500, "[\"伙食\",\"饮水\"]", false)
    }
    fun configureBalance() = action("balance") {
        val current = dao.currentBalance()
        val saved = dao.balanceAccount()
        editor.value = (saved ?: BalanceAccount(newMeta(service.epoch(), id = "balance", now = clock.millis()), 0, 0))
            .copy(calibratedCents = current?.cents ?: 0, meta = saved?.meta?.copy(deletedAt = null) ?: newMeta(service.epoch(), id = "balance", now = clock.millis()))
    }
}

data class WeekState(val monday: LocalDate, val selected: LocalDate?)
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PlansViewModel @Inject constructor(service: RecordService, notices: NoticeBus, private val settings: SettingsStore, private val clock: Clock, ticker: DateTicker) : FeatureModel(service, notices) {
    val today = ticker.today
    val notesMode = MutableStateFlow(false)
    val week = settings.flow.map { s ->
        val start = s.browsedWeek?.let(LocalDate::parse) ?: monday(ticker.today.value)
        WeekState(start, s.weekSelections[start.toString()]?.let(LocalDate::parse))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), WeekState(monday(ticker.today.value), null))
    val plans = dao.observePlans().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val rows = week.flatMapLatest { w ->
        val day = w.selected ?: return@flatMapLatest flowOf(emptyList<PlanDay>())
        combine(dao.observePlans(), service.db.invalidationTracker.createFlow("plan_progress"), dao.observePlanEvents(day.toString())) { plans, _, events ->
            val days = (listOf(day) + plans.flatMap { PlanSchedule(it).sources(day) }).map { it.toString() }.distinct()
            sortedPlans(plans, dao.progressForDays(days), events, day)
        }.flowOn(Dispatchers.IO)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val pastQuery = MutableStateFlow("")
    val past = combine(plans, pastQuery, ticker.today) { plans, q, today ->
        withContext(Dispatchers.IO) {
            val progress = dao.allProgress()
            val events = dao.allPlanEvents()
            plans.filter { PlanSchedule(it).lastDay()?.let { end -> end < today } == true || events.any { e -> e.planId == it.meta.id && e.state in setOf("achieved", "ended") } }
                .filter { it.title.contains(q, true) || it.startDate.contains(q) || it.endDate.orEmpty().contains(q) }
                .sortedWith(compareByDescending<Plan> { planNeedsAttention(it, progress, events, today) }.thenByDescending { it.endDate })
                .map { plan ->
                    val event = events.filter { it.planId == plan.meta.id }.maxWithOrNull(compareBy({ it.order }, { it.at }))
                    val state = when { event?.state == "achieved" -> "已达成"; event?.state == "ended" -> "已结束"; planNeedsAttention(plan, progress, events, today) -> "待处理"; plan.kind == PlanKind.DAILY -> "已自然结束"; else -> "已完成" }
                    plan to state
                }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    init { action("initialize") {
        if (!settings.read().planInitialized) settings.update { s ->
            val day = LocalDate.now(clock); val start = monday(day)
            s.copy(planInitialized = true, browsedWeek = start.toString(), weekSelections = s.weekSelections + (start.toString() to day.toString()))
        }
    } }
    fun shiftWeek(offset: Long) = action("week") {
        val start = week.value.monday.plusWeeks(offset)
        settings.update { it.copy(browsedWeek = start.toString()) }
    }
    fun select(day: LocalDate) = action("select-day") {
        settings.update { it.copy(browsedWeek = monday(day).toString(), weekSelections = it.weekSelections + (monday(day).toString() to day.toString())) }
    }
    fun newPlan() = action("new") {
        val day = week.value.selected ?: LocalDate.now(clock)
        editor.value = Plan(newMeta(service.epoch(), now = clock.millis()), "", PlanKind.DAY, day.toString(), day.toString())
    }
    fun complete(value: PlanDay) = action(value.plan.meta.id) {
        val p = value.plan
        val receipt = service.execute(MutationBatch(UUID.randomUUID().toString(), p.meta.epoch, listOf(Mutation.Progress(p.meta.id, value.sourceDay.toString(), !value.done, p.meta.version))))
        if (receipt.events.isNotEmpty()) notices.show(if (value.done) "已取消完成：${p.title}" else "已完成${p.title}", UndoRef(receipt.batch.id, receipt.batch.epoch))
    }
    fun goal(plan: Plan, state: String) = action(plan.meta.id) {
        val receipt = service.execute(MutationBatch(UUID.randomUUID().toString(), plan.meta.epoch, listOf(Mutation.Goal(plan.meta.id, state, plan.meta.version))))
        if (receipt.events.isNotEmpty()) notices.show(when (state) { "achieved" -> "目标已达成，真棒！"; "active" -> "已撤回目标状态，原截止日期保持不变"; else -> "计划已结束" }, UndoRef(receipt.batch.id, receipt.batch.epoch))
    }
    fun step(value: PlanDay, stepId: String, done: Boolean) = action(value.plan.meta.id) {
        val plan = value.plan
        val receipt = service.execute(MutationBatch(UUID.randomUUID().toString(), plan.meta.epoch, listOf(Mutation.StepProgress(plan.meta.id, value.sourceDay.toString(), stepId, done, plan.meta.version))))
        if (receipt.events.isNotEmpty()) notices.show(if (done) "动作已打卡" else "已取消这个动作的打卡", UndoRef(receipt.batch.id, receipt.batch.epoch))
    }
    fun adjust(plan: Plan, change: Mutation.Schedule, done: () -> Unit) = action(plan.meta.id) {
        val receipt = service.execute(MutationBatch(UUID.randomUUID().toString(), plan.meta.epoch, listOf(change)))
        notices.show(if (receipt.events.isEmpty()) "安排已经是这个状态" else change.description(), UndoRef(receipt.batch.id, receipt.batch.epoch))
        done()
    }
}

data class NoteEditing(val initial: Note?, val draft: NoteDraft, val sourceLeft: Float = 0f, val sourceTop: Float = 0f, val sourceWidth: Float = 0f, val sourceHeight: Float = 0f)
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class NotesViewModel @Inject constructor(service: RecordService, notices: NoticeBus, private val clock: Clock) : FeatureModel(service, notices) {
    val query = MutableStateFlow("")
    val notes = query.flatMapLatest { Pager(PagingConfig(pageSize = 50, initialLoadSize = 50, prefetchDistance = 10, maxSize = 250, enablePlaceholders = false)) { dao.notePages("%$it%") }.flow }.cachedIn(viewModelScope)
    val editing = MutableStateFlow<NoteEditing?>(null)
    val sourceAvailable = editing.map { it?.initial?.meta?.id }.distinctUntilChanged().flatMapLatest { id ->
        if (id == null) flowOf(false) else dao.observeNote(id).map { it != null && it.meta.deletedAt == null }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val closing = MutableStateFlow(false)
    val conflict = MutableStateFlow(false)
    val currentVersion = MutableStateFlow<Note?>(null)
    init { viewModelScope.launch { editing.map { it?.draft }.distinctUntilChanged().debounce(300).collect { draft ->
        if (draft != null && !closing.value) runCatching { service.saveDraft(draft) }.onFailure { notices.show("草稿未能保存，请先保留当前输入") }
    } } }
    fun open(note: Note?, left: Float = 0f, top: Float = 0f, width: Float = 0f, height: Float = 0f) = action("open-note") {
        val draft = if (note == null) dao.latestNewDraft() else dao.latestDraft(note.meta.id)
        val epoch = service.epoch()
        val chosen = draft ?: NoteDraft(UUID.randomUUID().toString(), note?.meta?.id, note?.meta?.version ?: 0, epoch, note?.title ?: "", note?.body ?: "", note?.titleAuto ?: true, note?.color ?: if (UUID.randomUUID().hashCode() % 2 == 0) 0xFFF2EDDC else 0xFFEAF0E2, 1, clock.millis())
        editing.value = NoteEditing(note, chosen, left, top, width, height)
        conflict.value = chosen.epoch != epoch || (note != null && chosen.baseVersion != note.meta.version)
        closing.value = false
    }
    fun update(title: String? = null, body: String? = null) {
        val current = editing.value ?: return
        if (closing.value) return
        val d = current.draft
        if ((body?.length ?: 0) > 2000 || (title?.length ?: 0) > 50) viewModelScope.launch { notices.show("字条正文最多2000字，标题最多50字；超出部分未写入") }
        editing.value = current.copy(draft = d.copy(title = title?.take(50) ?: d.title, body = body?.take(2000) ?: d.body, titleAuto = if (title != null) title.isBlank() else d.titleAuto, revision = d.revision + 1, updatedAt = clock.millis()))
    }
    fun persistDraft() = action("persist-draft") { editing.value?.draft?.let { service.saveDraft(it) } }
    fun sourceBounds(id: String, left: Float, top: Float, width: Float, height: Float) {
        val old = editing.value ?: return
        if (old.initial?.meta?.id == id && (old.sourceLeft != left || old.sourceTop != top || old.sourceWidth != width || old.sourceHeight != height))
            editing.value = old.copy(sourceLeft = left, sourceTop = top, sourceWidth = width, sourceHeight = height)
    }
    fun close(saveAsNew: Boolean = false, keepOriginal: Boolean = false) = action("save-note") {
        val frame = editing.value ?: return@action
        val originalDraft = frame.draft
        val d = if (saveAsNew) originalDraft.copy(id = UUID.randomUUID().toString(), recordId = null, baseVersion = 0, epoch = service.epoch()) else originalDraft
        if (keepOriginal) { service.discardDraft(d, service.epoch()); closing.value = true; return@action }
        if (d.epoch != service.epoch()) { conflict.value = true; error("数据已恢复，当前输入仍保留；请核对后另存新字条") }
        check(service.saveDraft(d) || dao.draft(d.id)?.let { it.epoch == d.epoch && !it.dismissed && it.revision == d.revision } == true) { "草稿保存失败，请保留输入并重试" }
        val body = d.body.trim()
        if (body.isEmpty()) {
            require(frame.initial == null && d.title.isBlank()) { "正文为空：可继续编辑，或选择保留原文并收起" }
            service.dismissDraft(d.id, d.revision); closing.value = true; return@action
        }
        val title = if (d.titleAuto || d.title.isBlank()) body.lineSequence().first { it.isNotBlank() }.take(50) else d.title.trim()
        val metadata = if (saveAsNew || frame.initial == null) newMeta(d.epoch, id = UUID.nameUUIDFromBytes(("note:" + d.id).toByteArray()).toString(), now = d.updatedAt) else frame.initial.meta.copy(epoch = d.epoch, version = d.baseVersion)
        val note = Note(metadata, title, body, d.titleAuto || d.title.isBlank(), d.color)
        try {
            val completed = listOf(d, originalDraft).distinctBy { it.id }.map { DraftCompletion(it.id, it.revision, it.epoch) }
            service.execute(MutationBatch("note:${d.id}:${d.revision}", metadata.epoch, listOf(Mutation.Put(note, metadata.version)), completedDrafts = completed))
            closing.value = true
            conflict.value = false
            notices.show("字条已保存")
        } catch (e: RecordConflict) { conflict.value = true; throw e }
    }
    fun discard() = action("discard-note") { editing.value?.let { service.discardDraft(it.draft, service.epoch()) }; closing.value = true }
    fun showCurrent() = action("current-note") { currentVersion.value = editing.value?.initial?.meta?.id?.let { dao.note(it) }?.takeIf { it.meta.deletedAt == null }; if (currentVersion.value == null) notices.show("原字条已移除，当前输入仍可另存") }
    fun deleteNote() = action("delete-note") {
        val frame = editing.value ?: return@action
        val note = frame.initial ?: return@action discard()
        val receipt = service.execute(MutationBatch(UUID.randomUUID().toString(), note.meta.epoch, listOf(Mutation.Delete("note", note.meta.id, note.meta.version))))
        service.dismissDraft(frame.draft.id, frame.draft.revision)
        closing.value = true
        notices.show("字条已移到回收站", UndoRef(receipt.batch.id, receipt.batch.epoch))
    }
    fun closed() { editing.value = null; closing.value = false }
}

data class HealthSeries(val metric: String, val records: List<Measurement>)
data class HealthOverview(val firstWeight: Measurement? = null, val latestWeight: Measurement? = null, val firstFat: Measurement? = null, val latestFat: Measurement? = null)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HealthViewModel @Inject constructor(service: RecordService, notices: NoticeBus, private val ticker: DateTicker, private val clock: Clock) : FeatureModel(service, notices) {
    val metric = MutableStateFlow("weight")
    val range = MutableStateFlow(30)
    val selectedId = MutableStateFlow<String?>(null)
    val profile = dao.observeProfile().map { it?.takeIf { p -> p.meta.deletedAt == null } }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val overview = combine(dao.observeFirstWeight(), dao.observeLatestWeight(), dao.observeFirstFat(), dao.observeLatestFat()) { fw, lw, ff, lf -> HealthOverview(fw, lw, ff, lf) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HealthOverview())
    val recent = dao.observeRecentMeasurements().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val today = ticker.today
    val series = combine(range, ticker.today) { days, day -> days to day }.flatMapLatest { (days, day) ->
        dao.observeMeasurements(if (days == 0) "0001-01-01" else day.minusDays((days - 1).toLong()).toString(), day.toString() + "T23:59:59.999999999")
    }.combine(metric) { records, metric -> HealthSeries(metric, records.filter { if (metric == "weight") it.weightGrams != null else it.fatBasisPoints != null }
        .sortedBy { LocalDateTime.parse(it.measuredAt).atZone(ZoneId.of(it.zoneId)).toInstant() }) }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HealthSeries("weight", emptyList()))
    val history = Pager(PagingConfig(pageSize = 50, initialLoadSize = 50, prefetchDistance = 10, maxSize = 250, enablePlaceholders = false)) { dao.measurementPages() }.flow.cachedIn(viewModelScope)
    fun newMeasurement() = action("new") { editor.value = Measurement(newMeta(service.epoch(), now = clock.millis()), LocalDateTime.now(clock).withSecond(0).withNano(0).toString(), clock.zone.id) }
    fun configureProfile() = action("profile") { editor.value = dao.profile()?.let { it.copy(meta = it.meta.copy(deletedAt = null)) } ?: Profile(newMeta(service.epoch(), id = "profile", now = clock.millis()), null, null) }
    fun select(index: Int, expectedMetric: String) { if (metric.value == expectedMetric && series.value.metric == expectedMetric) series.value.records.getOrNull(index)?.let { selectedId.value = it.meta.id } }
}

@HiltViewModel
class ShellViewModel @Inject constructor(val settingsStore: SettingsStore, val notices: NoticeBus, private val records: RecordService) : ViewModel() {
    suspend fun record(kind: String, id: String): BusinessRecord? = withContext(Dispatchers.IO) { records.db.dao().getRecord(kind, id) }
    val settings = settingsStore.flow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), cn.afei.jiji.data.settings.AppSettings())
    fun undo(ref: UndoRef) { viewModelScope.launch { runCatching { records.undo(ref.batchId, ref.eventId, expectedEpoch = ref.epoch) }.onSuccess { notices.show("已撤销") }.onFailure { notices.show(it.message ?: "撤销没有成功") } } }
}
