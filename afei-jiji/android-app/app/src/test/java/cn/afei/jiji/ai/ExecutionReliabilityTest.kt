package cn.afei.jiji.ai

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.*
import cn.afei.jiji.domain.*
import cn.afei.jiji.platform.ApiKeyStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.*

@RunWith(RobolectricTestRunner::class) @Config(sdk = [35], application = Application::class)
class ExecutionReliabilityTest {
    private lateinit var db: AppDatabase
    private lateinit var settings: SettingsStore
    private lateinit var records: RecordService
    private lateinit var conversations: ConversationStore
    private var engine: StewardEngine? = null
    private val gate = WriteGate()
    private val json = Json { encodeDefaults = true; classDiscriminator = "recordType" }
    private val clock = Clock.fixed(Instant.parse("2026-11-10T02:47:00Z"), ZoneId.of("Asia/Shanghai"))
    private val original = "你帮我随便搞一个健身计划，我用于做个实验测试，你直接自动补全吧，你不需要问我任何问题。"
    @Before fun setup() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        db.dao().initialize(AppMeta(epoch = "execution")); gate.ready()
        settings = SettingsStore(context, json, db, gate)
        settings.update { AppSettings(model = "test-model", contextMode = "balanced", fullAccess = true, externalAiAcknowledged = true) }
        records = RecordService(db, settings, gate, json, clock); conversations = ConversationStore(db, gate, clock)
    }
    @After fun close() = runBlocking { engine?.close(); delay(50); db.close() }
    private fun response(text: String) = "data: " + buildJsonObject { put("choices", buildJsonArray { add(buildJsonObject { put("delta", buildJsonObject { put("content", text) }); put("finish_reason", "stop") }) }) } + "\n\ndata: [DONE]\n\n"
    private fun tools(vararg calls: Pair<String, JsonObject>) = "data: " + buildJsonObject { put("choices", buildJsonArray { add(buildJsonObject {
        put("delta", buildJsonObject { put("tool_calls", buildJsonArray { calls.forEachIndexed { index, call -> add(buildJsonObject {
            put("index", index); put("id", "call-$index"); put("function", buildJsonObject { put("name", call.first); put("arguments", call.second.toString()) })
        }) } }) }); put("finish_reason", "tool_calls")
    }) }) } + "\n\ndata: [DONE]\n\n"
    private fun plan(quote: String) = json.parseToJsonElement("""{"actions":[{"client_ref":"demo","op":"add","module":"plan","source_quote":${JsonPrimitive(quote)},"data":{"title":"测试居家安排","kind":"daily","start_date":"2026-11-10","clock":"20:00","repeat_weekdays":[1,3,5],"steps":[{"id":"review","title":"测试打卡","detail":"仅用于验证计划创建和打卡"}]}}]}""").jsonObject
    private fun make(reply: (JsonObject, Int) -> String): StewardEngine {
        var count = 0
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request(); val b = okio.Buffer(); request.body!!.writeTo(b)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("execution-regression")
                .body(reply(json.parseToJsonElement(b.readUtf8()).jsonObject, ++count).toResponseBody("text/event-stream".toMediaType())).build()
        }.build()
        return StewardEngine(conversations, records, settings, object : ApiKeyStore { override fun read(address: String) = "test-only" }, ChatClient(http, json), AiTools(records, json, clock), gate, json, clock).also { engine = it }
    }
    private suspend fun settled(value: StewardEngine) { withTimeout(20_000) { value.live.first { it == null } } }
    @Test fun screenshotRequestWritesOneRealPlanAndTheTuesdayReplyUsesTheActualWednesdayStart() = runBlocking {
        val engine = make { request, index ->
            assertEquals("enabled", request["thinking"]!!.jsonObject["type"]!!.jsonPrimitive.content)
            when (index) {
                1 -> { assertTrue(request["messages"].toString().contains("星期二")); response("我现在按这个假设把它建成一条重复计划。") }
                2 -> tools("submit_operations" to plan(original))
                else -> response("今天正好是周一，计划已经建好了，今天开始。")
            }
        }
        val id = engine.send(original); settled(engine)
        val saved = db.dao().allPlans().single()
        assertEquals("20:00", saved.clock); assertEquals("2026-11-11", PlanSchedule(saved).nextDay(LocalDate.parse(saved.startDate)).toString())
        assertEquals(1, db.dao().allHistory().count { it.targetType == "plan" && it.action == "添加" })
        val turn = db.dao().turn(id)!!; assertEquals("done", turn.state); assertNotNull(turn.batchId)
        assertTrue(json.decodeFromString<GuidanceBrief>(db.dao().guidance(turn.guidanceId!!)!!.briefJson).planDraft.isEmpty())
        val text = db.dao().message(turn.assistantMessageId)!!.text
        assertFalse(text.contains("周一")); assertTrue(text.contains("2026-11-11 星期三"))
        assertTrue(db.dao().allMemories().isEmpty()); assertTrue(db.dao().allMeasurements().isEmpty())
    }
    @Test fun aClaimWithoutAnActualToolCannotBecomeSuccessAndRetryCanCompleteTheSameTask() = runBlocking {
        val engine = make { _, index -> when (index) {
            1, 2 -> response("这回真写进去了，健身计划现在在你的计划列表里。")
            3 -> tools("submit_operations" to plan(original))
            else -> response("已保存，实际安排见记录卡。")
        } }
        val id = engine.send(original); settled(engine)
        assertTrue(db.dao().allPlans().isEmpty()); assertEquals("error", db.dao().turn(id)!!.state)
        assertFalse(db.dao().message(db.dao().turn(id)!!.assistantMessageId)!!.text.contains("真写进去了"))
        engine.retry(id); settled(engine)
        assertEquals("done", db.dao().turn(id)!!.state); assertEquals(1, db.dao().allPlans().size)
    }
    @Test fun tellingItThePlanIsMissingVerifiesTheExistingReceiptWithoutCreatingAgain() = runBlocking {
        val engine = make { request, index -> when (index) {
            1 -> tools("submit_operations" to plan(original))
            2 -> response("已创建，可以查看记录卡。")
            else -> { assertFalse(request.containsKey("tools")); assertTrue(request["messages"].toString().contains("本轮没有重新创建")); response("已核对，这项安排已经保存。") }
        } }
        engine.send(original); settled(engine)
        val checked = engine.send("你没有记啊。"); settled(engine)
        assertEquals(1, db.dao().allPlans().size); assertEquals(1, db.dao().allHistory().count { it.action == "添加" })
        assertEquals("done", db.dao().turn(checked)!!.state); assertNotNull(db.dao().turn(checked)!!.batchId)
    }
    @Test fun changingChatControlsPreservesTheDraftButStillInvalidatesOldPreparedWrites() = runBlocking {
        val tools = AiTools(records, json, clock); val guidance = GuidanceService(records, tools, tools.research, gate, json, clock)
        val old = conversations.create(original); val first = guidance.prepare(old, settings.read(), original)!!
        val session = db.dao().turn(old.id)!!.guidanceId!!
        val before = db.dao().state().generation
        settings.update { it.copy(contextMode = "economy") }; settings.update { it.copy(contextMode = "balanced", fullAccess = false) }
        val next = conversations.create("OKOK直接开始计划。"); guidance.prepare(next, settings.read(), "OKOK直接开始计划。")
        assertEquals(session, db.dao().turn(next.id)!!.guidanceId); assertTrue(db.dao().state().generation > before)
        assertTrue(first.value["user_allows_plan_defaults"]!!.jsonPrimitive.boolean)
        val stale = Plan(newMeta("execution", id = "stale"), "过期写入", PlanKind.DAY, "2026-11-10", "2026-11-10")
        assertTrue(runCatching { records.execute(MutationBatch("stale", old.epoch, listOf(Mutation.Put(stale, 0)), "AI", old.id, generation = old.generation)) }.isFailure)
        settings.update { it.copy(allowedModules = setOf("note")) }; assertNull(db.dao().guidance(session))
    }
    @Test fun aDiscussedTestDraftCanBeSavedBySayingStartThePlanWithoutRepeatingItsDetails() = runBlocking {
        val first = "我想健身，做实验测试，先别创建计划，先聊聊。"
        val next = "OKOK直接开始计划。"
        val engine = make { request, index -> when (index) {
            1 -> tools("update_guidance" to buildJsonObject { put("stage", "advice"); put("summary", "仅用于实验的周一三五测试草案，尚未保存。") }, "submit_operations" to plan(first))
            2 -> response("我们先讨论这套测试草案。")
            3 -> { assertTrue(request["messages"].toString().contains("uncommitted_plan_draft")); assertTrue(request["messages"].toString().contains("测试居家安排")); tools("submit_operations" to plan(next)) }
            else -> response("计划已保存，详情见记录卡。")
        } }
        engine.send(first); settled(engine); assertTrue(db.dao().allPlans().isEmpty())
        engine.send(next); settled(engine)
        assertEquals(1, db.dao().allPlans().size); assertEquals(1, db.dao().allHistory().count { it.targetType == "plan" && it.action == "添加" })
    }
    @Test fun aNewNamedPlanDoesNotInheritThePreviousFitnessTestTask() = runBlocking {
        val next = "帮我创建一个喝水计划"
        val engine = make { request, index -> when (index) {
            1 -> tools("submit_operations" to plan(original))
            2 -> response("已创建测试计划。")
            3 -> {
                val context = request["messages"]!!.jsonArray.map { ChatInput.text(it.jsonObject) }.first { it.startsWith(GuidanceTools.CONTEXT) }.removePrefix(GuidanceTools.CONTEXT)
                val data = json.parseToJsonElement(context).jsonObject
                assertEquals("general", data["topic"]!!.jsonPrimitive.content); assertFalse(data["test_plan_only"]!!.jsonPrimitive.boolean)
                assertFalse(data["user_allows_plan_defaults"]!!.jsonPrimitive.boolean)
                val action = plan(next)["actions"]!!.jsonArray.single().jsonObject
                val payload = JsonObject(action + ("data" to JsonObject(action["data"]!!.jsonObject - "clock" + ("title" to JsonPrimitive("喝水计划")))))
                tools("submit_operations" to buildJsonObject { put("actions", JsonArray(listOf(payload))) })
            }
            else -> response("计划已保存，见实际记录卡。")
        } }
        val first = engine.send(original); settled(engine)
        val second = engine.send(next); settled(engine)
        assertEquals(2, db.dao().allPlans().size)
        assertNull(db.dao().allPlans().single { it.title == "喝水计划" }.clock)
        assertNotEquals(db.dao().turn(first)!!.guidanceId, db.dao().turn(second)!!.guidanceId)
        assertEquals("喝水", PlanConversationIntent.referenceSubject("你没有记喝水计划啊。"))
    }
}
