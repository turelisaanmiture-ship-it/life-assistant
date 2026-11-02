package cn.afei.jiji.ai

import cn.afei.jiji.data.local.Memory
import cn.afei.jiji.data.local.MemoryKind
import kotlin.math.pow

/** Rank only memories whose evidence and permissions have already been checked. */
object MemoryRecall {
    private val weak = setOf("今天", "现在", "这个", "那个", "一下", "帮我", "记住", "记得", "什么", "怎么", "已经", "就是", "还是", "可以", "时候", "最近")
    fun terms(text: String): Set<String> = Regex("[\\p{IsHan}]+|[a-zA-Z0-9]{2,}").findAll(text.lowercase()).flatMap { match ->
        val word = match.value
        if (word.first().code in 0x4e00..0x9fff) word.windowed(2).asSequence() else sequenceOf(word)
    }.filter { it !in weak }.toSet()

    fun select(candidates: List<Memory>, query: String, now: Long): List<Memory> {
        val profile = candidates.filter { it.slot != null }.sortedByDescending { it.meta.updatedAt }.take(4)
        val facts = profile + candidates.filter { it.kind == MemoryKind.FACT && it !in profile }.sortedByDescending { it.meta.updatedAt }.take(2)
        val queryTerms = terms(query)
        val related = candidates.filter { it !in facts }.mapNotNull { memory ->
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
