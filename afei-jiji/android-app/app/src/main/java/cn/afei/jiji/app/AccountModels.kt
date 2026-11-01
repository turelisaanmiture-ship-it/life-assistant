package cn.afei.jiji.app

import android.net.Uri
import androidx.lifecycle.viewModelScope
import androidx.paging.*
import cn.afei.jiji.ai.*
import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.*
import cn.afei.jiji.domain.*
import cn.afei.jiji.platform.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.Json
import java.time.*
import java.util.UUID
import javax.inject.Inject

data class HistoryFilter(val module: String = "", val actor: String = "", val query: String = "", val from: String = "", val until: String = "")
data class EvidenceView(val reference: MemoryEvidence, val source: BusinessRecord?)
data class ApiDraft(val provider: String, val base: String, val model: String, val key: String, val modules: Set<String>, val acknowledged: Boolean)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AccountViewModel @Inject constructor(service: RecordService, notices: NoticeBus, val settingsStore: SettingsStore,
    val backup: BackupService, private val secrets: SecretStore, private val client: ChatClient,
    private val memoriesService: MemoryService, val json: Json, private val clock: Clock, ticker: DateTicker) : FeatureModel(service, notices) {
    val settings = settingsStore.flow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())
    val today = ticker.today
    val memories = dao.observeMemories().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val evidence = MutableStateFlow<Pair<Memory, List<EvidenceView>>?>(null)
    val historyFilter = MutableStateFlow(HistoryFilter())
    val history = historyFilter.flatMapLatest { f -> Pager(PagingConfig(pageSize = 50, initialLoadSize = 50, prefetchDistance = 10, maxSize = 250, enablePlaceholders = false)) {
        dao.historyPages(f.module, f.actor, f.from.takeIf { it.isNotBlank() }?.let { LocalDate.parse(it).atStartOfDay(clock.zone).toInstant().toEpochMilli() } ?: 0,
            f.until.takeIf { it.isNotBlank() }?.let { LocalDate.parse(it).plusDays(1).atStartOfDay(clock.zone).toInstant().toEpochMilli() - 1 } ?: Long.MAX_VALUE, "%${f.query}%")
    }.flow }.cachedIn(viewModelScope)
    val trashQuery = MutableStateFlow("")
    val trash = trashQuery.flatMapLatest { Pager(PagingConfig(pageSize = 50, initialLoadSize = 50, prefetchDistance = 10, maxSize = 250, enablePlaceholders = false)) { dao.trashPages("%$it%") }.flow }.cachedIn(viewModelScope)
    val detail = MutableStateFlow<ChangeEvent?>(null)
    val current = MutableStateFlow<BusinessRecord?>(null)
    val restorePreview = MutableStateFlow<BackupPreview?>(null)
    val modelNames = MutableStateFlow<List<String>>(emptyList())
    val apiStatus = MutableStateFlow<String?>(null)
    val hasKey = MutableStateFlow(false)
    private var previewJob: Job? = null
    init { viewModelScope.launch { settingsStore.flow.collect { s -> hasKey.value = withContext(Dispatchers.IO) { secrets.configured(s.apiBase) } } } }

    private val dataEpoch = dao.observeState().filterNotNull().map { it.epoch }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, null)
    fun currentEpoch(): String? = dataEpoch.value
    fun updateSettings(expectedEpoch: String? = dataEpoch.value, transform: (AppSettings) -> AppSettings) {
        action("settings") { check(expectedEpoch != null) { "数据正在准备，请稍后再试" }; settingsStore.update(expectedEpoch = expectedEpoch, transform = transform) }
    }
    fun searchHistory(filter: HistoryFilter) = action("history-filter") {
        val from = filter.from.takeIf { it.isNotBlank() }?.let(LocalDate::parse)
        val until = filter.until.takeIf { it.isNotBlank() }?.let(LocalDate::parse)
        require(from == null || until == null || from <= until) { "起止日期不正确" }
        historyFilter.value = filter
    }
    fun inspectCurrent(event: ChangeEvent) = action("current") { current.value = dao.getRecord(event.targetType, event.targetId) ?: error("当前已无这条记录，可核对操作快照") }
    fun undoEvent(event: ChangeEvent) = action(event.id) {
        val receipt = service.undo(event.batchId, event.id, expectedEpoch = service.epoch())
        notices.show(if (receipt.events.isEmpty()) "这项已经撤销" else "已撤销这项操作")
        detail.value = dao.event(event.id)
    }
    fun restore(item: TrashItem) = action(item.id) {
        val receipt = service.execute(MutationBatch(UUID.randomUUID().toString(), item.epoch, listOf(Mutation.Restore(item.kind, item.id, item.version))))
        notices.show("已恢复原记录", UndoRef(receipt.batch.id, receipt.batch.epoch))
    }
    fun showEvidence(memory: Memory) = action("evidence") {
        evidence.value = memory to dao.evidence(memory.meta.id).map { EvidenceView(it, if (it.sourceType == "manual") null else dao.getRecord(it.sourceType, it.sourceId)) }
    }
    fun correctMemory(old: Memory?, text: String, kind: MemoryKind, onSaved: () -> Unit) = action("memory-edit") { memoriesService.correct(old, text, kind); onSaved(); notices.show("印象已按你的说明更新") }
    fun forget(memory: Memory) = action(memory.meta.id) { memoriesService.forget(memory); evidence.value = null; notices.show("已忘记这条印象，原始记录仍保留") }
    fun reorganize() = action("reorganize") { val count = memoriesService.reorganize(); notices.show(if (count == 0) "没有新的有效依据可整理，已遗忘内容不会重建" else "已根据有效记录整理${count}条观察") }

    fun saveApi(draft: ApiDraft, onSaved: () -> Unit) {
      val epoch = dataEpoch.value
      action("api-save") {
        check(epoch != null) { "数据正在准备，请稍后再试" }
        val base = normalizeApiBase(draft.base)
        require(draft.model.isNotBlank() && draft.model.length <= 200) { "请填写准确的模型名称" }
        require(draft.acknowledged) { "请确认外发范围后再保存" }
        settingsStore.update(expectedEpoch = epoch) { it.copy(provider = draft.provider, apiBase = base, model = draft.model.trim(), allowedModules = draft.modules, externalAiAcknowledged = true) }
        if (draft.key.isNotBlank()) withContext(Dispatchers.IO) { secrets.save(base, draft.key) }
        hasKey.value = withContext(Dispatchers.IO) { secrets.configured(base) }
        onSaved(); notices.show(if (hasKey.value) "AI 配置已保存" else "服务地址已保存，当前地址还需要密钥")
      }
    }
    private suspend fun config(draft: ApiDraft): ApiConfig {
        require(draft.acknowledged) { "请先确认外发范围" }
        val base = normalizeApiBase(draft.base)
        val key = draft.key.takeIf { it.isNotBlank() } ?: withContext(Dispatchers.IO) { secrets.read(base) } ?: error("请填写当前地址的密钥")
        return ApiConfig(base, draft.model.trim(), key, draft.provider == "deepseek")
    }
    fun fetchModels(draft: ApiDraft) = action("api-probe") { apiStatus.value = null; val config = config(draft); modelNames.value = client.models(config.base, config.key); apiStatus.value = "已取得${modelNames.value.size}个模型；选择后再测试工具能力" }
    fun probe(draft: ApiDraft) = action("api-probe") { apiStatus.value = null; val config = config(draft); require(config.model.isNotBlank()) { "请先选择或填写模型" }; client.testTools(config); apiStatus.value = "连接和工具调用测试成功；未修改业务记录" }
    fun clearKey() {
        val epoch = dataEpoch.value
        action("api-clear") { check(epoch != null) { "数据正在准备，请稍后再试" }; settingsStore.update(expectedEpoch = epoch) { it.copy(externalAiAcknowledged = false) }; withContext(Dispatchers.IO) { secrets.clear() }; hasKey.value = false; notices.show("已移除本机密钥") }
    }

    fun export(uri: Uri, restorePoint: Boolean = false) = action("backup-export") { if (restorePoint) backup.exportRestorePoint(uri) else backup.export(uri); notices.show("备份已写入并完成校验") }
    fun preview(uri: Uri) {
        previewJob?.cancel()
        previewJob = viewModelScope.launch { try { restorePreview.value = backup.preview(uri) } catch (e: CancellationException) { throw e } catch (e: Exception) { notices.show(e.message ?: "备份校验没有成功") } }
    }
    fun cancelPreview() { previewJob?.cancel(); backup.cancelPreview(); restorePreview.value = null }
    fun cancelBackupWork() { cancelPreview(); cancelAction("backup-export") }
    fun restoreBackup(includeMemory: Boolean) = action("backup-restore") { val preview = restorePreview.value ?: return@action; backup.restore(preview.id, includeMemory); restorePreview.value = null; notices.show("备份恢复完成，旧网络请求和过去提醒不会重放") }
    fun undoRestore() = action("backup-restore") { backup.undoRestore(); notices.show("已恢复到替换前的副本") }
}
