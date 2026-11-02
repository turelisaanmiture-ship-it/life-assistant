package cn.afei.jiji.ai

import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.AppSettings
import cn.afei.jiji.domain.RecordService
import kotlinx.serialization.json.*

/** Short-lived reference frame backed by committed receipts, separate from personal memory. */
class RecordFocus(private val records: RecordService, private val tools: AiTools) {
    companion object {
        fun correcting(text: String) = Regex("刚才|上一笔|那笔|这笔|改成|改为|没买|没发生|不算|不记了|其实.*[0-9]|[0-9].*其实").containsMatchIn(text)
        fun retracting(text: String) = Regex("没买|没发生|这笔不算|那笔不算|不用记|不记了").containsMatchIn(text)
        fun addingAnother(text: String) = Regex("另一笔|再记一|新记一|另外.*记|新增").containsMatchIn(text)
    }
    suspend fun targets(turn: AiTurn, settings: AppSettings? = null): List<BusinessRecord> {
        val dao = records.db.dao(); val result = linkedMapOf<Pair<String, String>, BusinessRecord>()
        val allowed = settings?.allowedModules ?: records.allowedModules()
        for (batch in dao.focusBatches(turn.epoch, turn.createdAt - 86_400_000, turn.createdAt)) {
            for (event in dao.batchEvents(batch.id).asReversed()) {
                if (event.targetType !in allowed || event.targetType == "memory") continue
                val current = dao.getRecord(event.targetType, event.targetId) ?: continue
                if (current.meta.deletedAt == null) result.putIfAbsent(current.kind to current.meta.id, current)
                if (result.size >= 6) return result.values.toList()
            }
        }
        return result.values.toList()
    }
    suspend fun context(turn: AiTurn, settings: AppSettings): String = buildJsonObject {
        put("meaning", "已实际保存记录的定位信息，只用于本轮纠正对象；绝不重放新增。不能唯一对应时先问具体哪条。")
        put("records", JsonArray(targets(turn, settings).map { tools.document(it, includeBody = false) }))
    }.toString()
}
