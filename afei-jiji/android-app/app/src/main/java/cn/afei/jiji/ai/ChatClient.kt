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
data class ChatResponse(val text: String, val tools: List<RawToolCall>, val reasoning: String? = null,
    val inputTokens: Long? = null, val outputTokens: Long? = null)
data class ApiConfig(val base: String, val model: String, val key: String, val deepSeek: Boolean, val thinking: Boolean = false)
class ProviderContextException : IOException("这次内容超过模型上下文容量，请缩小查询范围后继续；已有记录会保留")
class ProviderImageException(large: Boolean = false) : IOException(if (large) "图片请求较大，请裁剪或减少图片后重试；原图片仍保留" else "服务拒绝了图片请求，请检查所选模型是否支持识图，或更换支持图片的模型；原图片仍保留")
class ProviderException(val status: Int) : IOException(when (status) {
    400 -> "服务拒绝了模型或工具请求，请检查所选模型的工具能力（400）"
    401, 403 -> "密钥无效或没有访问权限（$status）"
    402 -> "服务商额度不足（402）"
    404 -> "接口地址或模型不存在（404）"
    429 -> "请求过于频繁，请稍后重试（429）"
    else -> "服务暂时不可用（$status）"
})

data class ToolSyntaxFailure(val tool: String, val argumentChars: Int, val offset: Int?, val code: String)
class ToolArgumentsException(val failures: List<ToolSyntaxFailure>) : IllegalArgumentException("服务返回的操作参数未能解析")

class StreamAssembler(private val json: Json) {
    private data class Parts(var id: String = "", val name: StringBuilder = StringBuilder(), val arguments: StringBuilder = StringBuilder())
    private val content = StringBuilder()
    private val reasoning = StringBuilder()
    private var reasoningSeen = false
    private val calls = sortedMapOf<Int, Parts>()
    private var finished = false
    private var finishReason: String? = null
    private var inputTokens: Long? = null
    private var outputTokens: Long? = null
    var ended: Boolean = false
        private set
    val text: String get() = content.toString()
    fun accept(data: String) {
        if (data == "[DONE]") { finished = true; ended = true; return }
        val root = try { json.parseToJsonElement(data).jsonObject } catch (_: Exception) { error("服务返回的流式分片格式无效，未执行新操作") }
        root["usage"]?.takeUnless { it is JsonNull }?.jsonObject?.let { usage ->
            inputTokens = (usage["prompt_tokens"] ?: usage["input_tokens"])?.jsonPrimitive?.longOrNull?.takeIf { it >= 0 } ?: inputTokens
            outputTokens = (usage["completion_tokens"] ?: usage["output_tokens"])?.jsonPrimitive?.longOrNull?.takeIf { it >= 0 } ?: outputTokens
        }
        val choice = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject ?: return
        choice["finish_reason"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content?.let { finishReason = it; finished = true }
        val delta = choice["delta"]?.jsonObject ?: return
        delta["reasoning_content"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content?.let { reasoningSeen = true; reasoning.append(it); require(reasoning.length <= 512_000) { "服务推理内容过长，未执行新操作" } }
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
            val raw = part.arguments.toString()
            val name = part.name.toString().takeIf { Regex("[A-Za-z0-9_]{1,128}").matches(it) } ?: "unknown"
            val arguments = try { json.parseToJsonElement(raw) } catch (error: Exception) {
                val offset = Regex("offset ([0-9]+)").find(error.message.orEmpty())?.groupValues?.get(1)?.toIntOrNull()
                throw ToolArgumentsException(listOf(ToolSyntaxFailure(name, raw.length, offset, "invalid_json")))
            }
            if (arguments !is JsonObject) throw ToolArgumentsException(listOf(ToolSyntaxFailure(name, raw.length, null, "object_required")))
            RawToolCall(part.id, part.name.toString(), part.arguments.toString())
        }
        require(tools.map { it.id }.distinct().size == tools.size) { "工具调用身份重复" }
        return ChatResponse(text, tools, if (reasoningSeen) reasoning.toString() else null, inputTokens, outputTokens)
    }
}

fun apiMessage(role: String, text: String): JsonObject = buildJsonObject { put("role", role); put("content", text) }
fun ChatResponse.asMessage(): JsonObject = buildJsonObject {
    put("role", "assistant"); put("content", if (text.isEmpty()) JsonNull else JsonPrimitive(text))
    reasoning?.let { put("reasoning_content", it) }
    if (tools.isNotEmpty()) put("tool_calls", buildJsonArray { tools.forEach { tool -> add(buildJsonObject { put("id", tool.id); put("type", "function"); put("function", buildJsonObject { put("name", tool.name); put("arguments", tool.arguments) }) }) } })
}

@Singleton
class ChatClient @Inject constructor(private val http: OkHttpClient, private val json: Json) {
    suspend fun models(base: String, key: String, register: (Call?) -> Unit = {}): List<String> = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(base.trimEnd('/') + "/models").header("Authorization", "Bearer $key").build()
        val call = http.newCall(request)
        register(call)
        try { call.execute().use { response ->
            if (!response.isSuccessful) throw ProviderException(response.code)
            val body = response.body?.string() ?: error("服务未返回模型列表")
            val models = try { json.parseToJsonElement(body).jsonObject["data"]?.jsonArray?.mapNotNull {
                it.jsonObject["id"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { id -> id.isNotEmpty() && id.length <= 200 }
            }?.distinct() } catch (_: Exception) { error("服务返回的模型列表格式无效") }
            require(!models.isNullOrEmpty()) { "已连接服务，但没有取得可用的模型ID" }
            models
        } } finally { register(null) }
    }

    suspend fun stream(config: ApiConfig, messages: List<JsonObject>, tools: JsonArray?, register: (Call?) -> Unit, onText: suspend (String) -> Unit): ChatResponse = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("model", config.model); put("messages", JsonArray(messages)); put("stream", true)
            if (tools != null && tools.isNotEmpty()) put("tools", tools)
            if (config.deepSeek) put("thinking", buildJsonObject { put("type", if (config.thinking) "enabled" else "disabled") })
        }
        val call = http.newCall(Request.Builder().url(config.base.trimEnd('/') + "/chat/completions").header("Authorization", "Bearer ${config.key}").post(body.toString().toRequestBody("application/json".toMediaType())).build())
        register(call)
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val detail = response.peekBody(8192).string()
                    val hasImages = messages.any { ChatInput.imageCount(it) > 0 }
                    if (response.code == 413 && hasImages) throw ProviderImageException(large = true)
                    if (response.code == 413 || (response.code == 400 &&
                        Regex("context_length_exceeded|maximum context|context window|too many tokens|上下文.{0,12}(超|长)", RegexOption.IGNORE_CASE).containsMatchIn(detail))) throw ProviderContextException()
                    if (hasImages && response.code in setOf(400, 415, 422)) throw ProviderImageException()
                    throw ProviderException(response.code)
                }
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
            if (error is ProviderException || error is ProviderContextException || error is ProviderImageException) throw error
            throw IOException(if (call.isCanceled()) "请求已停止；已保存的记录以本地回执为准" else "网络连接中断，请检查网络后重试", error)
        } finally { register(null) }
    }

    suspend fun testTools(config: ApiConfig, register: (Call?) -> Unit = {}) {
        val parameters = buildJsonObject {
            put("type", "object"); put("properties", buildJsonObject { put("ok", buildJsonObject { put("type", "boolean") }) })
            put("required", buildJsonArray { add("ok") }); put("additionalProperties", false)
        }
        val definitions = JsonArray(listOf(functionSchema("connection_probe", "Connection test only; no access to records", parameters)))
        val messages = mutableListOf(apiMessage("user", "Connection test only. Call connection_probe exactly once with ok=true. Do not output text or do other work."))
        val response = stream(config, messages, definitions, register) { }
        val tool = response.tools.singleOrNull()
        require(tool?.name == "connection_probe") { "服务已响应，但模型未返回工具调用；请选择支持工具的模型" }
        val args = try { json.parseToJsonElement(tool.arguments).jsonObject } catch (_: Exception) { error("模型返回的测试参数格式无效") }
        require(args["ok"]?.jsonPrimitive?.booleanOrNull == true) { "模型没有按要求完成工具测试，请换一个模型重试" }
        messages += response.asMessage()
        messages += buildJsonObject { put("role", "tool"); put("tool_call_id", tool.id); put("content", "{\"ok\":true,\"completed\":true}") }
        messages += apiMessage("system", "The tool completed successfully. Reply briefly that the connection test succeeded. Do not call another tool.")
        val continued = stream(config, messages, definitions, register) { }
        require(continued.tools.isEmpty() && continued.text.isNotBlank()) { "模型能发起工具，但没有正确续接工具结果；请更换兼容模型或接口" }
    }
}

fun functionSchema(name: String, description: String, parameters: JsonObject): JsonObject = buildJsonObject { put("type", "function"); put("function", buildJsonObject { put("name", name); put("description", description); put("parameters", parameters) }) }

