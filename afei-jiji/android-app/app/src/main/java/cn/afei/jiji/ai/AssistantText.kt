package cn.afei.jiji.ai

import kotlinx.serialization.json.*

/** Only assistant prose passes here; business data and user messages remain unchanged. */
object AssistantText {
    private val names = listOf("think", "analysis", "result", "tool_call", "tool_calls", "function_call", "tool_result")
    private val blocks = Regex("<\\s*(${names.joinToString("|")})(?:\\s[^>]*)?>[\\s\\S]*?(?:</\\s*\\1\\s*>|$)", RegexOption.IGNORE_CASE)
    private val closing = Regex("</\\s*(?:${names.joinToString("|")})\\s*>", RegexOption.IGNORE_CASE)
    private val fences = Regex("```(?:json)?\\s*([\\s\\S]*?)(?:```|$)", RegexOption.IGNORE_CASE)
    private fun internalJson(value: String): Boolean {
        val item = runCatching { Json.parseToJsonElement(value.trim()) as? JsonObject }.getOrNull() ?: return false
        return item.keys.any { it in setOf("tool_calls", "function_call", "source_quote", "tool_call_id") } ||
            item.keys.containsAll(setOf("摘要", "意图", "状态")) ||
            (item["actions"] is JsonArray && item["actions"]!!.jsonArray.any { it is JsonObject && "op" in it && "module" in it })
    }
    fun visible(raw: String): String {
        var value = closing.replace(blocks.replace(raw, ""), "")
        // A streaming chunk can stop in the middle of an opening tag. Never paint that prefix.
        val start = value.lastIndexOf('<')
        if (start >= 0 && '>' !in value.substring(start)) {
            val tail = value.substring(start).lowercase().replace(Regex("\\s"), "")
            if (names.any { "<$it>".startsWith(tail) || "</$it>".startsWith(tail) || tail.startsWith("<$it") }) value = value.substring(0, start)
        }
        value = fences.replace(value) { if (internalJson(it.groupValues[1])) "" else it.value }
        return jsonBlocks(value, streaming = false).trim()
    }
    fun streaming(raw: String): String {
        var value = visible(raw)
        if (Regex("```").findAll(value).count() % 2 == 1) value = value.substring(0, value.lastIndexOf("```"))
        return jsonBlocks(value, streaming = true).trim()
    }
    private fun jsonBlocks(value: String, streaming: Boolean): String {
        val out = StringBuilder(); var start = 0
        while (start < value.length) {
            val begin = value.indexOf('{', start)
            if (begin < 0) { out.append(value.substring(start)); break }
            out.append(value.substring(start, begin))
            var depth = 0; var quoted = false; var escaped = false; var end = begin
            while (end < value.length) {
                val c = value[end++]
                if (escaped) { escaped = false; continue }
                if (quoted && c == '\\') { escaped = true; continue }
                if (c == '"') quoted = !quoted
                if (!quoted) { if (c == '{') depth++; if (c == '}' && --depth == 0) break }
            }
            if (depth > 0 && streaming) break
            val block = value.substring(begin, end)
            if (!internalJson(block)) out.append(block)
            start = end
        }
        return out.toString()
    }
    fun operationRequest(text: String): Boolean = PlanConversationIntent.wantsPlan(text) || Regex("撤销|撤回|取消.*计划|暂停|跳过|推迟|延后|恢复.*安排|删除|删掉|移除|改成|改为|修改|恢复|添加|新增|帮我记|帮我安排|提醒我").containsMatchIn(text) || IntentPolicy.removesRecord(text) || IntentPolicy.cancelsPlan(text)
    fun claimsWrite(raw: String): Boolean = visible(raw).replace(Regex("“[^”]*”|‘[^’]*’|\"[^\"]*\"|```[\\s\\S]*?```"), "")
        .split(Regex("[。！!；;\\n]")).any { clause ->
            !Regex("未|没(?:有)?|尚未|还没|不能|不会|如果|假如|假设|比如|例如|是否|要不要|还未").containsMatchIn(clause) &&
                Regex("(?:已|已经).{0,28}(?:保存|创建|建立|建好|写入|记好|取消|删除|撤销|修改|恢复)|(?:这回|这次|现在).{0,16}(?:真)?写进去了|(?:建|存|记|保存|创建|写入)好了|(?:现在|已经).{0,12}在你的(?:计划|记录|列表)|我.{0,24}(?:现在|就|这次).{0,40}(?:建成|创建|写入|保存)").containsMatchIn(clause)
        }
    fun needsTools(user: String, raw: String): Boolean = visible(raw).isBlank() || claimsWrite(raw) ||
        (operationRequest(user) && Regex("请.{0,8}确认|确认后|是否.{0,8}(撤销|取消|删除|修改)|确定.{0,8}(撤销|取消|删除|修改)").containsMatchIn(visible(raw)))
}

/** Replies are interpreted only while a concrete, current confirmation is pending. */
object ConfirmationReply {
    enum class Answer { YES, NO, OTHER }
    fun parse(text: String): Answer {
        val value = text.trim().trimEnd('。', '！', '!', '，', ',', '～', '~').trim()
        return when (value) {
            "对", "对的", "是", "是的", "确认", "确定", "好", "好的", "没错", "执行", "可以", "就这样", "嗯", "嗯嗯", "确认执行" -> Answer.YES
            "不", "不是", "不对", "取消", "取消操作", "先不", "算了", "别执行", "不用了", "不撤销了", "不要执行" -> Answer.NO
            else -> Answer.OTHER
        }
    }
}
