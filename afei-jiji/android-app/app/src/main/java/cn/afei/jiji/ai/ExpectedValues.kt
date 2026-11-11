package cn.afei.jiji.ai

import kotlinx.serialization.json.*
import java.math.BigDecimal
import java.time.LocalTime

/** Compare business values, not a provider's JSON spelling. Text fields remain exact. */
object ExpectedValues {
    fun label(key: String): String = mapOf("weight" to "体重", "fat" to "体脂", "height" to "身高", "age" to "年龄", "birthday" to "生日", "age_as_of" to "年龄提供日期", "clock" to "安排时分", "time" to "发生时分", "measured_at" to "测量日期时间", "amount" to "金额", "body" to "字条正文", "title" to "内容", "start_date" to "开始日期", "end_date" to "结束日期", "done" to "完成情况", "state" to "状态", "categories" to "适用分类", "category_limits" to "分类限额", "period" to "配额周期", "remind" to "提醒开关")[key] ?: "要求的记录内容"
    private val numbers = setOf("amount", "weight", "fat", "height", "age", "birth_year", "birth_month", "birth_day")
    fun matches(key: String, expected: JsonElement, actual: JsonElement?): Boolean {
        if (actual == null) return false
        if (expected is JsonNull || actual is JsonNull) return expected == actual
        if (key in setOf("categories", "category_limits")) return runCatching {
            QuotaInput.expected(buildJsonObject { put(key, expected) })[key] == QuotaInput.expected(buildJsonObject { put(key, actual) })[key]
        }.getOrDefault(false)
        if (key in numbers && expected is JsonPrimitive && actual is JsonPrimitive)
            return runCatching { BigDecimal(expected.content).compareTo(BigDecimal(actual.content)) == 0 }.getOrDefault(false)
        if (key in setOf("clock", "time") && expected is JsonPrimitive && actual is JsonPrimitive)
            return runCatching { LocalTime.parse(expected.content) == LocalTime.parse(actual.content) }.getOrDefault(false)
        if (key == "measured_at" && expected is JsonPrimitive && actual is JsonPrimitive && expected.content.length == 10)
            return expected.content == actual.content.take(10)
        return expected == actual
    }
}
