package cn.afei.jiji.ai

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class AssistantTextTest {
    private val metadata = "<result>\n{\"摘要\":[\"对\"],\"意图\":\"撤销计划\",\"状态\":\"待确认\",\"影响\":\"计划1条\"}\n</result>"

    @Test fun screenshotMetadataAndReasoningBlocksNeverAppearInAssistantProse() {
        assertEquals("收到。", AssistantText.visible("收到。\n\n$metadata"))
        assertEquals("可以了。", AssistantText.visible("<think>私密推理</think><analysis>内部计划</analysis>可以了。"))
        assertEquals("", AssistantText.visible("<RESULT>未闭合内部结果"))
        assertEquals("前面\n后面", AssistantText.visible("前面\n<tool_call>{}</tool_call>后面"))
    }
    @Test fun everyStreamingPrefixOfReservedBlocksIsHiddenIncludingSplitOpeningTags() {
        for (tag in listOf("result", "think", "analysis", "tool_call", "function_call")) {
            val block = "<$tag>不可展示的思考或代码</$tag>"
            for (size in 1..block.length) assertEquals("tag=$tag size=$size", "正常回答。", AssistantText.streaming("正常回答。\n" + block.take(size)))
        }
    }
    @Test fun toolJsonIsNotAnAnswerOrAnExecutableCommand() {
        val raw = """{"actions":[{"op":"delete","module":"plan","id":"x"}]}"""
        for (size in 1..raw.length) assertEquals("size=$size", "", AssistantText.streaming(raw.take(size)))
        assertEquals("完成回复。", AssistantText.visible("完成回复。\n" + """{"摘要":["对"],"意图":"撤销","状态":"待确认"}"""))
        assertEquals("", AssistantText.visible("```json\n$raw\n```"))
    }
    @Test fun legitimateJsonAndCodeRemainAvailableAndUserDataIsNotRewritten() {
        val json = """{"今天的计划":"散步","time":"10:00"}"""
        assertEquals(json, AssistantText.visible(json))
        val code = "```kotlin\nprintln(\"hello\")\n```"
        assertEquals(code, AssistantText.visible(code))
        assertEquals("正文中用 <div> 表示容器。", AssistantText.visible("正文中用 <div> 表示容器。"))
    }
    @Test fun shortConfirmationsRequireAnExactAnswerNotAnAccidentalSubstring() {
        for (yes in listOf("对", "对。", "确认", "好的！", "是的", "可以", "嗯嗯")) assertEquals(ConfirmationReply.Answer.YES, ConfirmationReply.parse(yes))
        for (no in listOf("不对", "不是", "算了", "取消操作", "不用了")) assertEquals(ConfirmationReply.Answer.NO, ConfirmationReply.parse(no))
        for (other in listOf("对吗", "对？", "好的但是别删除", "修改那个计划", "不对，改成11点")) assertEquals(ConfirmationReply.Answer.OTHER, ConfirmationReply.parse(other))
    }
    @Test fun cancelingAPlanAndReversingItsDailyCompletionAreDifferentIntents() {
        assertTrue(IntentPolicy.cancelsPlan("撤销那个计划"))
        assertTrue(IntentPolicy.cancelsPlan("取消每日喝水计划"))
        assertFalse(IntentPolicy.cancelsPlan("取消这个计划今天的完成"))
        assertFalse(IntentPolicy.cancelsPlan("撤销刚刚的打卡进度"))
    }
    @Test fun everydayPlanRemovalWordsWorkWithoutTurningNegationIntoPermission() {
        for (text in listOf("全部的计划都回收吧", "所有计划都取消", "你都把我都撤回吧", "那两条都不要了", "这整套计划不要了")) assertTrue(text, IntentPolicy.cancelsPlan(text))
        for (text in listOf("不要回收全部计划", "别把计划删掉", "先不撤回计划", "取消这个计划今天的完成", "所有计划今天的打卡取消")) assertFalse(text, IntentPolicy.cancelsPlan(text))
        assertTrue(IntentPolicy.cancelsAllPlans("全部的计划都回收吧"))
        assertFalse(IntentPolicy.cancelsAllPlans("那两条都回收吧"))
        assertFalse(IntentPolicy.cancelsAllPlans("不要回收全部计划"))
        assertFalse(IntentPolicy.cancelsPlan("撤销刚才那次回收操作"))
        assertFalse(IntentPolicy.cancelsAllPlans("所有计划不要动，删除那条字条"))
    }
    @Test fun reasoningContentIsNeverMixedWithTheProviderContentChannel() {
        val stream = StreamAssembler(Json)
        stream.accept("""{"choices":[{"delta":{"reasoning_content":"secret thinking","content":"好。"},"finish_reason":"stop"}]}""")
        stream.accept("[DONE]")
        assertEquals("好。", stream.result().text)
    }
    @Test fun fakeCreationClaimsAreRejectedEvenWhenTheUserIsOnlyAskingWhyNothingWasSaved() {
        for (text in listOf("已经按你的要求建好了。", "这回真写进去了，健身计划现在在你的计划列表里。", "计划已经创建好了。")) assertTrue(text, AssistantText.needsTools("你没有记啊。", text))
        for (text in listOf("还没有保存。", "如果已经创建，可以在计划页查看。", "你可以先讨论，再决定是否保存。")) assertFalse(text, AssistantText.claimsWrite(text))
    }
}
