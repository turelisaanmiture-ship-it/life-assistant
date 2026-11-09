package cn.afei.jiji.ai

import cn.afei.jiji.data.local.Memory
import cn.afei.jiji.data.local.MemoryKind
import kotlin.math.pow

/** Rank only memories whose evidence and permissions have already been checked. */
object MemoryRecall {
    fun terms(text: String): Set<String> = cn.afei.jiji.data.local.RecallIndex.terms(text)

    fun select(candidates: List<Memory>, query: String, now: Long): List<Memory> {
        val verified = candidates.filter { it.kind != MemoryKind.UNCONFIRMED }
        val profile = verified.filter { it.slot != null }.sortedByDescending { it.meta.updatedAt }.take(4)
        val facts = profile + verified.filter { it.kind == MemoryKind.FACT && it !in profile }.sortedByDescending { it.meta.updatedAt }.take(2)
        val queryTerms = terms(query)
        val related = verified.filter { it !in facts }.mapNotNull { memory ->
            val overlap = terms(memory.content).intersect(queryTerms).size
            if (overlap == 0) null else {
                val days = (now - memory.meta.updatedAt).coerceAtLeast(0) / 86_400_000.0
                val freshness = if (memory.kind == MemoryKind.FACT) 1.0 else 0.5.pow(days / 30.0)
                memory to overlap * freshness
            }
        }.sortedByDescending { it.second }.take(4).map { it.first }
        var budget = 4000
        return (facts + related).filter { memory ->
            if (memory.content.length > budget) false else { budget -= memory.content.length; true }
        }
    }
}
