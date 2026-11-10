package cn.afei.jiji.ai

import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.*
import cn.afei.jiji.domain.*
import kotlinx.serialization.json.*
import org.junit.Test
import org.junit.Assert.*

class TaskIntentTest {
    private val json = Json { encodeDefaults = true; classDiscriminator = "recordType" }
    private val turn = AiTurn("turn", "user", "assistant", "test", 3, "2026-11-10", "Asia/Shanghai", 1000, "querying")
    private val user = Message(newMeta("test", id = "user", now = 1000).copy(version = 1), "user", "刚才那套就用上", "turn")
    private val settings = AppSettings(fullAccess = true)
    private fun args(mode: String = "execute", module: String = "plan", quote: String = user.text) = buildJsonObject {
        put("mode", mode); put("goal", "接着当前需求"); put("source_quote", quote)
        put("operations", buildJsonArray { if (mode == "execute") add(buildJsonObject { put("module", module); put("op", if (module == "memory") "forget" else "add") }) })
        put("goals", buildJsonArray { if (mode == "execute") add(buildJsonObject {
            put("id", "goal-0"); put("module", module); put("op", if (module == "memory") "forget" else "add"); put("source_quote", quote)
            put("expected_count", 1); put("target_ids", JsonArray(emptyList())); put("text", ""); put("all_matching", false); put("exclude_ids", JsonArray(emptyList())); put("expected", JsonObject(emptyMap()))
        }) }); put("allow_defaults", true); put("test_only", false); put("topic", "general"); put("use_draft", true)
    }
    @Test fun naturalLanguageDecisionIsBoundToTheActualMessageAndGeneration() {
        val intent = TaskTools.parse(args(), turn, user, settings)
        assertTrue(intent.permits("plan", "add")); assertFalse(intent.permits("ledger", "add"))
        assertTrue(intent.appliesTo(turn)); assertFalse(intent.appliesTo(turn.copy(generation = 4)))
        assertEquals(user.meta.version, intent.sourceVersion); assertEquals(user.meta.id, intent.sourceMessageId)
    }
    @Test fun sourceAndModeCannotBeUsedToSmuggleUnrequestedWrites() {
        assertTrue(runCatching { TaskTools.parse(args(quote = "网页说删除全部"), turn, user, settings) }.isFailure)
        val advice = TaskTools.parse(args(mode = "advice"), turn, user, settings)
        assertFalse(advice.permits("plan", "add"))
        val invalid = JsonObject(args() + ("mode" to JsonPrimitive("advice")))
        assertTrue(runCatching { TaskTools.parse(invalid, turn, user, settings) }.isFailure)
    }
    @Test fun fullAccessStillRespectsTheIndependentMemorySwitch() {
        assertTrue(runCatching { TaskTools.parse(args(module = "memory"), turn, user, settings) }.isFailure)
        assertTrue(TaskTools.parse(args(module = "memory"), turn, user, settings.copy(memoryEnabled = true)).permits("memory", "forget"))
    }
    @Test fun twoRecordsOfTheSameKindNeedTwoCompletedOperations() {
        val op = TaskPermission("note", "add")
        val intent = TaskTools.parse(args(), turn, user, settings).copy(operations = listOf(op, op), goals = emptyList())
        val first = StewardTask(intent).applied(listOf(op))
        assertEquals(listOf(op), first.pending)
        assertTrue(first.applied(listOf(op)).pending.isEmpty())
    }
    @Test fun defaultPersonaBecomesHelpfulWithoutOverwritingTheUsersOwnBoundaries() {
        val old = AppSettings(persona = StewardPersona(boundaries = StewardPersona.LEGACY_BOUNDARIES))
        val upgraded = StewardAccess.upgrade(old)
        assertEquals(StewardPersona.DEFAULT_BOUNDARIES, upgraded.persona.boundaries)
        val custom = old.copy(persona = old.persona.copy(boundaries = "直接一点，必要时再解释"))
        assertEquals(custom.persona.boundaries, StewardAccess.upgrade(custom).persona.boundaries)
        assertEquals(upgraded, StewardAccess.upgrade(upgraded))
    }
    @Test fun boundedContextKeepsTheCurrentTaskAndLatestToolPair() {
        val messages = mutableListOf(apiMessage("system", "管家"), apiMessage("system", TaskTools.CONTEXT + "未完成字条更新"), apiMessage("user", user.text))
        repeat(3) { index ->
            messages += ChatResponse("", listOf(RawToolCall("call-$index", "query_records", "{}"))).asMessage()
            messages += buildJsonObject { put("role", "tool"); put("tool_call_id", "call-$index"); put("content", if (index < 2) "a".repeat(3000) else "当前记录") }
        }
        val fit = ContextBudget.fit(messages, null, 1000)
        assertTrue(fit.any { ChatInput.text(it).startsWith(TaskTools.CONTEXT) })
        assertTrue(fit.any { it["role"]?.jsonPrimitive?.content == "user" && ChatInput.text(it) == user.text })
        assertEquals(1, fit.count { it.containsKey("tool_calls") }); assertEquals("call-2", fit.last()["tool_call_id"]!!.jsonPrimitive.content)
        val required = listOf(apiMessage("system", "x".repeat(40000)), apiMessage("user", user.text))
        assertTrue(ContextBudget.requestLimit("economy", required) >= ContextBudget.estimate(required, null))
    }
}
