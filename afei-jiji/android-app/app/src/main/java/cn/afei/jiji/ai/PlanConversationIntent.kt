package cn.afei.jiji.ai

/** Answering a coach's question is not a request to put a draft into the calendar. */
object PlanConversationIntent {
    fun wantsPlan(text: String): Boolean {
        if (Regex("没(?:有)?(?:记|保存|创建|创造|建好|写入)").containsMatchIn(text) && !Regex("开始(?:创建|创造)|(?:请|帮我|给我|现在|直接).{0,6}(?:创建|创造|建立|建个|安排)").containsMatchIn(text)) return false
        if (Regex("先(?:别|不|聊)|暂时不|(?:不要|别|不用|不必|暂不)(?:再|现在|给我)?(?:保存|创建|创造|建|安排|开始计划)|只是(?:讨论|聊)|还没(?:想好|决定)|先看看|先给.*建议|(?:如果|假如|假设|要是).{0,12}(?:创建|建立|保存).{0,8}计划").containsMatchIn(text)) return false
        return Regex("保存|存下|录入|排进|加(?:入|到).{0,8}(?:计划|日程)|(?:创建|创造|建立|新建|建个|建一个|搞一个|弄一个|做一个|设计一个).{0,8}(?:计划|目标|安排)|(?:开始|启动|执行).{0,6}(?:这个|这套|那个)?(?:计划|安排)|(?:计划|安排).{0,6}(?:开始创建|开始创造)|按(?:这个|这套|你说的|上面).{0,8}(?:来|安排|执行|建)|就照.{0,8}(?:来|做|安排)|(?:修改|调整|更新).{0,8}(?:已有|原来|我的|那个).{0,8}计划|直接.{0,8}(?:安排|建计划|开始创建|开始创造)").containsMatchIn(text)
    }
    fun allowsAssumptions(text: String) = wantsPlan(text) && Regex("自动补全|自行补全|自己补全|随便|不用问|不需要问|别问|不要问|不追问").containsMatchIn(text)
    fun testOnly(text: String) = Regex("实验|测试|试用").containsMatchIn(text)
    fun checksExecution(text: String) = !Regex("另一个|另一套|再建|新建|重新创建|重新建").containsMatchIn(text) &&
        Regex("没(?:有)?(?:记|存|保存|建|创建|创造|写)|没看到.{0,8}(?:计划|安排)|(?:计划|安排).{0,8}(?:在哪|找不到)|直接开始计划").containsMatchIn(text)
    fun newSubject(text: String) = wantsPlan(text) && !Regex("这个|这套|那个|上面|按你|照你").containsMatchIn(text) &&
        Regex("(?:创建|建立|新建|建个|建一个|搞一个|弄一个|做一个|设计一个).{1,20}(?:计划|目标|安排)").containsMatchIn(text)
    fun referenceSubject(text: String): String {
        val words = listOf("你", "我", "它", "那个", "这个", "这套", "刚才", "刚刚", "这次", "这回", "还是", "但是", "怎么", "并", "也", "还", "都", "没有", "没", "记下", "记", "保存", "存下", "创建", "创造", "建立", "建好", "建", "写入", "写", "计划", "安排", "开始", "直接", "成功", "完成", "好了", "了", "啊", "呀", "呢", "吗", "吧", "在哪", "找不到", "看到", "ok")
        return text.replace(Regex("[\\p{P}\\s]"), "").replace(Regex(words.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }, RegexOption.IGNORE_CASE), "")
    }
}
