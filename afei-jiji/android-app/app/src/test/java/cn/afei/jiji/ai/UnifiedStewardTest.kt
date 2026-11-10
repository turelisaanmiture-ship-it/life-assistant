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
import java.io.IOException
import java.time.*
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class) @Config(sdk = [35], application = Application::class)
class UnifiedStewardTest {
    private lateinit var db: AppDatabase
    private lateinit var settings: SettingsStore
    private lateinit var records: RecordService
    private lateinit var conversations: ConversationStore
    private var engine: StewardEngine? = null
    private val gate = WriteGate()
    private val json = Json { encodeDefaults = true; classDiscriminator = "recordType" }
    private val clock = Clock.fixed(Instant.parse("2026-11-10T02:47:00Z"), ZoneId.of("Asia/Shanghai"))
    private val count = AtomicInteger()
    @Before fun setup() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        db.dao().initialize(AppMeta(epoch = "unified")); gate.ready()
        settings = SettingsStore(context, json, db, gate)
        settings.update { AppSettings(model = "daily-model", contextMode = "balanced", fullAccess = true, externalAiAcknowledged = true) }
        records = RecordService(db, settings, gate, json, clock); conversations = ConversationStore(db, gate, clock)
    }
    @After fun close() = runBlocking { engine?.close(); delay(60); db.close() }
    private fun reply(text: String) = "data: " + buildJsonObject { put("choices", buildJsonArray { add(buildJsonObject {
        put("delta", buildJsonObject { put("content", text) }); put("finish_reason", "stop")
    }) }) } + "\n\ndata: [DONE]\n\n"
    private fun tools(vararg calls: Pair<String, JsonObject>) = "data: " + buildJsonObject { put("choices", buildJsonArray { add(buildJsonObject {
        put("delta", buildJsonObject { put("tool_calls", buildJsonArray { calls.forEachIndexed { index, call -> add(buildJsonObject {
            put("index", index); put("id", "call-${count.get()}-$index"); put("function", buildJsonObject { put("name", call.first); put("arguments", call.second.toString()) })
        }) } }) }); put("finish_reason", "tool_calls")
    }) }) } + "\n\ndata: [DONE]\n\n"
    private fun intent(text: String, mode: String, operations: List<TaskPermission> = emptyList(), defaults: Boolean = false, draft: Boolean = false, topic: String = "general", test: Boolean = false) = buildJsonObject {
        put("mode", mode); put("goal", text); put("source_quote", text); put("operations", json.encodeToJsonElement(operations))
        put("allow_defaults", defaults); put("test_only", test); put("topic", topic); put("use_draft", draft)
    }
    private fun operation(text: String, module: String, data: JsonObject, op: String = "add", id: String? = null, version: Long = 0, ref: String = module) = buildJsonObject {
        put("actions", buildJsonArray { add(buildJsonObject {
            put("client_ref", ref); put("op", op); put("module", module); put("source_quote", text); put("data", data)
            id?.let { put("id", it); put("expected_version", version) }
        }) })
    }
    private fun plan(text: String) = operation(text, "plan", buildJsonObject {
        put("title", "草案里的居家安排"); put("kind", "daily"); put("start_date", "2026-11-10"); put("clock", "20:00")
        put("repeat_weekdays", buildJsonArray { add(1); add(3); add(5) })
    })
    private fun note(text: String) = operation(text, "note", buildJsonObject { put("title", "训练备忘"); put("body", "按计划训练") })
    private fun make(response: (JsonObject, Int) -> String): StewardEngine {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request(); val b = okio.Buffer(); request.body!!.writeTo(b)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("controlled-unified-regression")
                .body(response(json.parseToJsonElement(b.readUtf8()).jsonObject, count.incrementAndGet()).toResponseBody("text/event-stream".toMediaType())).build()
        }.build()
        return StewardEngine(conversations, records, settings, object : ApiKeyStore { override fun read(address: String) = "test-only" },
            ChatClient(http, json), AiTools(records, json, clock), gate, json, clock).also { engine = it }
    }
    private suspend fun settled(value: StewardEngine) { withTimeout(25_000) { value.live.first { it == null } } }
    private fun task(id: String) = runBlocking { StewardTask.read(json, db.dao().turn(id)!!) }

    @Test fun aNaturalContinuationCanSaveTheExistingDraftWithoutACreateKeyword() = runBlocking {
        val first = "我想健身，做实验测试，先别创建计划，先聊聊。"
        val next = "刚才那套就用上，别再问了"
        assertFalse(PlanConversationIntent.wantsPlan(next))
        val engine = make { request, index -> when (index) {
            1 -> tools("update_guidance" to buildJsonObject { put("stage", "advice"); put("summary", "仅作实验的周一三五居家安排草案") }, "submit_operations" to plan(first))
            2 -> reply("我们先讨论这套实验草案。")
            3 -> tools(TaskTools.name to intent(next, "execute", listOf(TaskPermission("plan", "add")), defaults = true, draft = true, topic = "fitness", test = true))
            4 -> { assertTrue(request["messages"].toString().contains("草案里的居家安排")); tools("submit_operations" to plan(next)) }
            else -> reply("安排已经保存，首次执行日见记录卡。")
        } }
        engine.send(first); settled(engine); assertTrue(db.dao().allPlans().isEmpty())
        val id = engine.send(next); settled(engine)
        val saved = db.dao().allPlans().single(); assertEquals("20:00", saved.clock)
        assertEquals("2026-11-11", PlanSchedule(saved).nextDay(LocalDate.parse(saved.startDate)).toString())
        assertEquals("done", db.dao().turn(id)!!.state); assertTrue(task(id).complete)
        assertEquals(1, db.dao().taskBatches(listOf(id)).size)
    }

    @Test fun semanticCancellationDoesNotNeedOneOfTheLegacyRemovalWords() = runBlocking {
        val text = "这一套以后不用跟着我了"
        val plan = Plan(newMeta("unified", id = "old-plan", now = clock.millis()), "伸展安排", PlanKind.DAILY, "2026-11-10")
        records.execute(MutationBatch("seed-plan", "unified", listOf(Mutation.Put(plan, 0))))
        assertFalse(IntentPolicy.cancelsPlan(text))
        val engine = make { _, index -> when (index) {
            1 -> tools(TaskTools.name to intent(text, "execute", listOf(TaskPermission("plan", "delete"))))
            2 -> tools("query_records" to buildJsonObject { put("module", "plan"); put("id", "old-plan") })
            3 -> tools("cancel_plan" to buildJsonObject { put("id", "old-plan"); put("expected_version", 1); put("source_quote", text) })
            else -> reply("这套已经收起来了。")
        } }
        val id = engine.send(text); settled(engine)
        assertNotNull(db.dao().plan("old-plan")!!.meta.deletedAt); assertTrue(task(id).complete)
        assertEquals(1, db.dao().allHistory().count { it.actor == "AI" })
    }

    @Test fun fullAccessCanReadWriteVerifyAndWriteAgainEvenWithSmartOff() = runBlocking {
        settings.update { it.copy(contextMode = "economy") }
        val text = "晚上九点再练，顺手把那张字条写成：九点训练。"
        val plan = Plan(newMeta("unified", id = "training", now = clock.millis()), "训练", PlanKind.DAILY, "2026-11-10")
        val memo = Note(newMeta("unified", id = "memo", now = clock.millis()), "训练备忘", "旧内容")
        records.execute(MutationBatch("seed", "unified", listOf(Mutation.Put(plan, 0), Mutation.Put(memo, 0))))
        val engine = make { request, index ->
            assertEquals("disabled", request["thinking"]!!.jsonObject["type"]!!.jsonPrimitive.content)
            when (index) {
                1 -> tools(TaskTools.name to intent(text, "execute", listOf(TaskPermission("plan", "schedule"), TaskPermission("note", "update"))))
                2 -> tools("query_records" to buildJsonObject { put("module", "plan"); put("id", "training") })
                3 -> tools("adjust_plan" to buildJsonObject { put("id", "training"); put("expected_version", 1); put("op", "future_time"); put("day", "2026-11-10"); put("clock", "21:00"); put("source_quote", text) })
                4 -> { assertTrue(request["messages"].toString().contains("completed_batch_count")); tools("query_records" to buildJsonObject { put("module", "note"); put("id", "memo") }) }
                5 -> tools("submit_operations" to operation(text, "note", buildJsonObject { put("body", "九点训练。") }, "update", "memo", 1))
                else -> reply("训练时间和字条都改好了。")
            }
        }
        val id = engine.send(text); settled(engine)
        assertEquals(6, count.get()); assertEquals("done", db.dao().turn(id)!!.state)
        assertEquals("21:00", PlanSchedule(db.dao().plan("training")!!).timing(LocalDate.parse("2026-11-11")).clock)
        assertEquals("九点训练。", db.dao().note("memo")!!.body)
        assertEquals(2, db.dao().taskBatches(listOf(id)).size); assertTrue(task(id).pending.isEmpty()); assertTrue(task(id).complete)
    }

    @Test fun retryAfterTheSecondStepFailsKeepsTheFirstReceiptAndOnlyCompletesTheRemainder() = runBlocking {
        val text = "建一条周一三五的安排和一张训练备忘，时间你自行补全。"
        val engine = make { request, index -> when (index) {
            1 -> tools(TaskTools.name to intent(text, "execute", listOf(TaskPermission("plan", "add"), TaskPermission("note", "add")), defaults = true))
            2 -> tools("submit_operations" to plan(text))
            3 -> throw IOException("controlled interrupted continuation")
            4 -> { assertTrue(request["messages"].toString().contains("草案里的居家安排")); assertTrue(request["messages"].toString().contains("completed_batch_count")); tools("submit_operations" to note(text)) }
            else -> reply("安排和备忘都保存好了。")
        } }
        val id = engine.send(text); settled(engine)
        assertEquals("error", db.dao().turn(id)!!.state); assertEquals(1, db.dao().allPlans().size); assertTrue(db.dao().allNotes().isEmpty())
        assertEquals(listOf(TaskPermission("note", "add")), task(id).pending)
        engine.retry(id); settled(engine)
        assertEquals("done", db.dao().turn(id)!!.state); assertEquals(1, db.dao().allPlans().size); assertEquals(1, db.dao().allNotes().size)
        assertEquals(2, db.dao().taskBatches(listOf(id)).size); assertTrue(task(id).complete)
    }

    @Test fun anIdenticalWriteToolCanBeRetriedWithoutCreatingAnotherRecord() = runBlocking {
        val text = "帮我记一张训练备忘"
        val engine = make { _, index -> when (index) {
            1 -> tools(TaskTools.name to intent(text, "execute", listOf(TaskPermission("note", "add"))))
            2, 3 -> tools("submit_operations" to note(text))
            else -> reply("备忘已保存。")
        } }
        val id = engine.send(text); settled(engine)
        assertEquals(1, db.dao().allNotes().size); assertEquals(1, db.dao().taskBatches(listOf(id)).size)
        assertEquals(1, db.dao().allHistory().count { it.actor == "AI" }); assertTrue(task(id).complete)
    }

    @Test fun adviceUsesActualBudgetMemoryAndPersonaAndCannotQuietlyChangeTheQuota() = runBlocking {
        settings.update { it.copy(memoryEnabled = true) }
        val quota = Quota(newMeta("unified", id = "quota", now = clock.millis()), "month", 10000, "[]", false)
        val expense = LedgerEntry(newMeta("unified", id = "meal", now = clock.millis()), LedgerType.EXPENSE, 5500, "餐饮", "午餐", "2026-11-10")
        records.execute(MutationBatch("seed", "unified", listOf(Mutation.Put(quota, 0), Mutation.Put(expense, 0))))
        val memory = Memory(newMeta("unified", id = "style", now = clock.millis()).copy(version = 1), "回答简短一点，给我能做的第一步", MemoryKind.FACT, slot = "reply_style")
        db.dao().put(memory); db.dao().put(MemoryEvidence("style", "manual", "style-source", 1, "memory"))
        val text = "最近怎么老超支"
        val engine = make { request, index -> when (index) {
            1 -> tools(TaskTools.name to intent(text, "advice", topic = "budget"))
            2 -> {
                val content = request["messages"].toString()
                assertTrue(content.contains(memory.content)); assertTrue(content.contains("monthly_totals")); assertTrue(content.contains("55.00")); assertTrue(content.contains("主动补充一两点"))
                tools("submit_operations" to operation(text, "quota", buildJsonObject { put("amount", "500") }, "update", "quota", 1))
            }
            else -> reply("先看看餐饮这部分，挑一个容易坚持的调整就行。")
        } }
        val id = engine.send(text); settled(engine)
        assertEquals(10000L, db.dao().quota()!!.limitCents); assertTrue(db.dao().taskBatches(listOf(id)).isEmpty())
        assertEquals("done", db.dao().turn(id)!!.state); assertTrue(task(id).complete)
    }

    @Test fun smartModeUsesItsSelectedModelAndKeepsTheSameUserContext() = runBlocking {
        settings.update { it.copy(smartModel = "reasoning-model") }
        val engine = make { request, _ ->
            assertEquals("reasoning-model", request["model"]!!.jsonPrimitive.content)
            assertEquals("enabled", request["thinking"]!!.jsonObject["type"]!!.jsonPrimitive.content)
            reply("今天轻松聊聊。")
        }
        engine.send("你好"); settled(engine)
        assertEquals(1, count.get())
    }
}
