package cn.afei.jiji.ai

import cn.afei.jiji.data.settings.AppSettings
import kotlinx.serialization.json.*

object BusinessTools {
    val readNames = setOf("query_changes", "query_statistics", "query_reminders", "read_operation_guide")
    val taskNames = setOf("inspect_task", "continue_task")
    private val schemas = Json.parseToJsonElement("""[
      {"type":"function","function":{"name":"query_changes","description":"只读业务修改历史，返回修改前后快照、实际操作时间、操作者和撤销状态。不是程序运行日志。按真实event_id读取完整正文，或按目标/日期分页。快照金额cents为分、weightGrams为克、heightMm为毫米；不能用当前值代替历史值。","parameters":{"type":"object","properties":{"module":{"type":"string"},"target_id":{"type":"string"},"batch_id":{"type":"string"},"event_id":{"type":"string"},"actor":{"type":"string","enum":["用户","AI"]},"from":{"type":"string"},"until":{"type":"string"},"offset":{"type":"integer","minimum":0},"limit":{"type":"integer","minimum":1,"maximum":10},"include_body":{"type":"boolean"},"read_serial":{"type":"integer"}},"required":["module"],"additionalProperties":false}}},
      {"type":"function","function":{"name":"query_statistics","description":"程序对真实完整范围计算统计，不从一页列表心算全部。ledger按日/周/月/分类统计收支；measurement按有效测量次数等权统计均值、首末读数与变化；plan计算已到安排的完成率，跳过/暂停不计分母。返回口径和分页。from/until必须是具体日期。","parameters":{"type":"object","properties":{"module":{"type":"string"},"from":{"type":"string"},"until":{"type":"string"},"group_by":{"type":"string","enum":["total","day","week","month","category"]},"metric":{"type":"string","enum":["weight","fat"]},"target_id":{"type":"string"},"offset":{"type":"integer","minimum":0},"limit":{"type":"integer","minimum":1,"maximum":20},"read_serial":{"type":"integer"}},"required":["module","from","until"],"additionalProperties":false}}},
      {"type":"function","function":{"name":"query_reminders","description":"只读查询提醒记录、系统通知/通知渠道状态、App通知和免打扰设置；不修改开关，不申请权限。alarm_registered表示已登记，delivered只表示App已提交通知，不保证用户看见或听见。没有读取到的状态保持unknown。","parameters":{"type":"object","properties":{"target_id":{"type":"string"},"from":{"type":"string"},"until":{"type":"string"},"offset":{"type":"integer","minimum":0},"limit":{"type":"integer","minimum":1,"maximum":20}},"additionalProperties":false}}},
      {"type":"function","function":{"name":"read_operation_guide","description":"按需读取App操作说明章节；常用相关章节由App自动附带，不用每轮重复读取。说明操作入口、字段、纠正、清空、核对与边界。","parameters":{"type":"object","properties":{"chapter":{"type":"string","enum":["general","health","ledger","plan","note","memory","history"]}},"required":["chapter"],"additionalProperties":false}}},
      {"type":"function","function":{"name":"inspect_task","description":"读取当前活动聊天内一个旧任务的完整目标分页、真实回执关联和程序核对结果。only recheck可重新核对状态；只有程序验证全部达成才更新完成标记，不改变业务记录。先从旧任务索引或原消息取得真实task_id。","parameters":{"type":"object","properties":{"task_id":{"type":"string"},"offset":{"type":"integer","minimum":0},"limit":{"type":"integer","minimum":1,"maximum":20},"goal_id":{"type":"string"},"target_offset":{"type":"integer","minimum":0},"target_limit":{"type":"integer","minimum":1,"maximum":20},"recheck":{"type":"boolean"}},"required":["task_id"],"additionalProperties":false}}},
      {"type":"function","function":{"name":"continue_task","description":"用户明确要求继续一个旧业务任务时，引用当前原话，将程序核对后尚未完成的原目标衔接到本轮；保留已保存回执，不能重复新增或扩大原范围。需先inspect_task、interpret_request声明所需操作，完整权限下使用。不会直接写业务，随后正常提交剩余步骤。","parameters":{"type":"object","properties":{"task_id":{"type":"string"},"source_quote":{"type":"string"}},"required":["task_id","source_quote"],"additionalProperties":false}}}
    ]""").jsonArray

    fun schemasFor(settings: AppSettings): JsonArray = JsonArray(schemas.mapNotNull { schema ->
        val root = schema.jsonObject; val f = root["function"]!!.jsonObject; val name = f["name"]!!.jsonPrimitive.content
        val eligible = when (name) {
            "query_statistics" -> settings.aiModules.intersect(setOf("ledger", "measurement", "plan"))
            "query_changes" -> settings.aiModules - "memory"
            else -> emptySet()
        }
        if (name in setOf("query_changes", "query_statistics") && eligible.isEmpty()) return@mapNotNull null
        if (name == "query_reminders" && settings.aiModules.intersect(setOf("plan", "quota")).isEmpty()) return@mapNotNull null
        if (name == "continue_task" && !settings.fullAccess) return@mapNotNull null
        if (eligible.isEmpty()) schema else {
            val parameters = f["parameters"]!!.jsonObject; val props = parameters["properties"]!!.jsonObject
            JsonObject(root + ("function" to JsonObject(f + ("parameters" to JsonObject(parameters + ("properties" to JsonObject(props +
                ("module" to buildJsonObject { put("type", "string"); put("enum", JsonArray(eligible.sorted().map(::JsonPrimitive))) }))))))))
        }
    })
}
