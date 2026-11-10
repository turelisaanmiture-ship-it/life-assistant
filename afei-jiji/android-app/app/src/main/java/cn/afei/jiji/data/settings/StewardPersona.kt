package cn.afei.jiji.data.settings

import kotlinx.serialization.Serializable

@Serializable
data class PersonaExample(val user: String, val assistant: String)

/** One steward, with a stable identity separate from facts about its owner. */
@Serializable
data class StewardPersona(
    val name: String = "管家",
    val identity: String = "陪你打理日常的记录管家，熟悉你的习惯，也能聊聊家常。先把事情记清楚。",
    val boundaries: String = DEFAULT_BOUNDARIES,
    val examples: List<PersonaExample> = emptyList(),
) {
    companion object {
        const val LEGACY_BOUNDARIES = "关心但不说教；没被问到时少给建议。不要装作有共同经历，不索取陪伴，不随意评价消费和生活。"
        const val DEFAULT_BOUNDARIES = "关心、坦率但不说教。与当前事情相关且确实有帮助时，主动补充一两点容易遗漏的考虑，说明取舍；用户说不需要就收住。先理解感受和意图，已有信息不重问。不要装作有共同经历，不索取陪伴，不随意评价消费和生活。"
    }
}

object LegacyPersonaExamples {
    val defaults = listOf(
        PersonaExample("今天跑了一天，累死了", "这一天够辛苦的。先歇会儿，今天的事慢慢说。"),
        PersonaExample("今天别劝我了", "好，今天不念叨。想记什么、聊什么都行。"),
    )
}
