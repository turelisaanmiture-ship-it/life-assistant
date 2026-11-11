package cn.afei.jiji.ai

import cn.afei.jiji.data.local.*
import cn.afei.jiji.domain.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.math.BigDecimal
import java.math.RoundingMode

object QuotaInput {
    private fun cents(value: JsonElement) = Money.parse(BigDecimal(value.jsonPrimitive.content).setScale(2, RoundingMode.UNNECESSARY).toPlainString())
    fun record(meta: RecordMeta, previous: Quota?, data: JsonObject): Quota {
        val patch = FieldPatch(data, setOf("category_limits"))
        val suppliedLimits = patch.has("category_limits")
        val limits = if (!suppliedLimits) previous?.let(QuotaRules::limits).orEmpty() else
            QuotaRules.normalizeLimits(data["category_limits"]?.takeUnless { it is JsonNull }?.jsonObject?.mapValues { cents(it.value) }.orEmpty())
        val amount = data["amount"]?.let(::cents)
            ?: if (suppliedLimits && limits.isNotEmpty()) limits.values.sum().also { require(it in 1..999_999_999_999) { "分类限额合计超出范围" } }
            else previous?.limitCents ?: error("限额尚未明确")
        val categories = data["categories"]?.jsonArray?.map { it.jsonPrimitive.content }
            ?: previous?.let(QuotaRules::categories) ?: limits.keys.toList()
        return QuotaRules.normalized(Quota(meta, data["period"]?.jsonPrimitive?.content ?: previous?.period ?: "day", amount,
            Json.encodeToString(categories), data["remind"]?.jsonPrimitive?.booleanOrNull ?: previous?.remind ?: false, Json.encodeToString(limits)))
    }

    fun expected(value: JsonObject): JsonObject {
        require(value.keys.all { it in setOf("amount", "categories", "category_limits", "period", "remind") }) { "配额核对使用amount、period、categories、category_limits、remind，请修正字段名后再保存" }
        return JsonObject(value.mapValues { (key, v) -> when (key) {
            "categories" -> JsonArray(LedgerCategories.canonical(v.jsonArray.map { it.jsonPrimitive.content }).map(::JsonPrimitive))
            "category_limits" -> JsonObject(QuotaRules.normalizeLimits(v.jsonObject.mapValues { cents(it.value) }).mapValues { JsonPrimitive(Money.format(it.value)) })
            "amount" -> JsonPrimitive(Money.format(cents(v)))
            else -> v
        } })
    }
    fun differences(expected: JsonObject, actual: JsonObject, actualLabel: String = "当前"): List<String> {
        fun display(key: String, value: JsonElement?): String = when {
            value == null || value is JsonNull -> "未提供"
            key == "amount" -> "¥" + runCatching { Money.format(cents(value)) }.getOrDefault(value.toString())
            key == "categories" -> runCatching { LedgerCategories.canonical(value.jsonArray.map { it.jsonPrimitive.content }).joinToString("、").ifBlank { "全部支出" } }.getOrDefault("分类不正确")
            key == "category_limits" -> runCatching { value.jsonObject.entries.joinToString("、") { "${LedgerCategories.canonical(it.key)} ¥${Money.format(cents(it.value))}" }.ifBlank { "未设置分项限额" } }.getOrDefault("分项限额不正确")
            key == "period" -> runCatching { QuotaRules.period(value.jsonPrimitive.content) }.getOrDefault("周期不正确")
            key == "remind" -> if (value.jsonPrimitive.booleanOrNull == true) "开启" else "关闭"
            else -> "字段不支持"
        }
        return expected.filter { (key, value) -> !ExpectedValues.matches(key, value, actual[key]) }.map { (key, value) ->
            "${if (key == "amount") "总配额" else ExpectedValues.label(key)}要求${display(key, value)}，$actualLabel${display(key, actual[key])}"
        }
    }
}
