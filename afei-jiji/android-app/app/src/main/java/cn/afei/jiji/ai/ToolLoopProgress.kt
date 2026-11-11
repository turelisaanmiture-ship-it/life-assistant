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
    private fun arguments(call: RawToolCall): JsonElement {
        val parsed = Json.parseToJsonElement(call.arguments)
        if (call.name != "submit_operations") return parsed
        val root = parsed as? JsonObject ?: return parsed
        val actions = root["actions"] as? JsonArray ?: return parsed
        return JsonObject(root + ("actions" to JsonArray(actions.map { item ->
            val action = item as? JsonObject ?: return@map item
            val data = action["data"] as? JsonObject
            if (action["module"]?.jsonPrimitive?.content != "quota" || data == null) item else {
                val normalized = runCatching { QuotaInput.expected(JsonObject(data - "clear_fields")) }.getOrDefault(data)
                JsonObject(action + ("data" to JsonObject(normalized + data.filterKeys { it == "clear_fields" })))
            }
        })))
    }
    fun stalled(calls: List<RawToolCall>): Boolean {
        val signature = calls.joinToString("|") { it.name + ":" + canonical(arguments(it)) }
        recent.addLast(signature)
        while (recent.size > 18) recent.removeFirst()
        val values = recent.toList()
        return (1..6).any { size -> values.size >= size * 3 &&
            values.takeLast(size) == values.dropLast(size).takeLast(size) &&
            values.takeLast(size) == values.dropLast(size * 2).takeLast(size) }
    }
    fun changed() = recent.clear()
}
