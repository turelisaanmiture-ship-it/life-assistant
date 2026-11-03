package cn.afei.jiji.ai

import kotlinx.serialization.json.*

/** Conservative local estimate, not a provider tokenizer or a billing measurement. */
object ContextBudget {
    const val FOCUS = "本轮纠正对象（真实回执定位）："
    const val HISTORY = "只读历史背景："
    const val MEMORY = "已核验的个人记忆："
    const val RECALL = "检索到的历史用户原话："
    data class Limits(val request: Int, val history: Int, val memories: Int, val turns: Int)
    fun limits(mode: String) = if (mode == "balanced") Limits(Int.MAX_VALUE, 24_000, 8000, Int.MAX_VALUE) else Limits(10_000, 2000, 1200, 4)
    fun estimate(text: String): Int = (text.toByteArray(Charsets.UTF_8).size + 1) / 2
    fun estimate(messages: List<JsonObject>, schemas: JsonArray?): Int = messages.sumOf { estimate(it.toString()) + 16 } + (schemas?.let { estimate(it.toString()) } ?: 0)

    fun afterOverflow(messages: List<JsonObject>): List<JsonObject> {
        val result = messages.filterNot { message ->
            message["role"]?.jsonPrimitive?.contentOrNull == "system" &&
                listOf(RECALL, HISTORY, MEMORY).any { message["content"]?.jsonPrimitive?.contentOrNull?.startsWith(it) == true }
        }.toMutableList()
        val calls = result.indices.filter { result[it]["tool_calls"] != null }
        for (index in calls.dropLast(1).asReversed()) {
            var end = index + 1
            while (end < result.size && result[end]["role"]?.jsonPrimitive?.contentOrNull == "tool") end++
            if (end > index + 1) result.subList(index, end).clear()
        }
        return result
    }

    /** Remove whole old turns, then optional memories. Current input and tool pairs stay intact. */
    fun fit(messages: List<JsonObject>, schemas: JsonArray?, limit: Int): List<JsonObject> {
        val result = messages.toMutableList()
        for (prefix in listOf(RECALL, HISTORY, MEMORY, FOCUS, GuidanceTools.CONTEXT)) {
            while (estimate(result, schemas) > limit) {
                val index = if (prefix != MEMORY) result.indexOfFirst { it["role"]?.jsonPrimitive?.contentOrNull == "system" && it["content"]?.jsonPrimitive?.contentOrNull?.startsWith(prefix) == true }
                    else result.indexOfLast { it["role"]?.jsonPrimitive?.contentOrNull == "system" && it["content"]?.jsonPrimitive?.contentOrNull?.startsWith(prefix) == true }
                if (index < 0) break
                result.removeAt(index)
            }
        }
        require(estimate(result, schemas) <= limit) { "这次输入或查询结果较多，请缩小范围，或在管家设置中选择智能模式" }
        return result
    }
}
