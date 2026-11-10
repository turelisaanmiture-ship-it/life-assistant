package cn.afei.jiji.ai

import kotlinx.serialization.json.*

/** Conservative local estimate, not a provider tokenizer or a billing measurement. */
object ContextBudget {
    const val FOCUS = "本轮纠正对象（真实回执定位）："
    const val HISTORY = "只读历史背景："
    const val MEMORY = "已核验的个人记忆："
    const val RECALL = "检索到的历史用户原话："
    data class Limits(val request: Int, val history: Int, val memories: Int, val turns: Int)
    fun limits(mode: String) = if (mode == "balanced") Limits(48_000, 24_000, 8000, Int.MAX_VALUE) else Limits(24_000, 4000, 1200, 8)
    fun estimate(text: String): Int = (text.toByteArray(Charsets.UTF_8).size + 1) / 2
    fun estimate(messages: List<JsonObject>, schemas: JsonArray?): Int = messages.sumOf {
        (if (it["content"] is JsonArray) estimate(ChatInput.text(it)) + ChatInput.imageCount(it) * ChatInput.IMAGE_ESTIMATE else estimate(it.toString())) + 16
    } + (schemas?.let { estimate(it.toString()) } ?: 0)
    fun requestLimit(mode: String, messages: List<JsonObject>, schemas: JsonArray? = null): Int {
        val budget = limits(mode)
        val essential = messages.filterNot { item -> item["role"]?.jsonPrimitive?.contentOrNull == "system" &&
            listOf(RECALL, HISTORY, MEMORY, FOCUS, GuidanceTools.CONTEXT, ConversationTools.NOTES, ConversationTools.INDEX).any { ChatInput.text(item).startsWith(it) } }
        return maxOf(budget.request + messages.sumOf { ChatInput.imageCount(it) } * ChatInput.IMAGE_ESTIMATE,
            estimate(essential, schemas) + budget.history + budget.memories)
    }

    fun afterOverflow(messages: List<JsonObject>): List<JsonObject> {
        val result = messages.filterNot { message ->
            message["role"]?.jsonPrimitive?.contentOrNull == "system" &&
                listOf(RECALL, HISTORY, MEMORY, ConversationTools.NOTES).any { ChatInput.text(message).startsWith(it) }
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
        for (prefix in listOf(RECALL, HISTORY, MEMORY, FOCUS, GuidanceTools.CONTEXT, ConversationTools.NOTES, ConversationTools.INDEX)) {
            while (estimate(result, schemas) > limit) {
                val index = if (prefix != MEMORY) result.indexOfFirst { it["role"]?.jsonPrimitive?.contentOrNull == "system" && ChatInput.text(it).startsWith(prefix) }
                    else result.indexOfLast { it["role"]?.jsonPrimitive?.contentOrNull == "system" && ChatInput.text(it).startsWith(prefix) }
                if (index < 0) break
                result.removeAt(index)
            }
        }
        while (estimate(result, schemas) > limit) {
            val calls = result.indices.filter { result[it]["tool_calls"] != null }
            if (calls.size < 2) break
            val start = calls.first(); var end = start + 1
            while (end < result.size && result[end]["role"]?.jsonPrimitive?.contentOrNull == "tool") end++
            if (end == start + 1) break
            result.subList(start, end).clear()
        }
        require(estimate(result, schemas) <= limit) { "这次原文或工具结果超过当前服务的可用容量，请分段读取资料后继续；已保存内容保留" }
        return result
    }
}
