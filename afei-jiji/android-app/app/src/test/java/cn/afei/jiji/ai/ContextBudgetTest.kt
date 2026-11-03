package cn.afei.jiji.ai

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ContextBudgetTest {
    @Test fun providerOverflowKeepsCurrentInputAndTheLatestCompleteToolExchange() {
        val current = apiMessage("user", ContextBudget.HISTORY + "这是我本轮的原话")
        val rules = apiMessage("system", "记录规则")
        val first = ChatResponse("", listOf(RawToolCall("first", "query_records", "{}"))).asMessage()
        val last = ChatResponse("", listOf(RawToolCall("last", "query_records", "{}"))).asMessage()
        fun result(id: String) = buildJsonObject { put("role", "tool"); put("tool_call_id", id); put("content", "真实查询结果") }
        val lastResult = result("last")
        val original = listOf(rules, apiMessage("system", ContextBudget.HISTORY + "旧背景"), current, first, result("first"), last, lastResult)
        assertEquals(listOf(rules, current, last, lastResult), ContextBudget.afterOverflow(original))
        assertEquals(listOf(current), ContextBudget.fit(listOf(current), null, 1000))
    }

    @Test fun fittingDropsWholeOldExchangesAndKeepsTheCurrentUserAndToolPair() {
        val call = ChatResponse("", listOf(RawToolCall("call", "query_records", "{}"))).asMessage()
        val result = buildJsonObject { put("role", "tool"); put("tool_call_id", "call"); put("content", "本次查询的真实结果") }
        val required = listOf(apiMessage("system", "记录规则"), apiMessage("user", "今天花了多少"), call, result)
        val optional = listOf(apiMessage("system", ContextBudget.HISTORY + "早先一整轮".repeat(100)), apiMessage("system", ContextBudget.MEMORY + "过去的兴趣".repeat(50)), apiMessage("system", ContextBudget.FOCUS + "定位背景".repeat(100)))
        val schemas = buildJsonArray { add("tool definitions") }
        val input = required.take(1) + optional + required.drop(1)
        val cap = ContextBudget.estimate(required, schemas) + 10
        val fitted = ContextBudget.fit(input, schemas, cap)
        assertEquals(required, fitted)
        assertTrue(ContextBudget.estimate(fitted, schemas) <= cap)
        assertEquals(7, input.size)
    }
    @Test fun anOversizedCurrentRequestIsRejectedWithoutTruncatingItsMeaningOrToolArguments() {
        val original = listOf(apiMessage("user", "每一笔金额都要完整".repeat(300)))
        assertTrue(runCatching { ContextBudget.fit(original, null, 100) }.isFailure)
        assertTrue(original.single()["content"]!!.jsonPrimitive.content.endsWith("每一笔金额都要完整"))
    }
}
