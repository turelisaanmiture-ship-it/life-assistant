package cn.afei.jiji.ai

import android.app.Application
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
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class) @Config(sdk = [35], application = Application::class)
class GuidanceEngineTest {
    private lateinit var db: AppDatabase
    private lateinit var settings: SettingsStore
    private lateinit var records: RecordService
    private var engine: StewardEngine? = null
    private val gate = WriteGate()
    private val json = Json { encodeDefaults = true; classDiscriminator = "recordType" }
    private val clock = Clock.fixed(Instant.parse("2026-11-03T04:00:00Z"), ZoneId.of("Asia/Shanghai"))
    private val epoch = "guidance-engine"
    private val sourceQuote = "Adapt the routine to experience, recovery and available time."
    private var searches = 0; private var reads = 0
    private val gateway = object : ResearchGateway {
        override suspend fun search(query: String, health: Boolean): List<WebSource> {
            searches++
            return listOf("cdc.gov", "nhs.uk").map { host -> WebSource(url = "https://www.$host/reference", title = "Reference $host", excerpt = "Search lead", authority = "public_institution", organization = host, retrievedAt = clock.millis()) }
        }
        override suspend fun read(source: WebSource): WebSource { reads++; return source.copy(content = sourceQuote, read = true) }
    }
    @Before fun setup() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        db.dao().initialize(AppMeta(epoch = epoch)); gate.ready()
        settings = SettingsStore(context, json, db, gate)
        settings.update { AppSettings(model = "test-model", externalAiAcknowledged = true, contextMode = "balanced", stewardControlVersion = 1, memoryEnabled = true) }
        records = RecordService(db, settings, gate, json, clock)
    }
    @After fun close() = runBlocking { engine?.close(); delay(50); db.close() }
    private fun make(reply: (JsonObject, Int) -> Pair<Int, String>): Pair<StewardEngine, AtomicInteger> {
        val count = AtomicInteger()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request(); val buffer = okio.Buffer(); request.body!!.writeTo(buffer)
            val (status, body) = reply(json.parseToJsonElement(buffer.readUtf8()).jsonObject, count.incrementAndGet())
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("controlled-guidance-test").body(body.toResponseBody("text/event-stream".toMediaType())).build()
        }.build()
        val value = StewardEngine(ConversationStore(db, gate, clock), records, settings, object : ApiKeyStore { override fun read(address: String) = "test-placeholder" },
            ChatClient(http, json), AiTools(records, json, clock, research = gateway), gate, json, clock)
        engine = value; return value to count
    }
    private fun text(value: String) = "data: " + buildJsonObject { put("choices", buildJsonArray { add(buildJsonObject { put("delta", buildJsonObject { put("content", value) }); put("finish_reason", "stop") }) }) } + "\n\ndata: [DONE]\n\n"
    private fun calls(vararg values: Pair<String, String>) = "data: " + buildJsonObject { put("choices", buildJsonArray { add(buildJsonObject {
        put("delta", buildJsonObject { put("tool_calls", buildJsonArray { values.forEachIndexed { index, (name, arguments) -> add(buildJsonObject {
            put("index", index); put("id", "call-$index"); put("function", buildJsonObject { put("name", name); put("arguments", arguments) })
        }) } }) }); put("finish_reason", "tool_calls")
    }) }) } + "\n\ndata: [DONE]\n\n"
    private suspend fun settled(value: StewardEngine) { withTimeout(20_000) { value.live.first { it == null } } }
    private suspend fun health() {
        records.execute(MutationBatch("health", epoch, listOf(
            Mutation.Put(Profile(newMeta(epoch, id = "profile", now = clock.millis()), 1700, "1996-01-01"), 0),
            Mutation.Put(Measurement(newMeta(epoch, id = "weight", now = clock.millis()), "2026-11-03T10:00", "Asia/Shanghai", weightGrams = 80000), 0))))
    }
    @Test fun clarificationResearchProposalConfirmationAndReplyRetryKeepOneRealPlanBatch() = runBlocking {
        health()
        val request = "我想健身，全身，初学者，每周三次，健身房，没有伤痛。请直接创建两套训练计划"
        val plans = """{"actions":[{"client_ref":"a","op":"add","module":"plan","source_quote":"$request","data":{"title":"基础训练A","kind":"daily","start_date":"2026-11-03","repeat_weekdays":[2,4],"steps":[{"id":"warmup","title":"热身","detail":"舒适活动"},{"id":"press","title":"推举","detail":"按确认方案完成"}]}},{"client_ref":"b","op":"add","module":"plan","source_quote":"$request","data":{"title":"基础训练B","kind":"daily","start_date":"2026-11-03","repeat_weekdays":[6],"steps":[{"id":"warmup","title":"热身"},{"id":"row","title":"划船","detail":"按确认方案完成"}]}}]}"""
        val (value, count) = make { payload, index ->
            if (index == 1) {
                val outgoing = payload["messages"]!!.toString()
                assertTrue(outgoing.contains("height_cm")); assertTrue(outgoing.contains("weight_kg")); assertTrue(outgoing.contains("age_years"))
            }
            when (index) {
                1 -> 200 to text("你更想练全身还是重点部位，每周大概能安排几天？")
                2 -> 200 to calls("update_guidance" to """{"stage":"research","summary":"已明确全身、初学者、每周三次、健身房且目前没有伤痛；先查通用训练依据。"}""", "search_web" to """{"query":"beginner resistance training frequency"}""")
                3 -> 200 to calls("read_web_sources" to """{"ids":["S1","S2"]}""")
                4 -> 200 to calls("record_findings" to """{"findings":[{"claim":"安排应结合经验、恢复和时间","agreement":"consistent","evidence":[{"sourceId":"S1","quote":"$sourceQuote"},{"sourceId":"S2","quote":"$sourceQuote"}]}]}""")
                5 -> 200 to calls("submit_operations" to plans)
                6 -> 503 to "temporary provider failure"
                else -> { assertFalse(payload.containsKey("tools")); 200 to text("两条训练安排保存好了，可以按日期逐项打卡。") }
            }
        }
        value.send("我想健身"); settled(value)
        assertTrue(db.dao().allPlans().isEmpty()); assertEquals(0, searches)
        val id = value.send(request); settled(value)
        val pending = db.dao().turn(id)!!
        assertEquals("awaiting_confirmation", pending.state); assertTrue(db.dao().allPlans().isEmpty())
        val guidanceId = pending.guidanceId!!
        assertEquals(1, searches); assertEquals(2, reads)
        assertTrue(db.dao().guidance(guidanceId)!!.findingsJson.contains("compared"))
        value.confirm(id); settled(value)
        assertEquals(2, db.dao().allPlans().size); assertEquals("error", db.dao().turn(id)!!.state)
        assertEquals(guidanceId, db.dao().turn(id)!!.guidanceId); assertEquals("active", db.dao().guidance(guidanceId)!!.stage)
        value.retry(id); settled(value)
        assertEquals("done", db.dao().turn(id)!!.state); assertEquals(2, db.dao().allPlans().size)
        assertEquals(2, db.dao().allHistory().count { it.targetType == "plan" && it.action == "添加" })
        assertEquals(guidanceId, db.dao().turn(id)!!.guidanceId); assertTrue(db.dao().guidance(guidanceId)!!.findingsJson.contains("compared"))
        assertEquals(1, searches); assertEquals(2, reads); assertEquals(7, count.get())
        value.confirm(id); assertEquals(2, db.dao().allPlans().size)
    }
    @Test fun aRepeatedKnownHealthQuestionIsRepairedBeforeItCanBeDisplayed() = runBlocking {
        health()
        val (value, count) = make { _, index -> 200 to text(if (index == 1) "请告诉我身高和体重多少？" else "已看到你记录的资料。你更想练全身还是重点部位？") }
        val id = value.send("我想健身"); settled(value)
        assertEquals(2, count.get())
        val reply = db.dao().message(db.dao().turn(id)!!.assistantMessageId)!!.text
        assertFalse(reply.contains("身高和体重多少")); assertTrue(reply.contains("全身"))
        assertEquals(0, searches); assertTrue(db.dao().allPlans().isEmpty())
    }
    @Test fun smartConversationCanUseMoreThanEightDistinctToolSteps() = runBlocking {
        val (value, count) = make { _, index -> 200 to if (index <= 12) calls("query_records" to """{"module":"note","text":"topic-$index"}""") else text("没有找到相应字条。我们可以换个线索接着找。") }
        val id = value.send("帮我找之前那篇字条"); settled(value)
        assertEquals(13, count.get()); assertEquals("done", db.dao().turn(id)!!.state)
        assertNull(db.dao().turn(id)!!.error)
    }
    @Test fun answeringTheCoachKeepsTheConversationOpenInsteadOfFreezingAPlan() = runBlocking {
        val answer = "一周四天，没有旧伤"
        val plan = """{"actions":[{"client_ref":"training","op":"add","module":"plan","source_quote":"$answer","data":{"title":"训练安排","kind":"daily","start_date":"2026-11-03","steps":[{"id":"warmup","title":"热身"}]}}]}"""
        val (value, count) = make { _, index -> 200 to when (index) {
            1 -> text("一周大概能安排几天？有没有旧伤？")
            2 -> calls("update_guidance" to """{"stage":"advice","summary":"用户每周四天，目前没有旧伤，先讨论适合的训练方向。"}""", "submit_operations" to plan)
            else -> text("四天可以留出恢复的余地。我倾向先从容易坚持的组合聊起，先不把日程排满，你觉得呢？")
        } }
        value.send("我想健身"); settled(value)
        val id = value.send(answer); settled(value)
        val turn = db.dao().turn(id)!!
        assertEquals(3, count.get()); assertEquals("done", turn.state); assertNull(turn.frozenActions)
        assertTrue(db.dao().allPlans().isEmpty()); assertTrue(db.dao().allHistory().isEmpty())
        val reply = db.dao().message(turn.assistantMessageId)!!.text
        assertTrue(reply.contains("先不把日程排满")); assertFalse(reply.contains("新增计划"))
    }
    @Test fun learningANameDoesNotEndTheFitnessConversationOrCreateAPlan() = runBlocking {
        val (value, count) = make { _, index ->
            if (index == 1) {
                val user = runBlocking { db.dao().recentMessages(4).first { it.role == "user" } }
                200 to calls("remember_fact" to """{"content":"用户称呼是阿飞","kind":"fact","slot":"name","source_quote":"我叫阿飞","evidence":[{"source_type":"message","source_id":"${user.meta.id}","source_version":1,"module":"message"}]}""")
            } else 200 to text("阿飞，那我们慢慢聊。你这次更想改善哪方面？")
        }
        val id = value.send("我叫阿飞，我想健身"); settled(value)
        assertEquals(2, count.get()); assertEquals("done", db.dao().turn(id)!!.state)
        assertTrue(db.dao().memoryBySlot("name")!!.content.contains("阿飞"))
        assertTrue(db.dao().message(db.dao().turn(id)!!.assistantMessageId)!!.text.contains("慢慢聊"))
        assertTrue(db.dao().allPlans().isEmpty()); assertNotNull(db.dao().turn(id)!!.guidanceId)
    }
    @Test fun twoActionsFromOneMessageBecomeOneAtomicPlanProgressUpdate() = runBlocking {
        val plan = Plan(newMeta(epoch, id = "training", now = clock.millis()), "推日训练", PlanKind.DAY, "2026-11-03", "2026-11-03",
            stepsJson = json.encodeToString(listOf(PlanStep("warmup", "热身"), PlanStep("press", "推举"))))
        records.execute(MutationBatch("create-training", epoch, listOf(Mutation.Put(plan, 0))))
        val quote = "热身和推举都完成了"
        val actions = """{"actions":[{"client_ref":"warmup","op":"step_progress","module":"plan","id":"training","expected_version":1,"source_quote":"$quote","data":{"day":"2026-11-03","step_id":"warmup","done":true}},{"client_ref":"press","op":"step_progress","module":"plan","id":"training","expected_version":1,"source_quote":"$quote","data":{"day":"2026-11-03","step_id":"press","done":true}}]}"""
        val (value, count) = make { _, index -> 200 to if (index == 1) calls("submit_operations" to actions) else text("两个动作都打卡好了。") }
        val id = value.send(quote); settled(value)
        assertEquals("done", db.dao().turn(id)!!.state); assertTrue(db.dao().progress("training", "2026-11-03")!!.done)
        assertEquals(setOf("warmup", "press"), PlanContent.checked(db.dao().progress("training", "2026-11-03")))
        assertEquals(2L, db.dao().plan("training")!!.meta.version)
        assertEquals(1, db.dao().allHistory().count { it.action == "更新动作打卡" }); assertEquals(2, count.get())
    }
}
