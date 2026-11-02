package cn.afei.jiji.app

import androidx.lifecycle.viewModelScope
import androidx.paging.*
import cn.afei.jiji.ai.*
import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.SettingsStore
import cn.afei.jiji.domain.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.Json
import java.util.UUID
import javax.inject.Inject

data class ChatCards(val epoch: String = "", val turns: Map<String, AiTurn> = emptyMap(), val events: Map<String, List<ChangeEvent>> = emptyMap(),
    val current: Map<Pair<String, String>, BusinessRecord> = emptyMap(), val frozen: Map<String, List<Mutation>> = emptyMap())

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class ChatViewModel @Inject constructor(service: RecordService, notices: NoticeBus, val engine: StewardEngine,
    private val settings: SettingsStore, val json: Json) : FeatureModel(service, notices) {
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
    private val dataEpoch = dao.observeState().filterNotNull().map { it.epoch }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val draftChanges = MutableSharedFlow<Pair<String?, String>>(extraBufferCapacity = 1, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
    val live = engine.live
    val latest = dao.observeLatestTurn().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val latestReply = combine(latest, live) { turn, active ->
        (active?.messageId?.takeIf { it.isNotBlank() } ?: turn?.assistantMessageId) to (active != null)
    }.distinctUntilChanged().flatMapLatest { (id, _) -> if (id == null) flowOf(null) else dao.observeMessage(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val cards = combine(visibleTurns, service.db.invalidationTracker.createFlow("app_meta", "ai_turns", "change_log", "transactions", "plans", "notes", "measurements", "memories", "quota", "profile")) { ids, _ -> ids }
        .mapLatest { ids -> withContext(Dispatchers.IO) {
            val turns = if (ids.isEmpty()) emptyList() else dao.turns(ids)
            val frozen = turns.mapNotNull { t -> t.frozenActions?.let { raw -> t.id to runCatching { json.decodeFromString<List<Mutation>>(raw) }.getOrDefault(emptyList()) } }.toMap()
            val batchIds = (turns.flatMap { listOfNotNull(it.batchId, "auto:${it.id}", "confirm:${it.id}") } + frozen.values.flatten().filterIsInstance<Mutation.Revert>().map { it.batchId }).distinct()
            val events = if (batchIds.isEmpty()) emptyList() else dao.eventsForBatches(batchIds)
            val targets = (events.map { it.targetType to it.targetId } + frozen.values.flatten().map { it.target }).distinct().groupBy({ it.first }, { it.second })
            val current = mutableListOf<BusinessRecord>()
            for ((type, values) in targets) current += when (type) {
                "ledger" -> dao.ledgerByIds(values); "plan" -> dao.plansByIds(values); "note" -> dao.notesByIds(values)
                "measurement" -> dao.measurementsByIds(values); "memory" -> dao.memoriesByIds(values)
                "profile" -> dao.profilesByIds(values); "quota" -> dao.quotaByIds(values); else -> emptyList()
            }
            ChatCards(dao.state().epoch, turns.associateBy { it.id }, events.groupBy { it.batchId }, current.associateBy { it.kind to it.meta.id }, frozen)
        } }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ChatCards())
    init {
        viewModelScope.launch { draft.value = settings.read().chatDraft }
        viewModelScope.launch { draftChanges.debounce(300).collectLatest { (epoch, text) -> if (epoch != null) runCatching { settings.update(expectedEpoch = epoch) { it.copy(chatDraft = text) } } } }
    }
    fun changeDraft(text: String) { draft.value = text.take(5000); draftChanges.tryEmit(dataEpoch.value to draft.value) }
    fun persistDraft() { val epoch = dataEpoch.value ?: return; val text = draft.value; action("chat-draft") { settings.update(expectedEpoch = epoch) { it.copy(chatDraft = text) } } }
    fun send() = action("chat-send") {
        val text = draft.value
        refreshFromNewest.value = true
        try { scrollToTurn.value = engine.send(text) }
        catch (error: Exception) { refreshFromNewest.value = false; throw error }
        if (draft.value == text) changeDraft("")
    }
    fun acknowledgeScroll(turnId: String) {
        if (scrollToTurn.value == turnId) { scrollToTurn.value = null; refreshFromNewest.value = false }
    }
    fun retry(id: String) = action("chat-retry") { engine.retry(id) }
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
