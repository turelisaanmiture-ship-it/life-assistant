package cn.afei.jiji.ai

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** References only: no extra copy of personal facts or note contents. */
@Serializable
data class ReadSource(val module: String, val id: String? = null, val version: Long? = null,
    val from: String? = null, val until: String? = null, val category: String? = null, val text: String? = null, val count: Long? = null)

object KnowledgeSources {
    fun collect(value: JsonElement): List<ReadSource> {
        val found = linkedSetOf<ReadSource>()
        fun visit(item: JsonElement) {
            when (item) {
                is JsonObject -> {
                    val module = item["module"]?.jsonPrimitive?.contentOrNull
                    val id = item["id"]?.jsonPrimitive?.contentOrNull
                    val version = item["version"]?.jsonPrimitive?.longOrNull
                    if (module in setOf("ledger", "plan", "note", "measurement", "profile", "quota", "memory") && id != null && version != null) found += ReadSource(module!!, id, version)
                    item.values.forEach(::visit)
                }
                is JsonArray -> item.forEach(::visit)
                else -> Unit
            }
        }
        visit(value)
        return found.take(20)
    }
    fun query(args: JsonObject, result: String): List<ReadSource> {
        val value = runCatching { Json.parseToJsonElement(result) }.getOrNull() ?: return emptyList()
        val data = (value as? JsonObject)?.get("data") as? JsonObject
        return if (args["module"]?.jsonPrimitive?.contentOrNull == "ledger" && data?.get("aggregate_only")?.jsonPrimitive?.booleanOrNull == true)
            listOf(ReadSource("ledger", from = data["from"]!!.jsonPrimitive.content, until = data["cutoff"]!!.jsonPrimitive.content,
                category = args["category"]?.jsonPrimitive?.contentOrNull, text = args["text"]?.jsonPrimitive?.contentOrNull, count = data["count"]?.jsonPrimitive?.longOrNull))
        else collect(value)
    }
    fun merge(previous: List<ReadSource>, next: List<ReadSource>): List<ReadSource> {
        val all = (previous + next).distinct()
        val recent = all.takeLast(20)
        // Do not lose a restricted module just because a long tool loop rotated its detailed refs out.
        val omittedModules = all.map { it.module }.distinct() - recent.map { it.module }.toSet()
        return omittedModules.map { ReadSource(it) } + recent
    }
    fun mergeJson(previous: String, next: String): String = Json.encodeToString(merge(Json.decodeFromString(previous), Json.decodeFromString(next)))
}
