package cn.afei.jiji.ai

import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.ConversationTone
import org.junit.Assert.*
import org.junit.Test

class MemoryRecallTest {
    private val now = 1_800_000_000_000L
    private fun memory(id: String, content: String, kind: MemoryKind = MemoryKind.OBSERVATION, ageDays: Int = 0) =
        Memory(newMeta("test", id = id, now = now - ageDays * 86_400_000L), content, kind)

    @Test fun unconfirmedImpressionsAreNeverInjectedAsPersonalFacts() {
        assertTrue(MemoryRecall.select(listOf(memory("guess", "用户爱运动", MemoryKind.UNCONFIRMED)), "运动", now).isEmpty())
    }
    @Test fun lastingFactsStayAvailableAndRelatedEventsDoNotCompeteWithIrrelevantRecentEvents() {
        val rows = listOf(memory("fact", "用户不吃香菜", MemoryKind.FACT, 90), memory("delivery", "昨天跑外卖收入100元"), memory("water", "今天买水5元"))
        assertEquals(listOf("fact", "delivery"), MemoryRecall.select(rows, "跑外卖又赚了50元", now).map { it.meta.id })
        assertEquals(listOf("fact"), MemoryRecall.select(rows, "在吗", now).map { it.meta.id })
    }
    @Test fun olderEventsFadeWithoutDeletingFactsOrTheUnderlyingMemories() {
        val old = memory("old", "跑外卖收入100元", ageDays = 90)
        val fresh = memory("fresh", "跑外卖收入100元")
        assertEquals(listOf("fresh", "old"), MemoryRecall.select(listOf(old, fresh), "跑外卖", now).map { it.meta.id })
        assertEquals("跑外卖收入100元", old.content)
    }
    @Test fun singleChineseCharacterDoesNotRecallUnrelatedLongerWordsAndBudgetIsBounded() {
        val rows = (0..15).map { memory("$it", "我在车站".repeat(190), MemoryKind.FACT) }
        val result = MemoryRecall.select(rows, "车", now)
        assertTrue(result.size <= 6); assertTrue(result.sumOf { it.content.length } <= 4000)
        assertTrue(MemoryRecall.select(listOf(memory("station", "昨天在车站买水")), "车", now).isEmpty())
    }
    @Test fun conversationalToneReturnsTowardNeutralWithElapsedTime() {
        val tone = ConversationTone("cheerful", 80, "user", 1, "epoch", 1, now)
        assertEquals(80, tone.strength(now)); assertEquals(40, tone.strength(now + 3 * 3_600_000L))
        assertTrue(tone.strength(now + 12 * 3_600_000L) < 15)
        assertEquals(80, tone.strength(now - 1000))
    }
    @Test fun dottedTimeSupplementIsRecognizedWithoutTreatingDecimalWeightAsAClock() {
        assertTrue(IntentPolicy.hasExplicitClock("12.55")); assertTrue(IntentPolicy.hasExplicitClock("时间是12.55"))
        assertTrue(IntentPolicy.isTimeSupplement("就按现在")); assertFalse(IntentPolicy.hasExplicitClock("体重80.55公斤"))
        assertFalse(IntentPolicy.hasExplicitClock("体脂12.55")); assertFalse(IntentPolicy.isTimeSupplement("25.70"))
    }
}
