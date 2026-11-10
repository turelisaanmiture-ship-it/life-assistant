package cn.afei.jiji.ai

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class ChatProtocolTest {
    private val json = Json { encodeDefaults = true }
    private fun delta(value: JsonObject, finish: String? = null) = buildJsonObject { put("choices", buildJsonArray { add(buildJsonObject { put("delta", value); put("finish_reason", finish?.let(::JsonPrimitive) ?: JsonNull) }) }) }.toString()
    private fun tool(index: Int, id: String? = null, name: String? = null, args: String? = null) = buildJsonObject {
        put("index", index); id?.let { put("id", it) }; put("function", buildJsonObject { name?.let { put("name", it) }; args?.let { put("arguments", it) } })
    }
    @Test fun allInterleavedToolFragmentsAreFrozenTogetherOnlyAtEnd() {
        val stream = StreamAssembler(json)
        stream.accept(delta(buildJsonObject { put("tool_calls", buildJsonArray { add(tool(0, "a", "submit_", "{\"actions\":")); add(tool(1, "b", "query_records", "{\"module\":")) }) }))
        assertTrue(runCatching { stream.result() }.isFailure)
        stream.accept(delta(buildJsonObject { put("tool_calls", buildJsonArray { add(tool(1, args = "\"ledger\"}")); add(tool(0, name = "operations", args = "[]}")) }) }))
        assertTrue(runCatching { stream.result() }.isFailure)
        stream.accept(delta(buildJsonObject {}, "tool_calls"))
        val result = stream.result()
        assertEquals(listOf("a", "b"), result.tools.map { it.id })
        assertEquals("submit_operations", result.tools[0].name)
        assertEquals("{\"actions\":[]}", result.tools[0].arguments)
    }
    @Test fun malformedAndDuplicateToolCallsNeverBecomeAnExecutableResult() {
        val malformed = StreamAssembler(json)
        malformed.accept(delta(buildJsonObject { put("tool_calls", buildJsonArray { add(tool(0, "a", "submit_operations", "{\"actions\":")) }) }, "tool_calls"))
        assertTrue(runCatching { malformed.result() }.isFailure)
        val duplicate = StreamAssembler(json)
        duplicate.accept(delta(buildJsonObject { put("tool_calls", buildJsonArray { add(tool(0, "a", "query_records", "{}")); add(tool(1, "a", "query_records", "{}")) }) }, "tool_calls"))
        assertTrue(runCatching { duplicate.result() }.isFailure)
    }
    @Test fun aCompleteFirstToolCannotExecuteWhenTheProviderTruncatesTheRestOfTheTurn() {
        for (finish in listOf("length", "content_filter", "stop", null)) {
            val stream = StreamAssembler(json)
            stream.accept(delta(buildJsonObject { put("tool_calls", buildJsonArray { add(tool(0, "a", "submit_operations", "{\"actions\":[]}")) }) }, finish))
            stream.accept("[DONE]")
            assertTrue("finish=$finish must not execute a partial turn", runCatching { stream.result() }.isFailure)
        }
        val missing = StreamAssembler(json)
        missing.accept(delta(buildJsonObject { put("tool_calls", buildJsonArray { add(tool(1, "b", "submit_operations", "{}")) }) }, "tool_calls"))
        assertTrue(runCatching { missing.result() }.isFailure)
    }
    @Test fun malformedWireDataNeverAppearsInTheErrorStoredForTheUser() {
        val failure = runCatching { StreamAssembler(json).accept("{bad-private-provider-payload") }.exceptionOrNull()!!
        assertFalse(failure.message.orEmpty().contains("private-provider-payload"))
        val stream = StreamAssembler(json)
        stream.accept(delta(buildJsonObject { put("tool_calls", buildJsonArray { add(tool(0, "a", "submit_operations", "{bad-private-arguments")) }) }, "tool_calls"))
        val badArguments = runCatching { stream.result() }.exceptionOrNull()!!
        assertFalse(badArguments.message.orEmpty().contains("private-arguments"))
    }
    @Test fun sseHandlesCommentsChineseAndDoneWithoutWaitingForSocketClose() = runBlocking {
        val server = MockWebServer()
        try {
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(": ping\n\ndata: " + delta(buildJsonObject { put("content", "这两笔记好了") }) + "\n\ndata: [DONE]\n\n"))
            val client = ChatClient(OkHttpClient(), json)
            val response = client.stream(ApiConfig(server.url("/v1").toString().trimEnd('/'), "test-model", "test-only", false), listOf(apiMessage("user", "你好")), null, {}, {})
            assertEquals("这两笔记好了", response.text)
            val request = server.takeRequest()
            assertEquals("/v1/chat/completions", request.path)
            assertFalse(json.parseToJsonElement(request.body.readUtf8()).jsonObject.containsKey("tools"))
        } finally { server.shutdown() }
    }
    @Test fun providerErrorDoesNotExposeSecretOrRawServerBody() = runBlocking {
        val server = MockWebServer()
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("server echoed sensitive-key"))
            val error = runCatching { ChatClient(OkHttpClient(), json).stream(ApiConfig(server.url("/").toString(), "test", "sensitive-key", false), listOf(apiMessage("user", "test")), null, {}, {}) }.exceptionOrNull()!!
            assertTrue(error is ProviderException)
            assertFalse(error.message.orEmpty().contains("sensitive-key"))
        } finally { server.shutdown() }
    }
    @Test fun quietHoursCrossMidnightAndExpiredRemindersDoNotBurst() {
        assertTrue(cn.afei.jiji.domain.inQuietHours(java.time.LocalTime.of(23, 0), java.time.LocalTime.of(22, 0), java.time.LocalTime.of(8, 0)))
        assertFalse(cn.afei.jiji.domain.inQuietHours(java.time.LocalTime.of(9, 0), java.time.LocalTime.of(22, 0), java.time.LocalTime.of(8, 0)))
        assertFalse(cn.afei.jiji.domain.reminderStillTimely(0, 31 * 60_000L))
        assertFalse(cn.afei.jiji.domain.reminderStillTimely(10_000, 0))
    }
    @Test fun modelDiscoveryUsesActualIdsInsteadOfDisplayNames() = runBlocking {
        val server = MockWebServer()
        try {
            server.enqueue(MockResponse().setBody("{\"data\":[{\"id\":\"real-id\",\"name\":\"Display Name\"},{\"id\":\"real-id\"},{\"id\":\"\"}]}"))
            assertEquals(listOf("real-id"), ChatClient(OkHttpClient(), json).models(server.url("/v1").toString().trimEnd('/'), "test-key"))
            assertEquals("/v1/models", server.takeRequest().path)
        } finally { server.shutdown() }
    }
    @Test fun connectionTestExercisesTheSameStreamingToolsAsRealChat() = runBlocking {
        val server = MockWebServer()
        try {
            val response = delta(buildJsonObject { put("tool_calls", buildJsonArray { add(tool(0, "probe", "connection_probe", "{\"ok\":true}")) }) }, "tool_calls")
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: $response\n\ndata: [DONE]\n\n"))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: " + delta(buildJsonObject { put("content", "连接成功") }, "stop") + "\n\ndata: [DONE]\n\n"))
            ChatClient(OkHttpClient(), json).testTools(ApiConfig(server.url("/v1").toString().trimEnd('/'), "real-id", "test-key", false))
            val request = server.takeRequest(); val body = json.parseToJsonElement(request.body.readUtf8()).jsonObject
            assertEquals("/v1/chat/completions", request.path); assertTrue(body["stream"]!!.jsonPrimitive.boolean)
            assertEquals("real-id", body["model"]!!.jsonPrimitive.content); assertFalse(body.containsKey("tool_choice"))
            assertFalse(body.toString().contains("test-key"))
            val continued = json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
            assertTrue(continued["messages"]!!.jsonArray.any { it.jsonObject["role"]?.jsonPrimitive?.content == "tool" })
        } finally { server.shutdown() }
    }
    @Test fun thinkingModeKeepsProtocolReasoningForToolContinuationWithoutPuttingItInVisibleText() = runBlocking {
        val server = MockWebServer()
        try {
            val first = delta(buildJsonObject { put("reasoning_content", "protocol-only-reasoning"); put("tool_calls", buildJsonArray { add(tool(0, "probe", "connection_probe", "{\"ok\":true}")) }) }, "tool_calls")
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: $first\n\ndata: [DONE]\n\n"))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: " + delta(buildJsonObject { put("content", "连接成功") }, "stop") + "\n\ndata: [DONE]\n\n"))
            ChatClient(OkHttpClient(), json).testTools(ApiConfig(server.url("/v1").toString().trimEnd('/'), "reasoning-model", "test-only", true, thinking = true))
            val firstBody = json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
            assertEquals("enabled", firstBody["thinking"]!!.jsonObject["type"]!!.jsonPrimitive.content)
            val secondBody = json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
            val assistant = secondBody["messages"]!!.jsonArray.map { it.jsonObject }.single { it["role"]!!.jsonPrimitive.content == "assistant" }
            assertEquals("protocol-only-reasoning", assistant["reasoning_content"]!!.jsonPrimitive.content)
            assertFalse(assistant["content"].toString().contains("protocol-only-reasoning"))
        } finally { server.shutdown() }
    }
    @Test fun aNonStreamingOnlyEndpointCannotPassTheConnectionTest() = runBlocking {
        val server = MockWebServer()
        try {
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("{\"choices\":[{\"message\":{\"tool_calls\":[{\"function\":{\"name\":\"connection_probe\",\"arguments\":\"{\\\"ok\\\":true}\"}}]}}]}"))
            assertTrue(runCatching { ChatClient(OkHttpClient(), json).testTools(ApiConfig(server.url("/v1").toString().trimEnd('/'), "real-id", "test-key", false)) }.isFailure)
        } finally { server.shutdown() }
    }
    @Test fun emptyOrMalformedModelListsFailWithoutEchoingTheRawBody() = runBlocking {
        val server = MockWebServer()
        try {
            for (body in listOf("{\"data\":[]}", "{\"data\":\"server-echo-sensitive-key\"}")) {
                server.enqueue(MockResponse().setBody(body))
                val failure = runCatching { ChatClient(OkHttpClient(), json).models(server.url("/v1").toString().trimEnd('/'), "test-key") }.exceptionOrNull()
                assertNotNull(failure); assertFalse(failure!!.message.orEmpty().contains("sensitive-key"))
            }
        } finally { server.shutdown() }
    }
}

