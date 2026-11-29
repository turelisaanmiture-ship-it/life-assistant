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
import java.io.IOException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import okhttp3.Call
import javax.inject.Inject

data class HistoryFilter(val module: String = "", val actor: String = "", val query: String = "", val from: String = "", val until: String = "")
data class EvidenceView(val reference: MemoryEvidence, val source: BusinessRecord?)
data class ApiDraft(val provider: String, val base: String, val model: String, val key: String, val modules: Set<String>, val smartModel: String = "")
data class ApiSetupState(val models: List<String> = emptyList(), val message: String? = null, val running: Boolean = false, val connected: Boolean = false, val failed: Boolean = false)

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class AccountViewModel @Inject constructor(service: RecordService, notices: NoticeBus, val settingsStore: SettingsStore,
    val backup: BackupService, private val secrets: ApiSecretStore, private val client: ChatClient,
    private val memoriesService: MemoryService, val json: Json, private val clock: Clock, ticker: DateTicker) : FeatureModel(service, notices) {
    val settings = settingsStore.flow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())
    val today = ticker.today
    /** Real days in a row with saved records, shown on the profile card; nothing is shown when it is zero. */
    val streak = today.flatMapLatest { day ->
        dao.observeChangeMoments(day.minusDays(400).atStartOfDay(clock.zone).toInstant().toEpochMilli())
            .map { moments -> RecordStreak.days(moments.mapTo(HashSet()) { Instant.ofEpochMilli(it.at).atZone(clock.zone).toLocalDate() }, day) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val searchQuery = MutableStateFlow("")
    val search = combine(searchQuery.debounce(200), today) { query, day -> query.trim() to day }.flatMapLatest { (query, day) ->
        val escaped = query.replace("!", "!!").replace("%", "!%").replace("_", "!_")
        if (query.isBlank()) flowOf(PagingData.empty<SearchHit>()) else Pager(PagingConfig(pageSize = 30, initialLoadSize = 30, enablePlaceholders = false)) { dao.searchPages("%$escaped%", day.toString()) }.flow
    }.cachedIn(viewModelScope)
    fun openSearchHit(hit: SearchHit, open: (BusinessRecord) -> Unit) = action("search-open") {
        val record = withContext(Dispatchers.IO) { dao.getRecord(hit.kind, hit.id) }
        if (record == null || record.meta.deletedAt != null) notices.show("这条记录已经移除，请重新搜索") else open(record)
    }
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
    val apiSetup = MutableStateFlow(ApiSetupState())
    val hasKey = MutableStateFlow(false)
    private var previewJob: Job? = null
    private var apiJob: Job? = null
    @Volatile private var apiCall: Call? = null
    @Volatile private var apiRequestId = 0L
    private var verifiedApi: Pair<String, String>? = null // epoch and in-memory input fingerprint; no key persistence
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
    fun correctMemory(old: Memory?, text: String, kind: MemoryKind, slot: String? = old?.slot, validUntil: String? = old?.windowEnd, onSaved: () -> Unit) = action("memory-edit") { memoriesService.correct(old, text, kind, slot, validUntil); onSaved(); notices.show("印象已按你的说明更新") }
    fun forget(memory: Memory) = action(memory.meta.id) { memoriesService.forget(memory); evidence.value = null; notices.show("已忘记这条印象，原始记录仍保留") }
    fun reorganize() = action("reorganize") { check(settingsStore.read().memoryActive) { "开启记忆后才能整理" }; val count = memoriesService.reorganize(); notices.show(if (count == 0) "没有新的有效依据可整理，已遗忘内容不会重建" else "已根据有效记录整理${count}条观察") }

    fun resetApiSetup() {
        apiRequestId++; apiCall?.cancel(); apiJob?.cancel(); apiCall = null; verifiedApi = null
        apiSetup.value = ApiSetupState()
    }

    private suspend fun config(draft: ApiDraft): ApiConfig {
        val base = try { normalizeApiBase(draft.base) } catch (_: Exception) { error("服务地址无效，请填写不带密钥或查询参数的HTTPS根地址，可包含 /v1") }
        val key = draft.key.trim().takeIf { it.isNotEmpty() } ?: withContext(Dispatchers.IO) { secrets.read(base) } ?: error("请填写当前服务地址的API密钥")
        require(key.length <= 8192 && key.none { it.isWhitespace() || it.isISOControl() }) { "密钥包含空格或换行，请重新粘贴完整密钥" }
        return ApiConfig(base, draft.model.trim(), key, usesDeepSeekProtocol(base), thinking = false)
    }

    private fun fingerprint(config: ApiConfig): String = sha256(listOf(config.base, config.model, config.key, config.deepSeek.toString(), config.thinking.toString()).joinToString("\u0000"))
    private fun fingerprint(daily: ApiConfig, smart: ApiConfig) = sha256(fingerprint(daily) + ":" + fingerprint(smart))
    private fun apiFailure(error: Exception, network: Boolean = true): String = when {
        error is ProviderException -> error.message ?: "服务拒绝请求"
        error is SocketTimeoutException || error.cause is SocketTimeoutException -> "连接超时，请检查网络和服务地址后重试"
        error is SSLException || error.cause is SSLException -> "HTTPS证书验证失败，请核对服务地址和证书"
        error is IOException -> if (network) "网络连接失败，请检查网络与服务地址后重试" else "本机配置未能写入，请重试"
        else -> error.message?.take(300) ?: "操作未完成，请重试"
    }

    fun fetchModels(draft: ApiDraft, onSelected: (String) -> Unit) = checkApi(draft, true, onSelected)
    fun selectApiModel(draft: ApiDraft) = checkApi(draft, false) { }
    private fun checkApi(draft: ApiDraft, fetch: Boolean, onSelected: (String) -> Unit) {
        val models = if (fetch) emptyList() else apiSetup.value.models
        apiRequestId++; val requestId = apiRequestId; val epoch = dataEpoch.value
        apiCall?.cancel(); apiJob?.cancel(); verifiedApi = null
        apiSetup.value = ApiSetupState(models, if (fetch) "正在获取模型列表…" else "正在测试模型连接…", running = true)
        apiJob = viewModelScope.launch {
            var phase = if (fetch) "获取模型列表失败" else "连接测试失败"
            try {
                check(epoch != null) { "数据正在准备，请稍后再试" }
                val config = config(draft)
                val register: (Call?) -> Unit = { call -> if (requestId == apiRequestId) apiCall = call else call?.cancel() }
                val available = if (fetch) client.models(config.base, config.key, register) else models
                ensureActive()
                val selected = if (fetch) config.model.takeIf { it in available } ?: available.firstOrNull() else config.model.takeIf { it in available }
                require(!selected.isNullOrBlank()) { "请选择服务返回的可用模型" }
                check(service.epoch() == epoch) { "数据已恢复，请重新核对配置" }
                if (requestId != apiRequestId) return@launch
                onSelected(selected)
                phase = "连接测试失败"
                apiSetup.value = ApiSetupState(available, "已获取${available.size}个模型，正在测试 $selected…", running = true)
                val selectedConfig = config.copy(model = selected)
                val smartName = draft.smartModel.trim().ifBlank { selected }
                require(smartName in available) { "请选择服务列表中可用的智能模型，或沿用日常模型" }
                val smartConfig = selectedConfig.copy(model = smartName, thinking = true)
                client.testTools(selectedConfig, register)
                if (smartName != selected || selectedConfig.deepSeek) {
                    ensureActive()
                    if (requestId != apiRequestId) return@launch
                    apiSetup.value = ApiSetupState(available, "日常模型已通过，正在验证智能模型 $smartName…", running = true)
                    client.testTools(smartConfig, register)
                }
                ensureActive()
                check(service.epoch() == epoch) { "数据已恢复，请重新核对配置" }
                if (requestId != apiRequestId) return@launch
                verifiedApi = epoch to fingerprint(selectedConfig, smartConfig)
                apiSetup.value = ApiSetupState(available, "连接成功：日常模型 $selected、智能模型 $smartName 的流式回复、工具调用和结果续接已验证，可以保存配置。", connected = true)
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                if (requestId == apiRequestId) apiSetup.value = apiSetup.value.copy(message = "$phase：${apiFailure(error)}", running = false, connected = false, failed = true)
            } finally { if (requestId == apiRequestId) apiCall = null }
        }
    }

    fun saveApi(draft: ApiDraft, onSaved: () -> Unit) {
        val epoch = dataEpoch.value
        action("api-save") {
            try {
                check(epoch != null) { "数据正在准备，请稍后再试" }
                val config = config(draft)
                val smartConfig = config.copy(model = draft.smartModel.trim().ifBlank { config.model }, thinking = true)
                check(verifiedApi == (epoch to fingerprint(config, smartConfig)) && apiSetup.value.connected) { "配置已修改或尚未连接成功，请先获取模型列表并完成自动测试" }
                check(service.epoch() == epoch) { "数据已恢复，请重新核对配置" }
                if (draft.key.isNotBlank()) withContext(Dispatchers.IO) { secrets.save(config.base, config.key) }
                settingsStore.update(expectedEpoch = epoch) { it.copy(provider = draft.provider, apiBase = config.base, model = config.model, smartModel = draft.smartModel.trim(), allowedModules = draft.modules, fullAccess = it.fullAccess && draft.modules == it.allowedModules, externalAiAcknowledged = true) }
                hasKey.value = true
                onSaved(); notices.show("AI 配置已保存，可以返回管家聊天")
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) { apiSetup.value = apiSetup.value.copy(message = "保存失败：${apiFailure(error, false)}", running = false, failed = true) }
        }
    }
    fun clearKey() {
        resetApiSetup(); val epoch = dataEpoch.value
        action("api-clear") {
            try {
                check(epoch != null) { "数据正在准备，请稍后再试" }
                settingsStore.update(expectedEpoch = epoch) { it.copy(externalAiAcknowledged = false) }
                withContext(Dispatchers.IO) { secrets.clear() }; hasKey.value = false
                apiSetup.value = ApiSetupState(message = "已移除本机密钥，AI接入已停用。")
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) { apiSetup.value = ApiSetupState(message = "移除失败：${apiFailure(error, false)}", failed = true) }
        }
    }
    override fun onCleared() { apiCall?.cancel(); super.onCleared() }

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

