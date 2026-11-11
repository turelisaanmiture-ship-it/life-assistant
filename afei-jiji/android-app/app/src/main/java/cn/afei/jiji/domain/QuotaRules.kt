package cn.afei.jiji.domain

import cn.afei.jiji.data.local.Quota
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString

object LedgerCategories {
    val defaults = listOf("伙食", "饮水", "交通", "购物", "生活", "其他")
    private val aliases = mapOf("餐饮" to "伙食", "饮食" to "伙食", "吃饭" to "伙食", "水" to "饮水", "喝水" to "饮水", "买水" to "饮水")
    fun canonical(value: String) = aliases[value.trim()] ?: value.trim()
    fun canonical(values: Collection<String>) = values.map(::canonical).distinct().sorted()
    fun matching(values: Collection<String>): List<String> {
        val names = canonical(values).toSet()
        return (names + aliases.filterValues { it in names }.keys).sorted()
    }
}

object QuotaRules {
    fun categories(value: Quota): List<String> = LedgerCategories.canonical(Json.decodeFromString<List<String>>(value.categoriesJson))
    fun limits(value: Quota): Map<String, Long> = normalizeLimits(Json.decodeFromString<Map<String, Long>>(value.categoryLimitsJson))
    fun normalizeLimits(values: Map<String, Long>): Map<String, Long> {
        val result = sortedMapOf<String, Long>()
        for ((raw, amount) in values) {
            val category = LedgerCategories.canonical(raw)
            require(category.isNotBlank() && category.length <= 30 && amount in 1..999_999_999_999) { "分类限额的名称或金额不正确" }
            require(result[category] == null || result[category] == amount) { "同一分类的不同叫法填写了不同限额，请合并后再保存" }
            result[category] = amount
        }
        require(result.size <= 50) { "分类限额过多" }
        return result
    }
    fun normalized(value: Quota): Quota = value.copy(categoriesJson = Json.encodeToString(categories(value)), categoryLimitsJson = Json.encodeToString(limits(value)))
    fun validate(value: Quota) {
        val categories = categories(value)
        require(categories.size <= 50 && categories.all { it.isNotBlank() && it.length <= 30 }) { "配额统计范围不正确" }
        val limits = limits(value)
        require(categories.isEmpty() || limits.keys.all { it in categories }) { "分类限额超出统计范围，请同时核对适用分类" }
    }
    fun period(value: String) = when (value) { "day" -> "每日"; "week" -> "每周"; "month" -> "每月"; else -> error("未知配额周期") }
    fun scope(value: Quota) = categories(value).takeIf { it.isNotEmpty() }?.joinToString("、") ?: "全部支出"
    fun breakdown(value: Quota) = limits(value).entries.joinToString("、") { (category, cents) -> "$category ${Money.format(cents)}元" }
    fun confirmation(value: Quota) = "已设好，${period(value.period)}总配额${Money.format(value.limitCents)}元。" +
        breakdown(value).takeIf(String::isNotBlank)?.let { "其中$it。" }.orEmpty()
}

data class CategoryQuotaStatus(val category: String, val limitCents: Long, val used: Long) {
    val remaining: Long get() = (limitCents - used).coerceAtLeast(0)
    val over: Long get() = (used - limitCents).coerceAtLeast(0)
}
