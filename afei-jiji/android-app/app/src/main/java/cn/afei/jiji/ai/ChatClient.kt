package cn.afei.jiji.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Serializable data class RawToolCall(val id: String, val name: String, val arguments: String)
data class ChatResponse(val text: String, val tools: List<RawToolCall>)
data class ApiConfig(val base: String, val model: String, val key: String, val deepSeek: Boolean)
class ProviderException(val status: Int) : IOException(when (status) {
    400 -> "服务拒绝了模型或工具请求，请检查所选模型的工具能力（400）"
    401, 403 -> "密钥无效或没有访问权限（$status）"
    402 -> "服务商额度不足（402）"
    404 -> "接口地址或模型不存在（404）"
    429 -> "请求过于频繁，请稍后重试（429）"
    else -> "服务暂时不可用（$status）"
})

class StreamAssembler(private val json: Json) {
    private data class Parts(var id: String = "", val name: StringBuilder = StringBuilder(), val arguments: StringBuilder = StringBuilder())
    private val content = StringBuilder()
    private val calls = sortedMapOf<Int, Parts>()
    private var finished = false
    private var finishReason: String? = null
    var ended: Boolean = false
        private set
    val text: String get() = content.toString()
    fun accept(data: String) {
        if (data == "[DONE]") { finished = true; ended = true; return }
        val root = try { json.parseToJsonElement(data).jsonObject } catch (_: Exception) { error("服务返回的流式分片格式无效，未执行新操作") }
        val choice = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject ?: return
        choice["finish_reason"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content?.let { finishReason = it; finished = true }
        val delta = choice["delta"]?.jsonObject ?: return
        delta["content"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content?.let { content.append(it); require(content.length <= 100_000) { "回复过长，已停止接收" } }
        delta["tool_calls"]?.jsonArray?.forEach { element ->
            val value = element.jsonObject
            val index = value["index"]?.jsonPrimitive?.int ?: error("工具分片缺少序号")
            require(index in 0..19) { "工具调用超出单批限制" }
            val part = calls.getOrPut(index) { Parts() }
            value["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { id -> if (part.id != id) part.id += id }
            value["function"]?.jsonObject?.let { function ->
                function["name"]?.jsonPrimitive?.contentOrNull?.let(part.name::append)
                function["arguments"]?.jsonPrimitive?.contentOrNull?.let(part.arguments::append)
            }
            require(part.arguments.length <= 128_000 && part.name.length <= 128 && part.id.length <= 256) { "工具调用内容超出范围" }
        }
    }
    fun result(): ChatResponse {
        require(finished) { "回复连接已中断，完整工具参数尚未收到，未执行新操作" }
        require(finishReason == null || finishReason in setOf("stop", "tool_calls")) { "服务提前结束回复，未执行本轮新操作；请缩短请求后重试" }
        if (calls.isNotEmpty()) {
            require(finishReason == "tool_calls") { "工具数组没有完整结束标记，未执行新操作" }
            require(calls.keys.toList() == (0 until calls.size).toList()) { "工具分片缺失，未执行新操作" }
        }
        val tools = calls.values.map { part ->
            require(part.id.isNotBlank() && part.name.isNotBlank()) { "工具调用身份不完整" }
            val arguments = try { json.parseToJsonElement(part.arguments.toString()) } catch (_: Exception) { error("工具参数格式无效，未执行新操作") }
            require(arguments is JsonObject) { "工具参数格式无效" }
            RawToolCall(part.id, part.name.toString(), part.arguments.toString())
        }
        require(tools.map { it.id }.distinct().size == tools.size) { "工具调用身份重复" }
        return ChatResponse(text, tools)
    }
}

fun apiMessage(role: String, text: String): JsonObject = buildJsonObject { put("role", role); put("content", text) }
fun ChatResponse.asMessage(): JsonObject = buildJsonObject {
    put("role", "assistant"); put("content", if (text.isEmpty()) JsonNull else JsonPrimitive(text))
    if (tools.isNotEmpty()) put("tool_calls", buildJsonArray { tools.forEach { tool -> add(buildJsonObject { put("id", tool.id); put("type", "function"); put("function", buildJsonObject { put("name", tool.name); put("arguments", tool.arguments) }) }) } })
}

@Singleton
class ChatClient @Inject constructor(private val http: OkHttpClient, private val json: Json) {
    suspend fun models(base: String, key: String): List<String> = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(base.trimEnd('/') + "/models").header("Authorization", "Bearer $key").build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw ProviderException(response.code)
            val body = response.body?.string() ?: error("服务未返回模型列表")
            json.parseToJsonElement(body).jsonObject["data"]?.jsonArray?.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull }?.distinct() ?: error("模型列表格式不受支持")
        }
    }

    suspend fun stream(config: ApiConfig, messages: List<JsonObject>, tools: JsonArray?, register: (Call?) -> Unit, onText: suspend (String) -> Unit): ChatResponse = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("model", config.model); put("messages", JsonArray(messages)); put("stream", true)
            if (tools != null && tools.isNotEmpty()) put("tools", tools)
            if (config.deepSeek) put("thinking", buildJsonObject { put("type", "disabled") })
        }
        val call = http.newCall(Request.Builder().url(config.base.trimEnd('/') + "/chat/completions").header("Authorization", "Bearer ${config.key}").post(body.toString().toRequestBody("application/json".toMediaType())).build())
        register(call)
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) throw ProviderException(response.code)
                val source = response.body?.source() ?: error("服务未返回回复")
                val assembler = StreamAssembler(json)
                val payload = StringBuilder()
                while (!source.exhausted()) {
                    currentCoroutineContext().ensureActive()
                    val line = source.readUtf8Line() ?: break
                    require(line.length <= 256_000) { "服务返回的单个分片过长" }
                    if (line.isBlank()) {
                        if (payload.isNotEmpty()) { assembler.accept(payload.toString()); payload.clear(); onText(assembler.text); if (assembler.ended) break }
                    } else if (line.startsWith("data:")) { if (payload.isNotEmpty()) payload.append('\n'); payload.append(line.removePrefix("data:").trimStart()) }
                }
                if (payload.isNotEmpty()) { assembler.accept(payload.toString()); onText(assembler.text) }
                assembler.result()
            }
        } catch (error: IOException) {
            if (error is ProviderException) throw error
            throw IOException(if (call.isCanceled()) "请求已停止；已保存的记录以本地回执为准" else "网络连接中断，请检查网络后重试", error)
        } finally { register(null) }
    }

    suspend fun testTools(config: ApiConfig): Unit = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("model", config.model); put("messages", buildJsonArray { add(apiMessage("user", "Call connection_probe with ok=true. Do not perform other work.")) }); put("stream", false)
            put("tools", buildJsonArray { add(functionSchema("connection_probe", "Connection test only", buildJsonObject { put("type", "object"); put("properties", buildJsonObject { put("ok", buildJsonObject { put("type", "boolean") }) }); put("required", buildJsonArray { add("ok") }) })) })
            put("tool_choice", buildJsonObject { put("type", "function"); put("function", buildJsonObject { put("name", "connection_probe") }) })
            if (config.deepSeek) put("thinking", buildJsonObject { put("type", "disabled") })
        }
        val request = Request.Builder().url(config.base.trimEnd('/') + "/chat/completions").header("Authorization", "Bearer ${config.key}").post(body.toString().toRequestBody("application/json".toMediaType())).build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw ProviderException(response.code)
            val value = json.parseToJsonElement(response.body?.string() ?: "{}").jsonObject
            val call = value["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("message")?.jsonObject?.get("tool_calls")?.jsonArray?.singleOrNull()?.jsonObject?.get("function")?.jsonObject
            require(call?.get("name")?.jsonPrimitive?.contentOrNull == "connection_probe") { "服务未按协议返回工具调用，请确认模型支持工具" }
            val args = json.parseToJsonElement(call["arguments"]!!.jsonPrimitive.content).jsonObject
            require(args["ok"]?.jsonPrimitive?.booleanOrNull == true) { "工具参数格式不受支持" }
        }
    }
}

fun functionSchema(name: String, description: String, parameters: JsonObject): JsonObject = buildJsonObject { put("type", "function"); put("function", buildJsonObject { put("name", name); put("description", description); put("parameters", parameters) }) }
