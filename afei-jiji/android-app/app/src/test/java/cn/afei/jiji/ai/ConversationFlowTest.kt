package cn.afei.jiji.ai

import cn.afei.jiji.data.settings.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ConversationFlowTest {
    @Test fun fullAccessIsExplicitAndIndependentFromSmartAndMemory() {
        val old = Json.decodeFromString<AppSettings>("{}")
        assertFalse(old.fullAccess); assertEquals("economy", old.contextMode)
        val limited = old.copy(allowedModules = setOf("note"), stewardControlVersion = 1)
        val full = limited.copy(fullAccess = true)
        assertEquals(StewardAccess.modules - "memory", full.aiModules)
        assertFalse(full.memoryActive); assertEquals("economy", full.contextMode)
        assertTrue(full.copy(memoryEnabled = true).memoryActive)
        assertEquals(setOf("note"), full.copy(fullAccess = false).aiModules)
        assertTrue(Json.decodeFromString<AppSettings>(Json.encodeToString(full)).fullAccess)
    }
    @Test fun memoryIsOptInForNewAndOlderSettingsWhileBusinessRecordsStayAvailable() {
        val fresh = AppSettings()
        val old = kotlinx.serialization.json.Json.decodeFromString<AppSettings>("{}")
        assertFalse(fresh.memoryActive); assertFalse(old.memoryActive)
        assertTrue("ledger" in fresh.aiModules); assertFalse("memory" in fresh.aiModules)
        assertTrue(fresh.copy(memoryEnabled = true).memoryActive)
        assertFalse(fresh.copy(memoryEnabled = true, allowedModules = setOf("ledger")).memoryActive)
    }
    @Test fun answeringQuestionsOrDiscussingADraftDoesNotAuthorizeCalendarChanges() {
        listOf("一周四天，没有旧伤", "对", "先给个建议", "我想健身", "这个有点累，先聊聊", "先别保存，调整一下", "不要创建计划").forEach { assertFalse(it, PlanConversationIntent.wantsPlan(it)) }
        listOf("按这个来", "把这套训练保存到计划", "帮我创建一个训练计划", "直接安排吧", "就照你说的安排").forEach { assertTrue(it, PlanConversationIntent.wantsPlan(it)) }
    }
    @Test fun usefulToolRequestsContinueWellPastTheOldEightRoundWall() {
        val value = ToolLoopProgress()
        repeat(100) { index -> assertFalse(value.stalled(listOf(RawToolCall("call-$index", "query_records", "{\"module\":\"note\",\"text\":\"topic-$index\"}")))) }
    }
    @Test fun screenshotCreationAndSpeechSynonymsWorkWithoutTreatingNegationAsPermission() {
        for (text in listOf("你帮我随便搞一个健身计划，我用于做个实验测试，你直接自动补全吧，你不需要问我任何问题。", "OKOK直接开始计划。", "也没有创造计划开始创造。")) assertTrue(text, PlanConversationIntent.wantsPlan(text))
        for (text in listOf("别创建计划", "不要开始计划", "如果创建计划会怎么样", "只是讨论，不要保存", "一周四天，没有旧伤")) assertFalse(text, PlanConversationIntent.wantsPlan(text))
        assertTrue(PlanConversationIntent.checksExecution("你没有记啊。")); assertFalse(PlanConversationIntent.checksExecution("再建另一个计划"))
    }
    @Test fun equivalentArgumentsAndRepeatedCyclesAreDetectedWithoutATotalTurnLimit() {
        val one = RawToolCall("a", "query_records", """{"module":"note","text":"旧记录"}""")
        val same = one.copy(id = "b", arguments = """{"text":"旧记录","module":"note"}""")
        val value = ToolLoopProgress()
        assertFalse(value.stalled(listOf(one))); assertFalse(value.stalled(listOf(same))); assertTrue(value.stalled(listOf(one)))
        value.changed(); assertFalse(value.stalled(listOf(one)))
        val cycle = ToolLoopProgress(); val two = one.copy(arguments = """{"module":"note","text":"另一个"}""")
        repeat(2) { assertFalse(cycle.stalled(listOf(one))); assertFalse(cycle.stalled(listOf(two))) }
        assertFalse(cycle.stalled(listOf(one))); assertTrue(cycle.stalled(listOf(two)))
    }
    @Test fun feedbackIsConversationRatherThanAnUnansweredFormField() {
        assertTrue(GuidanceQuestions.collecting("每周四天这样安排，你觉得会太累吗？").isEmpty())
        val questions = GuidanceQuestions.collecting("一周能安排几天？家里有哪些器械？")
        assertEquals(2, questions.size); assertTrue(GuidanceQuestions.topics(questions.first()).contains("schedule"))
        assertTrue(GuidanceQuestions.repeated(questions.first(), listOf(AskedDetail(questions.first(), "one"), AskedDetail(questions.first(), "two"))))
    }
    @Test fun personaExamplesRemainStyleInstructionsWithoutFabricatingConversationTurns() {
        val settings = AppSettings(persona = StewardPersona(name = "阿飞", examples = listOf(PersonaExample("虚构示例", "轻松一点"))), personality = "坦率自然")
        val messages = PersonaContext.messages(settings)
        assertEquals(listOf("system", "system", "system"), messages.map { it["role"]!!.jsonPrimitive.content })
        assertTrue(messages[1]["content"]!!.jsonPrimitive.content.contains("虚构情境"))
        assertTrue(messages[1]["content"]!!.jsonPrimitive.content.contains("不得拿来回忆"))
        assertTrue(messages.first()["content"]!!.jsonPrimitive.content.contains("坦率自然"))
        assertTrue(messages.last()["content"]!!.jsonPrimitive.content.contains("只有最后一条用户消息"))
    }
    @Test fun defaultPersonaExamplesAreRemovedOnceWithoutErasingCustomExamplesOrPermissions() {
        val previous = AppSettings(persona = StewardPersona(examples = LegacyPersonaExamples.defaults), allowedModules = setOf("ledger"), stewardControlVersion = 1)
        val migrated = StewardAccess.upgrade(previous)
        assertTrue(migrated.persona.examples.isEmpty()); assertEquals(1, migrated.personaExamplesVersion)
        assertEquals(setOf("ledger"), migrated.allowedModules)
        val custom = listOf(PersonaExample("虚构的打招呼", "早呀"))
        assertEquals(custom, StewardAccess.upgrade(previous.copy(persona = previous.persona.copy(examples = custom))).persona.examples)
        assertEquals(LegacyPersonaExamples.defaults, StewardAccess.upgrade(migrated.copy(persona = migrated.persona.copy(examples = LegacyPersonaExamples.defaults))).persona.examples)
    }
}
