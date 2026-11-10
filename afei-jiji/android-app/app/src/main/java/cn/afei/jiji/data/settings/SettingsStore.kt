package cn.afei.jiji.data.settings

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import cn.afei.jiji.data.local.AppDatabase
import cn.afei.jiji.domain.WriteGate
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

private val Context.preferences by preferencesDataStore("afei_settings")

@Serializable
data class AppSettings(
    val revision: Long = 0,
    val defaultPage: String = "ai",
    val provider: String = "deepseek",
    val apiBase: String = "https://api.deepseek.com",
    val model: String = "",
    val smartModel: String = "",
    val personality: String = "熟悉、坦率，偶尔轻轻吐槽。尊重我的感受，说过别劝了就收住。",
    val persona: StewardPersona = StewardPersona(),
    val contextMode: String = "economy",
    val allowedModules: Set<String> = StewardAccess.modules,
    val stewardControlVersion: Int = 0,
    val notifications: Boolean = false,
    val dndEnabled: Boolean = true,
    val dndStart: String = "22:00",
    val dndEnd: String = "08:00",
    val planInitialized: Boolean = false,
    val browsedWeek: String? = null,
    val weekSelections: Map<String, String> = emptyMap(),
    val externalAiAcknowledged: Boolean = false,
    val chatDraft: String = "",
    val personaExamplesVersion: Int = 0,
    val memoryEnabled: Boolean = false,
    val fullAccess: Boolean = false,
    val personaGuidanceVersion: Int = 0,
) {
    val activeModel: String get() = if (contextMode == "balanced") smartModel.ifBlank { model } else model
    val memoryActive: Boolean get() = "memory" in aiModules
    val aiModules: Set<String> get() {
        val modules = if (fullAccess) StewardAccess.modules else allowedModules
        return if (memoryEnabled) modules else modules - "memory"
    }
}

object StewardAccess {
    val modules = setOf("ledger", "plan", "note", "measurement", "profile", "quota", "memory")
    // rc6 enables the user's requested complete record control once. Later explicit restrictions persist.
    fun upgrade(value: AppSettings): AppSettings {
        val access = if (value.stewardControlVersion == 0) value.copy(allowedModules = modules, stewardControlVersion = 1) else value
        val examples = if (access.personaExamplesVersion == 0 && access.persona.examples == LegacyPersonaExamples.defaults) emptyList() else access.persona.examples
        val boundaries = if (access.personaGuidanceVersion == 0 && access.persona.boundaries == StewardPersona.LEGACY_BOUNDARIES) StewardPersona.DEFAULT_BOUNDARIES else access.persona.boundaries
        return access.copy(persona = access.persona.copy(examples = examples, boundaries = boundaries), personaExamplesVersion = 1, personaGuidanceVersion = 1)
    }
}

@Singleton
class SettingsStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val json: Json,
    private val db: AppDatabase,
    private val gate: WriteGate,
) {
    private val key = stringPreferencesKey("settings_v1")
    private val toneKey = stringPreferencesKey("conversation_tone_v1")
    val flow: Flow<AppSettings> = context.preferences.data.map { p -> StewardAccess.upgrade(p[key]?.let { json.decodeFromString<AppSettings>(it) } ?: AppSettings()) }
    suspend fun read(): AppSettings = flow.first()
    suspend fun readTone(): ConversationTone? = context.preferences.data.first()[toneKey]?.let { runCatching { json.decodeFromString<ConversationTone>(it) }.getOrNull() }

    suspend fun saveTone(value: ConversationTone) = withContext(Dispatchers.IO) { gate.mutex.withLock {
        gate.checkWritable()
        check(read().memoryActive) { "记忆已关闭，不保存聊天氛围" }
        val state = db.dao().state()
        check(state.epoch == value.epoch && state.generation == value.generation) { "对话状态已变化" }
        val source = db.dao().message(value.sourceId)
        check(source != null && source.role == "user" && source.meta.deletedAt == null && source.meta.version == value.sourceVersion) { "心情依据已变化" }
        require(value.mood in ConversationTone.moods && value.intensity in 1..100)
        context.preferences.edit { it[toneKey] = json.encodeToString(value) }
    } }

    suspend fun update(expectedEpoch: String? = null, transform: (AppSettings) -> AppSettings): AppSettings = withContext(Dispatchers.IO) {
        gate.mutex.withLock {
            gate.checkWritable()
            check(expectedEpoch == null || db.dao().state().epoch == expectedEpoch) { "数据已恢复，旧设置或草稿没有写入，请重新核对" }
            val before = read()
            val next = transform(before).copy(revision = before.revision + 1, stewardControlVersion = 1)
            cn.afei.jiji.domain.validateSettings(next)
            if (before.memoryEnabled != next.memoryEnabled || before.fullAccess != next.fullAccess || before.apiBase != next.apiBase || before.model != next.model || before.smartModel != next.smartModel || before.allowedModules != next.allowedModules || before.personality != next.personality || before.persona != next.persona || before.contextMode != next.contextMode || before.externalAiAcknowledged != next.externalAiAcknowledged) {
                val state = db.dao().state()
                val scopeChanged = before.aiModules != next.aiModules || before.memoryEnabled != next.memoryEnabled
                val controlsOnly = !scopeChanged && before.apiBase == next.apiBase && before.externalAiAcknowledged == next.externalAiAcknowledged
                if (controlsOnly) db.dao().rebindGuidance(state.epoch, state.generation, state.generation + 1) else db.dao().clearGuidance()
                db.dao().put(state.copy(generation = state.generation + 1,
                    contextCutoffAt = if (before.aiModules != next.aiModules || before.memoryEnabled != next.memoryEnabled) System.currentTimeMillis() else state.contextCutoffAt))
            }
            replaceUnderBarrier(next)
            next
        }
    }

    // Caller owns the write barrier during restoration.
    suspend fun replaceUnderBarrier(value: AppSettings) {
        context.preferences.edit { it[key] = json.encodeToString(StewardAccess.upgrade(value)) }
    }
}
