package cn.afei.jiji.ai

import cn.afei.jiji.data.local.*
import cn.afei.jiji.domain.*
import kotlinx.serialization.json.Json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class ConversationBoundary(val epoch: String, val generation: Long)

@Singleton
class ConversationStore @Inject constructor(val db: AppDatabase, private val gate: WriteGate, private val clock: Clock, private val json: Json = Json { encodeDefaults = true }) {
    /** Startup only. Restore a review card, never resume a network request or perform a write. */
    suspend fun recoverAfterRestart() = withContext(Dispatchers.IO) { gate.mutex.withLock {
        check(!gate.ready.value) { "对话恢复只能在打开本地数据前进行" }
        db.writeTransaction {
            val dao = db.dao(); val state = dao.state(); val turns = dao.unfinishedTurns()
            val pending = turns.filter { it.state in setOf("awaiting_confirmation", "confirming") && it.frozenActions != null && it.epoch == state.epoch && it.generation == state.generation && dao.confirmedBatch(it.id) == null && dao.message(it.userMessageId)?.let { m -> m.role == "user" && !m.archived && m.meta.deletedAt == null } == true }.singleOrNull()
            dao.rebindGuidance(state.epoch, state.generation, state.generation + 1)
            dao.put(state.copy(generation = state.generation + 1))
            turns.forEach { turn -> dao.put(when {
                turn.id == pending?.id -> turn.copy(state = "awaiting_confirmation", generation = state.generation + 1, error = null)
                turn.confirmationOf == pending?.id && turn.confirmationOf != null -> turn.copy(state = "cancelled", frozenActions = null, error = "上次确认未完成，请重新确认具体操作")
                turn.state == "queued" -> turn.copy(generation = state.generation + 1)
                else -> turn.copy(state = "interrupted", error = "上次操作已中断，等待你主动继续；已提交内容保留原回执")
            }) }
        }
    } }

    suspend fun pendingConfirmation(): AiTurn? = withContext(Dispatchers.IO) {
        val state = db.dao().state()
        db.dao().unfinishedTurns().singleOrNull { it.state == "awaiting_confirmation" && it.frozenActions != null && it.epoch == state.epoch && it.generation == state.generation }
    }

    suspend fun create(text: String, confirmationOf: String? = null, images: List<ChatImage> = emptyList(), expectedBoundary: ConversationBoundary? = null): AiTurn = withContext(Dispatchers.IO) { gate.mutex.withLock {
        gate.checkWritable()
        db.writeTransaction {
            val dao = db.dao(); val state = dao.state()
            check(expectedBoundary == null || (state.epoch == expectedBoundary.epoch && state.generation == expectedBoundary.generation)) { "对话已更新，这次输入没有发送，请重新核对" }
            require(images.size <= 3 && images.map { it.id }.distinct().size == images.size) { "一次最多发送3张不同的图片" }
            images.forEach { it.validate() }
            val approved = confirmationOf?.let { dao.turn(it) ?: error("这次确认已不存在") }
            if (approved != null) {
                check(approved.state == "awaiting_confirmation" && approved.frozenActions != null && approved.epoch == state.epoch && approved.generation == state.generation) { "确认内容已变化，请重新核对" }
                check(dao.message(approved.userMessageId)?.let { !it.archived && it.meta.deletedAt == null } == true) { "原消息已移除" }
            }
            dao.unfinishedTurns().filter { it.state in setOf("awaiting_confirmation", "confirming") && it.id != confirmationOf }.forEach { dao.put(it.copy(state = "cancelled", frozenActions = null, error = "已有新的用户消息，旧确认已失效")) }
            approved?.let { dao.put(it.copy(state = "confirming")) }
            val id = UUID.randomUUID().toString(); val timestamp = clock.millis(); val zone = clock.zone
            val user = Message(newMeta(state.epoch, id = UUID.randomUUID().toString(), now = timestamp).copy(version = 1, createdZone = zone.id, updatedZone = zone.id), "user", text, id, imageCount = images.size)
            val assistant = Message(newMeta(state.epoch, "AI", now = timestamp + 1).copy(version = 1, createdZone = zone.id, updatedZone = zone.id), "assistant", "", id)
            val turn = AiTurn(id, user.meta.id, assistant.meta.id, state.epoch, state.generation, Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate().toString(), zone.id, timestamp,
                if (approved == null) "querying" else "ready", frozenActions = approved?.frozenActions, batchId = approved?.let { "confirm:${it.id}" }, confirmationOf = confirmationOf, guidanceId = approved?.guidanceId)
            dao.put(user); images.forEachIndexed { position, image -> dao.putImage(image.copy(messageId = user.meta.id, position = position)) }; dao.put(assistant); dao.put(turn)
            dao.put(state.copy(writeSerial = state.writeSerial + 1))
            turn
        }
    } }

    suspend fun persist(turn: AiTurn, text: String? = null): Boolean = withContext(Dispatchers.IO) { gate.mutex.withLock {
        gate.checkWritable()
        db.writeTransaction {
            val dao = db.dao(); val state = dao.state()
            if (state.epoch != turn.epoch || state.generation != turn.generation) return@writeTransaction false
            val current = dao.turn(turn.id) ?: return@writeTransaction false
            if (current.state == "cancelled") return@writeTransaction false
            dao.put(turn.copy(readRefsJson = KnowledgeSources.mergeJson(current.readRefsJson, turn.readRefsJson), guidanceId = turn.guidanceId ?: current.guidanceId,
                taskJson = if (turn.taskJson == "{}" || StewardTask.read(json, turn).revision < StewardTask.read(json, current).revision) current.taskJson else turn.taskJson))
            if (text != null) dao.message(turn.assistantMessageId)?.let { message -> dao.put(message.copy(text = AssistantText.visible(text), meta = message.meta.copy(updatedAt = clock.millis(), updatedZone = clock.zone.id, version = message.meta.version + 1))) }
            true
        }
    } }

    suspend fun saveContextNote(turn: AiTurn, note: ConversationNote): Boolean = withContext(Dispatchers.IO) { gate.mutex.withLock {
        gate.checkWritable()
        db.writeTransaction {
            val dao = db.dao(); val state = dao.state()
            if (state.epoch != turn.epoch || state.generation != turn.generation || dao.turn(turn.id)?.state in setOf(null, "cancelled", "interrupted")) return@writeTransaction false
            val refs = json.decodeFromString<List<ConversationSource>>(note.sourcesJson)
            require(note.topic.length in 1..100 && note.summary.length in 1..2000 && refs.size in 1..40)
            val cutoff = maxOf(state.contextCutoffAt, dao.exclusions().maxOfOrNull { it.at } ?: 0)
            val messages = dao.messagesByIds(refs.map { it.id }).associateBy { it.meta.id }
            if (refs.any { ref -> messages[ref.id]?.let { !it.archived && it.meta.deletedAt == null && it.meta.epoch == turn.epoch && it.meta.version == ref.version && it.meta.createdAt > cutoff && it.meta.createdAt <= turn.createdAt + 1 } != true }) return@writeTransaction false
            dao.putConversationNote(note.copy(epoch = turn.epoch)); true
        }
    } }

    /** Clear conversation visibility/context while preserving original evidence for saved memories. */
    suspend fun clearConversation() = withContext(Dispatchers.IO) { gate.mutex.withLock {
        gate.checkWritable()
        db.writeTransaction {
            val dao = db.dao(); val state = dao.state()
            dao.unfinishedTurns().forEach { dao.put(it.copy(state = "cancelled", frozenActions = null, error = null)) }
            dao.archiveConversation(); dao.clearGuidance(); dao.clearConversationNotes()
            dao.put(state.copy(generation = state.generation + 1, writeSerial = state.writeSerial + 1))
        }
    } }

    suspend fun discard(id: String) = withContext(Dispatchers.IO) { gate.mutex.withLock {
        gate.checkWritable()
        db.writeTransaction {
            val dao = db.dao(); val turn = dao.turn(id) ?: return@writeTransaction
            if (turn.epoch != dao.state().epoch) return@writeTransaction
            val receipt = dao.batch(turn.batchId ?: "auto:$id") ?: dao.confirmedBatch(turn.confirmationOf ?: id)
            dao.put(turn.copy(state = if (receipt == null) "cancelled" else "done", frozenActions = null, batchId = receipt?.id, error = null))
            if (receipt == null) turn.confirmationOf?.let { parent -> dao.turn(parent)?.let { dao.put(it.copy(state = "cancelled", frozenActions = null)) } }
            dao.message(turn.assistantMessageId)?.let { message -> dao.put(message.copy(text = if (receipt == null) "这次操作已取消，没有提交变化。" else "操作已完成，实际结果见下方记录卡。", meta = message.meta.copy(version = message.meta.version + 1, updatedAt = clock.millis()))) }
        }
    } }

    suspend fun stop(id: String, text: String?) = withContext(Dispatchers.IO) { gate.mutex.withLock {
        if (!gate.ready.value || gate.restoring.value) return@withLock
        db.writeTransaction {
            val dao = db.dao(); val turn = dao.turn(id) ?: return@writeTransaction
            val state = dao.state()
            if (turn.epoch != state.epoch || turn.generation != state.generation || dao.message(turn.userMessageId)?.archived != false) return@writeTransaction
            val receipt = dao.batch(turn.batchId ?: "auto:$id") ?: dao.confirmedBatch(id)
            dao.put(state.copy(generation = state.generation + 1))
            dao.put(turn.copy(state = if (receipt == null) "cancelled" else "done", frozenActions = null, batchId = receipt?.id, error = null))
            if (receipt == null) turn.confirmationOf?.let { source -> dao.turn(source)?.let { dao.put(it.copy(state = "cancelled", frozenActions = null)) } }
            dao.message(turn.assistantMessageId)?.let { message ->
                val status = if (receipt == null) "已停止，没有提交这次操作。" else "已停止回复；已完成的操作见下方记录卡，可以撤销。"
                dao.put(message.copy(text = AssistantText.visible(text.orEmpty()).takeIf { it.isNotBlank() }?.plus("\n\n$status") ?: status, meta = message.meta.copy(version = message.meta.version + 1, updatedAt = clock.millis())))
            }
        }
    } }
}
