package cn.afei.jiji.app

import android.content.Context
import android.net.Uri
import java.io.File
import cn.afei.jiji.platform.ChatMedia

import androidx.lifecycle.viewModelScope
import androidx.paging.*
import cn.afei.jiji.ai.*
import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.SettingsStore
import cn.afei.jiji.data.settings.AppSettings
import cn.afei.jiji.domain.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.Json
import java.util.UUID
import javax.inject.Inject

data class VoiceTarget(val epoch: String, val generation: Long, val draft: String, val imageIds: List<String>)

data class ChatCards(val epoch: String = "", val turns: Map<String, AiTurn> = emptyMap(), val events: Map<String, List<ChangeEvent>> = emptyMap(),
    val current: Map<Pair<String, String>, BusinessRecord> = emptyMap(), val frozen: Map<String, List<Mutation>> = emptyMap(), val sources: Map<String, List<ReadSource>> = emptyMap(), val guidance: Map<String, GuidanceSession> = emptyMap(),
    val taskBatches: Map<String, List<String>> = emptyMap())
data class PendingItem(val turn: AiTurn, val text: String, val committed: Boolean, val previews: List<String>, val confirmationCurrent: Boolean)
data class TodayHighlights(val bill: LedgerEntry?, val next: PlanDay?, val openToday: Int, val note: Note?) {
    val empty: Boolean get() = bill == null && next == null && note == null
}
data class SourceInspection(val title: String, val explanation: String, val records: List<BusinessRecord>)

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class ChatViewModel @Inject constructor(service: RecordService, notices: NoticeBus, val engine: StewardEngine,
    private val settings: SettingsStore, val json: Json, private val clock: java.time.Clock) : FeatureModel(service, notices) {
    /** The steward page's highlights: your own latest bill, the next thing on today's schedule and your newest sticky note. Nothing here is made up. */
    val highlights = combine(dao.observeLatestLedger(), dao.observePlans(), dao.observeLatestNote(),
        service.db.invalidationTracker.createFlow("plan_progress", "plan_events")) { bill, plans, note, _ -> Triple(bill, plans, note) }
        .mapLatest { (bill, plans, note) -> withContext(Dispatchers.IO) {
            val today = java.time.LocalDate.now(clock)
            val days = (listOf(today) + plans.flatMap { PlanSchedule(it).sources(today) }).map { it.toString() }.distinct()
            val open = sortedPlans(plans, dao.progressForDays(days), dao.allPlanEvents(), today).filter { !it.done }
            val now = java.time.LocalTime.now(clock).toString().take(5)
            val next = open.firstOrNull { it.displayClock != null && it.displayClock >= now } ?: open.firstOrNull { it.displayClock == null }
            TodayHighlights(bill, next, open.size, note)
        } }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val controls: StateFlow<AppSettings?> = settings.flow.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    fun toggleFullAccess() = action("chat-full-access") {
        settings.update { it.copy(fullAccess = !it.fullAccess) }
    }
    fun toggleSmart() = action("chat-smart") {
        settings.update { it.copy(contextMode = if (it.contextMode == "balanced") "economy" else "balanced") }
    }
    private val refreshFromNewest = MutableStateFlow(false)
    val scrollToTurn = MutableStateFlow<String?>(null)
    val messages = Pager(PagingConfig(pageSize = 50, initialLoadSize = 50, prefetchDistance = 10, maxSize = 250, enablePlaceholders = false)) {
        val source = dao.messagePages()
        object : PagingSource<Int, Message>() {
            init {
                source.registerInvalidatedCallback { invalidate() }
                registerInvalidatedCallback { source.invalidate() }
            }
            override suspend fun load(params: LoadParams<Int>) = source.load(params)
            override fun getRefreshKey(state: PagingState<Int, Message>): Int? = if (refreshFromNewest.value) 0 else source.getRefreshKey(state)
        }
    }.flow.cachedIn(viewModelScope)
    val visibleTurns = MutableStateFlow<List<String>>(emptyList())
    val draft = MutableStateFlow("")
    val draftImages = MutableStateFlow<List<ChatImage>>(emptyList())
    fun imagesFor(messageId: String) = dao.observeMessageImages(messageId)
    fun removeImage(id: String) { draftImages.value = draftImages.value.filterNot { it.id == id } }
    fun mediaNotice(text: String) { viewModelScope.launch { notices.show(text) } }
    val voiceReview = MutableStateFlow<String?>(null)
    val voiceData = dao.observeState().filterNotNull().stateIn(viewModelScope, SharingStarted.Eagerly, null)
    fun voiceTarget(): VoiceTarget? = voiceData.value?.let { VoiceTarget(it.epoch, it.generation, draft.value, draftImages.value.map { image -> image.id }) }
    fun sendSpeech(text: String, send: Boolean, target: VoiceTarget?) = action("chat-send") {
        val state = withContext(Dispatchers.IO) { dao.state() }
        check(target != null && state.epoch == target.epoch && state.generation == target.generation) { "对话已变化，这段语音没有发送，请重新说一次" }
        val unchanged = draft.value == target.draft && draftImages.value.map { it.id } == target.imageIds
        val merged = runCatching { ChatInput.appendSpeech(draft.value, text) }.getOrElse {
            voiceReview.value = text; notices.show("草稿较长，识别文字已单独保留，可以复制后分段发送"); return@action
        }
        changeDraft(merged)
        if (send && unchanged) submitDraft(ConversationBoundary(target.epoch, target.generation)) else notices.show(if (send) "输入内容已变化，语音文字已保留，请核对后发送" else "已达到60秒，文字已放入输入框，请核对后发送")
    }
    fun appendSpeech(text: String?) = action("speech-result") { changeDraft(ChatInput.appendSpeech(draft.value, text)) }
    fun attachImages(context: Context, uris: List<Uri>, capturedFile: File? = null) = action("chat-images") {
        try {
            val selected = uris.distinct()
            require(draftImages.value.size + selected.size <= 3) { "一次最多发送3张图片，可以先移除不需要的图片" }
            val state = withContext(Dispatchers.IO) { dao.state() }
            val imported = selected.map { ChatMedia.importImage(context, it) }
            val current = withContext(Dispatchers.IO) { dao.state() }
            check(current.epoch == state.epoch && current.generation == state.generation) { "对话已更新，请重新选择图片" }
            draftImages.value = (draftImages.value + imported).distinctBy { it.base64 }
        } finally { capturedFile?.delete() }
    }
    fun clearConversation() = action("chat-clear") {
        engine.clearConversation()
        draftImages.value = emptyList(); voiceReview.value = null; changeDraft("")
        inspection.value = null; visibleTurns.value = emptyList(); scrollToTurn.value = null; refreshFromNewest.value = true
        settings.update { it.copy(chatDraft = "") }
        notices.show("对话已清理，记忆和已有记录都保留")
    }
    private val dataEpoch = dao.observeState().filterNotNull().map { it.epoch }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val draftChanges = MutableSharedFlow<Pair<String?, String>>(extraBufferCapacity = 1, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
    val live = engine.live
    val inspection = MutableStateFlow<SourceInspection?>(null)
    val pendingCount = dao.pendingCount().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val pending = combine(dao.pendingTurns(), service.db.invalidationTracker.createFlow("app_meta")) { turns, _ -> turns }.mapLatest { turns -> withContext(Dispatchers.IO) {
        val state = dao.state()
        turns.filter { it.epoch == state.epoch && !(it.state == "confirming" && turns.any { child -> child.confirmationOf == it.id }) }.map { turn ->
            val changes = turn.frozenActions?.let { json.decodeFromString<List<Mutation>>(it) }.orEmpty()
            var current = turn.generation == state.generation && changes.isNotEmpty()
            val previews = changes.map { change ->
                if (change is Mutation.Revert) {
                    val events = dao.batchEvents(change.batchId).filter { !it.undone && (change.eventId == null || it.id == change.eventId) }
                    if (events.isEmpty()) current = false
                    for (event in events) if (dao.getRecord(event.targetType, event.targetId)?.meta?.version != event.afterVersion) current = false
                    events.joinToString("\n") { "撤销${it.action}：${it.summary}" }
                } else {
                    val record = dao.getRecord(change.target.first, change.target.second)
                    if ((record?.meta?.version ?: 0) != change.expectedVersion) current = false
                    mutationText(change, record)
                }
            }
            PendingItem(turn, dao.message(turn.userMessageId)?.text.orEmpty(), (dao.batch(turn.batchId ?: "auto:${turn.id}") ?: dao.confirmedBatch(turn.confirmationOf ?: turn.id)) != null || dao.taskBatches(listOf(turn.id)).isNotEmpty(), previews, current)
        }
    } }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val latest = dao.observeLatestTurn().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val latestReply = combine(latest, live) { turn, active ->
        (active?.messageId?.takeIf { it.isNotBlank() } ?: turn?.assistantMessageId) to (active != null)
    }.distinctUntilChanged().flatMapLatest { (id, _) -> if (id == null) flowOf(null) else dao.observeMessage(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val cards = combine(visibleTurns, service.db.invalidationTracker.createFlow("app_meta", "ai_turns", "change_batches", "change_log", "transactions", "plans", "notes", "measurements", "memories", "quota", "profile", "guidance_sessions")) { ids, _ -> ids }
        .mapLatest { ids -> withContext(Dispatchers.IO) {
            val turns = if (ids.isEmpty()) emptyList() else dao.turns(ids)
            val frozen = turns.mapNotNull { t -> t.frozenActions?.let { raw -> t.id to runCatching { json.decodeFromString<List<Mutation>>(raw) }.getOrDefault(emptyList()) } }.toMap()
            val sources = turns.associate { t -> t.id to runCatching { json.decodeFromString<List<ReadSource>>(t.readRefsJson) }.getOrDefault(emptyList()) }
            val tasks = if (ids.isEmpty()) emptyList() else dao.taskBatches(ids)
            val batchIds = (tasks.map { it.id } + turns.flatMap { listOfNotNull(it.batchId, "auto:${it.id}", "confirm:${it.id}") } + frozen.values.flatten().filterIsInstance<Mutation.Revert>().map { it.batchId }).distinct()
            val events = if (batchIds.isEmpty()) emptyList() else dao.eventsForBatches(batchIds)
            val targets = (events.map { it.targetType to it.targetId } + frozen.values.flatten().map { it.target } + sources.values.flatten().mapNotNull { source -> source.id?.let { source.module to it } }).distinct().groupBy({ it.first }, { it.second })
            val current = mutableListOf<BusinessRecord>()
            for ((type, values) in targets) current += when (type) {
                "ledger" -> dao.ledgerByIds(values); "plan" -> dao.plansByIds(values); "note" -> dao.notesByIds(values)
                "measurement" -> dao.measurementsByIds(values); "memory" -> dao.memoriesByIds(values)
                "profile" -> dao.profilesByIds(values); "quota" -> dao.quotaByIds(values); else -> emptyList()
            }
            val guidanceIds = turns.mapNotNull { it.guidanceId }.distinct()
            val guidance = if (guidanceIds.isEmpty()) emptyMap() else dao.guidances(guidanceIds).associateBy { it.id }
            ChatCards(dao.state().epoch, turns.associateBy { it.id }, events.groupBy { it.batchId }, current.associateBy { it.kind to it.meta.id }, frozen, sources, guidance,
                tasks.filter { it.turnId != null }.groupBy { it.turnId!! }.mapValues { entry -> entry.value.map { it.id } })
        } }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ChatCards())
    init {
        viewModelScope.launch { draft.value = settings.read().chatDraft }
        viewModelScope.launch { draftChanges.debounce(300).collectLatest { (epoch, text) -> if (epoch != null) runCatching { settings.update(expectedEpoch = epoch) { it.copy(chatDraft = text) } } } }
    }
    fun changeDraft(text: String) { draft.value = text.take(5000); draftChanges.tryEmit(dataEpoch.value to draft.value) }
    fun persistDraft() { val epoch = dataEpoch.value ?: return; val text = draft.value; action("chat-draft") { settings.update(expectedEpoch = epoch) { it.copy(chatDraft = text) } } }
    fun send() = action("chat-send") { submitDraft() }
    private suspend fun submitDraft(expectedBoundary: ConversationBoundary? = null) {
        val text = draft.value; val images = draftImages.value
        refreshFromNewest.value = true
        try { scrollToTurn.value = engine.send(text, images, expectedBoundary) }
        catch (error: Exception) { refreshFromNewest.value = false; throw error }
        if (draft.value == text) changeDraft("")
        if (draftImages.value == images) draftImages.value = emptyList()
    }
    fun acknowledgeScroll(turnId: String) {
        if (scrollToTurn.value == turnId) { scrollToTurn.value = null; refreshFromNewest.value = false }
    }
    fun retry(id: String) = action("chat-retry") { engine.retry(id) }
    fun continuePending(id: String) = action("chat-retry") { engine.retry(id, recheck = true) }
    fun queueDraft() = action("chat-send") {
        val text = draft.value; val images = draftImages.value
        refreshFromNewest.value = true
        try { scrollToTurn.value = engine.queue(text, images) } catch (e: Exception) { refreshFromNewest.value = false; throw e }
        if (draft.value == text) changeDraft("")
        if (draftImages.value == images) draftImages.value = emptyList()
    }
    fun inspectSource(source: ReadSource) = action("source-open") {
        inspection.value = withContext(Dispatchers.IO) {
            if (source.id == null && source.module == "ledger") {
                val rows = dao.queryLedger(source.from ?: error("来源日期不完整"), source.until ?: error("来源日期不完整"), source.category.orEmpty(), "%${source.text.orEmpty()}%", 100)
                SourceInspection("统计来源", "${source.from} 至 ${source.until} · 当时共 ${source.count ?: rows.size} 笔。这里为当前明细，最多显示100笔，后续修改会影响当前合计。", rows)
            } else {
                val current = source.id?.let { dao.getRecord(source.module, it) }
                val rows = mutableListOf<BusinessRecord>()
                if (current != null && current.meta.deletedAt == null) rows += current
                if (current is Memory && current.valid && current.meta.deletedAt == null) for (e in dao.evidence(current.meta.id).filter { it.sourceType != "manual" }) dao.getRecord(e.sourceType, e.sourceId)?.takeIf { it.meta.deletedAt == null && it.meta.version == e.sourceVersion }?.let(rows::add)
                SourceInspection("回答参考来源", when { current == null || current.meta.deletedAt != null -> "原记录已删除，旧回答不代表当前数据。"; current.meta.version != source.version -> "记录后来有变化。回答引用版本 ${source.version}，以下为当前版本 ${current.meta.version}。"; current is Memory -> "这是本轮参考的个人印象及有效原依据；可以在‘它记得的我’纠正或设置有效期。"; else -> "这是本轮查询过的原始记录。" }, rows)
            }
        }
    }
    fun confirm(id: String) = action("chat-confirm") { engine.confirm(id) }
    fun cancel(id: String) = action("chat-confirm") { engine.cancelPending(id) }
    fun undo(batchId: String, epoch: String, eventId: String? = null) = action("undo:${eventId ?: batchId}") {
        val receipt = service.undo(batchId, eventId, expectedEpoch = epoch)
        notices.show(if (receipt.events.isEmpty()) "这项已经撤销" else "已撤销${receipt.events.size}项")
    }
    fun deleteMessage(message: Message) = action("message:${message.meta.id}") {
        val receipt = service.execute(MutationBatch(UUID.randomUUID().toString(), message.meta.epoch, listOf(Mutation.Delete("message", message.meta.id, message.meta.version))))
        notices.show("聊天已移到回收站；相关印象已失效", UndoRef(receipt.batch.id, receipt.batch.epoch))
    }
}
