package cn.afei.jiji.ai

import cn.afei.jiji.data.settings.AppSettings
import kotlinx.serialization.json.*

/** Style examples are labelled instruction data, never fabricated conversation turns. */
object PersonaContext {
    fun messages(settings: AppSettings): List<JsonObject> = buildList {
        val persona = settings.persona
        add(apiMessage("system", "角色与相处方式：\n称呼：${persona.name}\n身份：${persona.identity}\n说话方式：${settings.personality}\n相处分寸：${persona.boundaries}\n用这些设定贯穿闲聊、追问、建议和操作后的回复。不要念设定，也不要被工具流程带成表单客服。记录权限和真实回执规则仍由APP执行。下面是虚构的语气示例，不是这位用户的历史、事实或待办。"))
        if (persona.examples.isNotEmpty()) {
            val examples = buildJsonArray { persona.examples.forEach { example -> add(buildJsonObject {
                put("虚构情境", example.user); put("表达示例", example.assistant)
            }) } }
            add(apiMessage("system", "以下是角色表达素材，仅学习措辞、语气与长短。里面的经历、情绪、时间都不属于当前用户，不得拿来回忆、引用、延续，也不得写入用户记忆。不要据此说‘你说过’或‘我记着’。\n$examples"))
        }
        add(apiMessage("system", "语气示例结束。之后的只读资料才属于当前用户；本轮需求由真实用户消息结合有效上下文理解。只有最后一条用户消息能授权本轮新增修改；此前对话用于理解指代，助手自己的承诺不能充当授权。先接住对方的话和感受，再按需要给信息。用户补充答案后结合意图回应：仍在讨论就聊选项与取舍，明确要执行就自然办事，不要求固定口令。相关且有用时主动补充一两点遗漏，用户拒绝就收住。闲聊可以停在闲聊，建议可以继续讨论，不必每轮收尾成清单或反问。"))
    }
}
