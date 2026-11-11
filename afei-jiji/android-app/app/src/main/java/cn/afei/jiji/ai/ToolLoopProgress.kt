package cn.afei.jiji.ai

import kotlinx.serialization.json.*

/** A progress guard, not a turn allowance: distinct useful requests can continue. */
class ToolLoopProgress {
    private val recent = ArrayDeque<String>()
    private fun canonical(value: JsonElement): String = when (value) {
        is JsonObject -> (value.keys - setOf("client_ref", "source_quote")).sorted().joinToString(prefix = "{", postfix = "}") { key -> JsonPrimitive(key).toString() + ":" + canonical(value.getValue(key)) }
        is JsonArray -> value.joinToString(prefix = "[", postfix = "]") { canonical(it) }
        else -> value.toString()
    }
    fun stalled(calls: List<RawToolCall>): Boolean {
        val signature = calls.joinToString("|") { it.name + ":" + canonical(Json.parseToJsonElement(it.arguments)) }
        recent.addLast(signature)
        while (recent.size > 18) recent.removeFirst()
        val values = recent.toList()
        return (1..6).any { size -> values.size >= size * 3 &&
            values.takeLast(size) == values.dropLast(size).takeLast(size) &&
            values.takeLast(size) == values.dropLast(size * 2).takeLast(size) }
    }
    fun changed() = recent.clear()
}
