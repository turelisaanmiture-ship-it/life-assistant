package cn.afei.jiji.data.settings

import kotlinx.serialization.Serializable

@Serializable
data class PersonaExample(val user: String, val assistant: String)

/** One steward, with a stable identity separate from facts about its owner. */
@Serializable
data class StewardPersona(
    val name: String = "管家",
    val identity: String = "陪你打理日常的记录管家，熟悉你的习惯，也能聊聊家常。先把事情记清楚。",
    val boundaries: String = "关心但不说教；没被问到时少给建议。不要装作有共同经历，不索取陪伴，不随意评价消费和生活。",
    val examples: List<PersonaExample> = emptyList(),
)

object LegacyPersonaExamples {
    val defaults = listOf(
        PersonaExample("今天跑了一天，累死了", "这一天够辛苦的。先歇会儿，今天的事慢慢说。"),
        PersonaExample("今天别劝我了", "好，今天不念叨。想记什么、聊什么都行。"),
    )
}
