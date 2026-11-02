package cn.afei.jiji.ai

import cn.afei.jiji.data.local.*
import cn.afei.jiji.domain.WriteGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ConversationStore @Inject constructor(val db: AppDatabase, private val gate: WriteGate, private val clock: Clock) {
    suspend fun pendingConfirmation(): AiTurn? = withContext(Dispatchers.IO) {
        val state = db.dao().state()
        db.dao().unfinishedTurns().singleOrNull { it.state == "awaiting_confirmation" && it.frozenActions != null && it.epoch == state.epoch && it.generation == state.generation }
    }

    suspend fun create(text: String, confirmationOf: String? = null): AiTurn = withContext(Dispatchers.IO) { gate.mutex.withLock {
        gate.checkWritable()
        db.writeTransaction {
            val dao = db.dao(); val state = dao.state()
            val approved = confirmationOf?.let { dao.turn(it) ?: error("这次确认已不存在") }
            if (approved != null) {
                check(approved.state == "awaiting_confirmation" && approved.frozenActions != null && approved.epoch == state.epoch && approved.generation == state.generation) { "确认内容已变化，请重新核对" }
                check(dao.message(approved.userMessageId)?.meta?.deletedAt == null) { "原消息已移除" }
            }
            dao.unfinishedTurns().filter { it.state in setOf("awaiting_confirmation", "confirming") && it.id != confirmationOf }.forEach { dao.put(it.copy(state = "cancelled", frozenActions = null, error = "已有新的用户消息，旧确认已失效")) }
            approved?.let { dao.put(it.copy(state = "confirming")) }
            val id = UUID.randomUUID().toString(); val timestamp = clock.millis(); val zone = clock.zone
            val user = Message(newMeta(state.epoch, id = UUID.randomUUID().toString(), now = timestamp).copy(version = 1, createdZone = zone.id, updatedZone = zone.id), "user", text, id)
            val assistant = Message(newMeta(state.epoch, "AI", now = timestamp + 1).copy(version = 1, createdZone = zone.id, updatedZone = zone.id), "assistant", "", id)
            val turn = AiTurn(id, user.meta.id, assistant.meta.id, state.epoch, state.generation, Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate().toString(), zone.id, timestamp,
                if (approved == null) "querying" else "ready", frozenActions = approved?.frozenActions, batchId = approved?.let { "confirm:${it.id}" }, confirmationOf = confirmationOf)
            dao.put(user); dao.put(assistant); dao.put(turn)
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
            dao.put(turn)
            if (text != null) dao.message(turn.assistantMessageId)?.let { message -> dao.put(message.copy(text = AssistantText.visible(text), meta = message.meta.copy(updatedAt = clock.millis(), updatedZone = clock.zone.id, version = message.meta.version + 1))) }
            true
        }
    } }

    suspend fun stop(id: String, text: String?) = withContext(Dispatchers.IO) { gate.mutex.withLock {
        if (!gate.ready.value || gate.restoring.value) return@withLock
        db.writeTransaction {
            val dao = db.dao(); val turn = dao.turn(id) ?: return@writeTransaction
            val state = dao.state()
            if (turn.epoch != state.epoch) return@writeTransaction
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
