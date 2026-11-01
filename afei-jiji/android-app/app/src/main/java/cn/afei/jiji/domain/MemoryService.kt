package cn.afei.jiji.domain

import cn.afei.jiji.data.local.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.time.Clock
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MemoryService @Inject constructor(private val records: RecordService, private val json: Json, private val clock: Clock) {
    private val dao get() = records.db.dao()
    suspend fun correct(old: Memory?, text: String, kind: MemoryKind): Receipt = withContext(Dispatchers.IO) {
        require(text.isNotBlank() && text.length <= 1000) { "印象最多1000字" }
        val id = old?.meta?.id ?: UUID.randomUUID().toString()
        val value = Memory(old?.meta ?: newMeta(records.epoch(), now = clock.millis(), id = id), text.trim(), kind)
        val evidence = listOf(MemoryEvidence(id, "manual", UUID.randomUUID().toString(), 1, "memory"))
        records.execute(MutationBatch(UUID.randomUUID().toString(), value.meta.epoch, listOf(Mutation.Remember(value, evidence, old?.meta?.version ?: 0))))
    }

    suspend fun forget(memory: Memory) = records.execute(MutationBatch(UUID.randomUUID().toString(), memory.meta.epoch,
        listOf(Mutation.Forget(memory.meta.id, memory.meta.version))))

    suspend fun reorganize(): Int = withContext(Dispatchers.IO) {
        val state = dao.state(); val today = LocalDate.now(clock); val from = today.minusDays(6)
        val exclusions = dao.exclusions()
        val excluded = exclusions.flatMap { json.decodeFromString<List<MemoryEvidence>>(it.evidenceJson) }.map { it.sourceType to it.sourceId }.toSet()
        val categories = listOf("伙食", "饮水", "交通", "购物", "生活", "其他")
        val mutations = mutableListOf<Mutation>()
        for (category in categories) {
            val total = dao.queryTotals(from.toString(), today.toString(), category, "%")
            if (total.count == 0L) continue
            val sources = dao.queryLedger(from.toString(), today.toString(), category, "%", 100)
            if (sources.any { ("ledger" to it.meta.id) in excluded }) continue
            val content = "${from}至${today}，${category}分类共记录${total.count}笔，支出合计¥${Money.format(total.expense)}。"
            if (exclusions.any { it.contentHash == memoryHash(content) }) continue
            val id = "observation:$today:$category"
            val old = dao.memory(id)
            if (old?.content == content && old.valid) continue
            val memory = Memory(old?.meta ?: newMeta(state.epoch, id = id, now = clock.millis()), content, MemoryKind.OBSERVATION,
                windowStart = from.toString(), windowEnd = today.toString())
            mutations += Mutation.Remember(memory, sources.map { MemoryEvidence(id, "ledger", it.meta.id, it.meta.version, "ledger") }, old?.meta?.version ?: 0)
        }
        if (mutations.isNotEmpty()) records.execute(MutationBatch(UUID.randomUUID().toString(), state.epoch, mutations, expectedSerial = state.writeSerial))
        mutations.size
    }
}
