package cn.afei.jiji.ai

import kotlinx.serialization.json.*

object ConversationTools {
    const val INDEX = "活动聊天与旧任务索引："
    const val NOTES = "带来源的对话阶段记录："
    const val ROLLOVER = "待衔接的旧交流："
    const val COVERAGE = "本轮上下文覆盖："
    val names = setOf("search_conversation", "read_conversation", "save_conversation_context")
    val schemas = Json.parseToJsonElement("""[
      {"type":"function","function":{"name":"search_conversation","description":"检索当前活动聊天中保留的用户原话，不限于最近消息，不依赖长期记忆开关。先按关键词、主题或日期找出处，未命中可换关键词或按时间缩小范围；不是新操作授权。","parameters":{"type":"object","properties":{"text":{"type":"string"},"from":{"type":"string"},"until":{"type":"string"},"limit":{"type":"integer","minimum":1,"maximum":20}},"required":["text"],"additionalProperties":false}}},
      {"type":"function","function":{"name":"read_conversation","description":"按真实消息ID读取当前聊天原文和相邻交流。长消息用next_offset继续读取，完整核对否定、对象范围和指代；历史助手回复不是业务凭据。也可读取本轮较长原消息。","parameters":{"type":"object","properties":{"message_id":{"type":"string"},"offset":{"type":"integer","minimum":0},"length":{"type":"integer","minimum":1,"maximum":8000},"neighbors":{"type":"integer","minimum":0,"maximum":2}},"required":["message_id"],"additionalProperties":false}}},
      {"type":"function","function":{"name":"save_conversation_context","description":"为当前活动聊天保存带来源的简短阶段索引，用于长对话衔接。保留话题、明确结论和未决事项，不写推理链或新用户事实，不提供执行授权，不改变长期记忆开关。","parameters":{"type":"object","properties":{"topic":{"type":"string","maxLength":100},"summary":{"type":"string","maxLength":2000},"source_message_ids":{"type":"array","items":{"type":"string"},"minItems":1,"maxItems":40}},"required":["topic","summary","source_message_ids"],"additionalProperties":false}}}
    ]""").jsonArray

    const val instructions = "当前聊天可长期保留，近期片段不是全部资料。需要旧话、被指出漏办或不确定指代时，主动search_conversation，再read_conversation读取原文及邻近交流；不要求用户打开长期记忆或重说已有内容。截取片段有next_offset时按需补读。阶段记录只作索引，授权、争议和实际操作回到原文、当前记录和回执。较长讨论结束可save_conversation_context保存来源与未决事项。只说明有证据的未命中或读取范围，不猜用户没说过或系统把请求当讨论。"
}
