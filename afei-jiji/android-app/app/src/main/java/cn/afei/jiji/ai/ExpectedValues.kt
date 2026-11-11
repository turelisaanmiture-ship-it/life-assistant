package cn.afei.jiji.ai

import kotlinx.serialization.json.*
import java.math.BigDecimal
import java.time.LocalTime

/** Compare business values, not a provider's JSON spelling. Text fields remain exact. */
object ExpectedValues {
    private val numbers = setOf("amount", "weight", "fat", "height", "age", "birth_year", "birth_month", "birth_day")
    fun matches(key: String, expected: JsonElement, actual: JsonElement?): Boolean {
        if (actual == null) return false
        if (expected is JsonNull || actual is JsonNull) return expected == actual
        if (key in numbers && expected is JsonPrimitive && actual is JsonPrimitive)
            return runCatching { BigDecimal(expected.content).compareTo(BigDecimal(actual.content)) == 0 }.getOrDefault(false)
        if (key in setOf("clock", "time") && expected is JsonPrimitive && actual is JsonPrimitive)
            return runCatching { LocalTime.parse(expected.content) == LocalTime.parse(actual.content) }.getOrDefault(false)
        if (key == "measured_at" && expected is JsonPrimitive && actual is JsonPrimitive && expected.content.length == 10)
            return expected.content == actual.content.take(10)
        return expected == actual
    }
}
