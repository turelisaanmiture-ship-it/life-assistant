package cn.afei.jiji.ai

import kotlinx.serialization.Serializable
import cn.afei.jiji.data.local.Plan

@Serializable data class KnownDetail(val key: String, val quote: String, val messageId: String, val version: Long)
@Serializable data class AskedDetail(val text: String, val turnId: String)
@Serializable data class GuidanceBrief(val known: List<KnownDetail> = emptyList(), val asked: List<AskedDetail> = emptyList(), val planDraft: List<Plan> = emptyList())

object GuidanceQuestions {
    private val topics = mapOf(
        "goal" to "目标|减脂|增肌|部位|练全身|练什么|重点",
        "experience" to "经验|基础|新手|初学|练过",
        "safety" to "伤|不适|疼|疾病|运动限制",
        "schedule" to "每周|一周|几天|几次|频率|分钟|能安排",
        "equipment" to "器械|哑铃|弹力|徒手|健身房|家里|居家",
    )
    fun collecting(answer: String): List<String> = Regex("[^。！？?\\n]*[？?]|(?:请|麻烦)[^。！？?\\n]*(?:告诉|提供|补充|说明)[^。！？?\\n]*")
        .findAll(answer).map { it.value.trim() }.filter { text ->
            !Regex("觉得|怎么看|接受|担心|合适|愿意试|太累|想先试").containsMatchIn(text) &&
                Regex("多少|几天|几次|多久|有没有|有过|是否|什么|哪些|还是|能安排|告诉|提供|补充|说明|在哪|多大|多重|多高").containsMatchIn(text)
        }.toList()
    fun topics(question: String): Set<String> = topics.filterValues { Regex(it).containsMatchIn(question) }.keys
    fun repeated(question: String, asked: List<AskedDetail>): Boolean {
        fun normalized(text: String) = text.replace(Regex("[\\p{P}\\s]"), "").replace("请", "").replace("一下", "")
        val words = MemoryRecall.terms(question)
        return asked.count { previous -> normalized(previous.text) == normalized(question) ||
            (words.size >= 3 && MemoryRecall.terms(previous.text).let { old -> words.intersect(old).size.toDouble() / (words + old).size.coerceAtLeast(1) } >= .7) } >= 2
    }
}
