package cn.afei.jiji.ai

/** Answering a coach's question is not a request to put a draft into the calendar. */
object PlanConversationIntent {
    fun wantsPlan(text: String): Boolean {
        if (Regex("先(?:别|不|聊)|暂时不|不要(?:保存|创建|建|安排)|不用(?:保存|创建)|只是(?:讨论|聊)|还没(?:想好|决定)|先看看|先给.*建议").containsMatchIn(text)) return false
        return Regex("保存|存下|录入|排进|加(?:入|到).{0,8}(?:计划|日程)|(?:创建|建立|新建|建个|建一个).{0,8}(?:计划|目标|安排)|按(?:这个|这套|你说的|上面).{0,8}(?:来|安排|执行|建)|就照.{0,8}(?:来|做|安排)|(?:修改|调整|更新).{0,8}(?:已有|原来|我的|那个).{0,8}计划|直接.{0,8}(?:安排|建计划)").containsMatchIn(text)
    }
}
