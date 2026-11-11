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
import org.robolectric.annotation.GraphicsMode
import java.time.*
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class) @Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StewardEngineTest {
    private lateinit var db: AppDatabase
    private lateinit var settings: SettingsStore
    private lateinit var records: RecordService
    private var engine: StewardEngine? = null
    private val gate = WriteGate()
    private val json = Json { encodeDefaults = true; classDiscriminator = "recordType" }
    private val clock = Clock.fixed(Instant.parse("2026-11-01T04:00:00Z"), ZoneId.of("Asia/Shanghai"))
    private val epoch = "test-epoch"
    @Before fun setup() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        db.dao().initialize(AppMeta(epoch = epoch)); gate.ready()
        settings = SettingsStore(context, json, db, gate)
        settings.update { AppSettings(model = "test-model", externalAiAcknowledged = true, memoryEnabled = true) }
        db.dao().put(db.dao().state().copy(contextCutoffAt = 0))
        records = RecordService(db, settings, gate, json, clock)
    }
    @After fun close() = runBlocking { engine?.close(); delay(50); db.close() }
    private fun makeEngine(reply: (Request, Int) -> Pair<Int, String>): Pair<StewardEngine, AtomicInteger> {
        val count = AtomicInteger()
        val http = OkHttpClient.Builder().addInterceptor { chain -> val request = chain.request(); val (status, body) = reply(request, count.incrementAndGet())
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("controlled-test").body(body.toResponseBody("text/event-stream".toMediaType())).build()
        }.build()
        val value = StewardEngine(ConversationStore(db, gate, clock), records, settings, object : ApiKeyStore {
            override fun read(address: String): String {
                assertNotEquals("Secret storage must not be accessed on the UI thread", android.os.Looper.getMainLooper(), android.os.Looper.myLooper())
                return "test-only-placeholder"
            }
        }, ChatClient(http, json), AiTools(records, json, clock), gate, json, clock)
        engine = value
        return value to count
    }
    private fun tools(arguments: String, name: String = "submit_operations"): String {
        val call = buildJsonObject {
            put("index", 0); put("id", "call-1")
            put("function", buildJsonObject { put("name", name); put("arguments", arguments) })
        }
        val choice = buildJsonObject {
            put("delta", buildJsonObject { put("tool_calls", JsonArray(listOf(call))) })
            put("finish_reason", "tool_calls")
        }
        return "data: " + buildJsonObject { put("choices", JsonArray(listOf(choice))) } + "\n\ndata: [DONE]\n\n"
    }
    private fun text(value: String) = "data: " + buildJsonObject { put("choices", buildJsonArray { add(buildJsonObject { put("delta", buildJsonObject { put("content", value) }); put("finish_reason", "stop") }) }) } + "\n\ndata: [DONE]\n\n"
    private suspend fun settled(value: StewardEngine) { withTimeout(15_000) { value.live.first { it == null } } }
    private fun add(ref: String, amount: String, quote: String) = """{"client_ref":"$ref","source_quote":"$quote","op":"add","module":"ledger","data":{"type":"expense","amount":"$amount","category":"伙食","note":"$ref","date":"2026-11-01"}}"""

    @Test fun anInitialFitnessRequestDoesNotReceivePersonaExamplesAsPastUserSpeech() = runBlocking {
        settings.update { it.copy(persona = it.persona.copy(examples = LegacyPersonaExamples.defaults), personaExamplesVersion = 0) }
        val captured = java.util.concurrent.atomic.AtomicReference<JsonObject>()
        val (engine, calls) = makeEngine { request, _ -> captured.set(body(request)); 200 to text("你想以减脂还是增强体力为主？") }
        val input = "帮我设计一个健身计划"
        engine.send(input); settled(engine)
        val messages = captured.get()["messages"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf(input), messages.filter { it["role"]!!.jsonPrimitive.content == "user" }.map(ChatInput::text))
        assertFalse(messages.any { it["role"]!!.jsonPrimitive.content == "assistant" })
        assertFalse(messages.any { ChatInput.text(it).contains("今天别劝我了") })
        assertTrue(settings.read().persona.examples.isEmpty())
        assertEquals(1, calls.get()); assertTrue(db.dao().allPlans().isEmpty()); assertTrue(db.dao().allHistory().isEmpty())
    }

    @Test fun clearingRemovesOldRawConversationFromTheActualRequestButKeepsSavedMemory() = runBlocking {
        settings.update { it.copy(contextMode = "balanced") }
        db.dao().put(db.dao().state().copy(contextCutoffAt = 0))
        val conversations = ConversationStore(db, gate, clock)
        val old = conversations.create("我不吃香菜，今天去了青石镇")
        conversations.persist(old.copy(state = "done"), "青石镇那家店我记着。")
        db.dao().put(Memory(newMeta(epoch, id = "diet", now = clock.millis()).copy(version = 1), "我不吃香菜", MemoryKind.FACT))
        db.dao().put(MemoryEvidence("diet", "message", old.userMessageId, 1, "memory"))
        val captured = java.util.concurrent.atomic.AtomicReference<JsonObject>()
        val (engine, _) = makeEngine { request, _ -> captured.set(body(request)); 200 to text("可以，避开香菜。") }
        engine.clearConversation()
        engine.send("香菜这类忌口你还记得吗？"); settled(engine)
        val messages = captured.get()["messages"]!!.jsonArray.map { it.jsonObject }
        assertTrue(messages.any { ChatInput.text(it).contains("我不吃香菜") })
        assertFalse(messages.any { ChatInput.text(it).contains("青石镇") || ChatInput.text(it).startsWith(ContextBudget.HISTORY) || ChatInput.text(it).startsWith(ContextBudget.RECALL) })
        assertEquals(1, messages.count { it["role"]!!.jsonPrimitive.content == "user" })
        assertTrue(db.dao().message(old.userMessageId)!!.archived)
        assertNotNull(db.dao().memory("diet"))
    }

    @Test fun aPhotoCanReachTheUnifiedWritePathAndItsBytesRemainAvailableForTheFinalReply() = runBlocking {
        val requests = java.util.concurrent.CopyOnWriteArrayList<JsonObject>()
        val image = testChatImage()
        val input = "这张收据帮我记账"
        val (engine, calls) = makeEngine { request, index ->
            requests += body(request)
            200 to if (index == 1) tools("{\"actions\":[${add("午饭", "12.34", input)}]}") else text("午饭记好了。")
        }
        engine.send(input, listOf(image)); settled(engine)
        assertEquals(2, calls.get()); assertEquals(1234L, db.dao().allLedger().single().cents)
        assertEquals(1, db.dao().allImages().size)
        for (request in requests) {
            val source = request["messages"]!!.jsonArray.map { it.jsonObject }.last { it["role"]!!.jsonPrimitive.content == "user" }
            assertEquals(input, ChatInput.text(source)); assertEquals(1, ChatInput.imageCount(source))
            assertEquals(image.dataUrl(), source["content"]!!.jsonArray[1].jsonObject["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content)
        }
        assertEquals("done", db.dao().allTurns().single().state)
    }

    @Test fun aRejectedPhotoRequestKeepsThePictureAndDoesNotEchoProviderInternals() = runBlocking {
        val (engine, calls) = makeEngine { _, _ -> 400 to "{\"error\":{\"message\":\"server-echo-sensitive-detail image unsupported\"}}" }
        engine.send("请看看这张图片", listOf(testChatImage())); settled(engine)
        assertEquals(1, calls.get()); assertEquals(1, db.dao().allImages().size)
        val turn = db.dao().allTurns().single()
        assertEquals("error", turn.state); assertTrue(turn.error!!.contains("图片"))
        assertFalse(turn.error!!.contains("server-echo-sensitive-detail"))
        assertTrue(db.dao().allLedger().isEmpty()); assertTrue(db.dao().allHistory().isEmpty())
    }

    @Test fun aPictureWithoutARecordingRequestCannotSilentlyCreateAnExpense() = runBlocking {
        val images = listOf(testChatImage())
        val caption = ChatInput.caption("", images)
        val (engine, calls) = makeEngine { _, index ->
            200 to if (index == 1) tools("{\"actions\":[${add("午饭", "12.34", caption)}]}") else text("图片看完了，需要记录时再告诉我。")
        }
        engine.send("", images); settled(engine)
        assertEquals(2, calls.get()); assertTrue(db.dao().allLedger().isEmpty()); assertTrue(db.dao().allHistory().isEmpty())
        assertEquals(1, db.dao().allImages().size); assertEquals("done", db.dao().allTurns().single().state)
    }

    @Test fun providerContextOverflowRetriesOnceWithoutReplayingOrDeletingOriginalHistory() = runBlocking {
        settings.update { it.copy(contextMode = "balanced") }
        db.dao().put(db.dao().state().copy(contextCutoffAt = 0))
        val before = clock.millis() - 60_000
        db.dao().put(Message(newMeta(epoch, id = "old-user", now = before), "user", "青石镇今天的日常", "old"))
        db.dao().put(Message(newMeta(epoch, id = "old-assistant", now = before + 1), "assistant", "今天镇上怎么样？", "old"))
        val payloads = java.util.concurrent.CopyOnWriteArrayList<JsonObject>()
        val (engine, calls) = makeEngine { request, index ->
            payloads += body(request)
            if (index == 1) 400 to "{\"error\":{\"code\":\"context_length_exceeded\"}}" else 200 to text("好呀，今天在镇上过得怎么样？")
        }
        val input = "青石镇今天不记账，只想聊天"
        engine.send(input); settled(engine)
        assertEquals(3, calls.get())
        val first = payloads[0]["messages"]!!.jsonArray.toString(); val second = payloads.last()["messages"]!!.jsonArray.toString()
        assertEquals(1, db.dao().allConversationNotes().size)
        assertTrue(first.contains(ContextBudget.HISTORY)); assertTrue(first.contains(input)); assertTrue(second.contains(input))
        assertFalse(second.contains(ContextBudget.HISTORY)); assertFalse(second.contains(ContextBudget.RECALL))
        assertTrue(db.dao().allLedger().isEmpty()); assertNotNull(db.dao().message("old-user")); assertNotNull(db.dao().message("old-assistant"))
        assertEquals("done", db.dao().allTurns().single().state)
    }

    @Test fun aHistoricalUserSearchIsReadOnlyAndCanFinishTheConversation() = runBlocking {
        settings.update { it.copy(contextMode = "balanced") }
        db.dao().put(db.dao().state().copy(contextCutoffAt = 0))
        db.dao().put(Message(newMeta(epoch, id = "old-bicycle", now = clock.millis() - 365L * 86_400_000), "user", "去年在青石镇修过自行车", null))
        val payloads = java.util.concurrent.CopyOnWriteArrayList<JsonObject>()
        val (engine, calls) = makeEngine { request, index ->
            payloads += body(request)
            200 to if (index == 1) tools("{\"text\":\"青石镇自行车\"}", "search_user_history") else text("找到之前的原话了，你当时说在青石镇修过自行车。")
        }
        engine.send("我之前在哪里修过自行车？"); settled(engine)
        assertEquals(2, calls.get()); assertTrue(payloads[1].toString().contains("old-bicycle"))
        assertEquals("done", db.dao().allTurns().single().state)
        assertTrue(db.dao().allLedger().isEmpty()); assertTrue(db.dao().allHistory().isEmpty())
    }

    private val previousText = "今天吃了炸鸡花了20块钱然后买了5块钱的水"
    @Test fun correctingTheMealAndRetractingWaterChangesTheOriginalRowsRatherThanAddingNewOnes() = runBlocking {
        var mealId = ""; var waterId = ""
        val (engine, calls) = makeEngine { request, index -> 200 to when (index) {
            1 -> tools("""{"actions":[{"client_ref":"饭","source_quote":"饭25","op":"add","module":"ledger","data":{"amount":"25","category":"餐饮","note":"饭"}},{"client_ref":"水","source_quote":"水3","op":"add","module":"ledger","data":{"amount":"3","category":"餐饮","note":"水"}}]}""")
            2 -> text("两笔记好了。")
            3 -> {
                assertTrue(body(request).toString().contains(mealId)); assertTrue(body(request).toString().contains(waterId))
                tools("""{"actions":[{"client_ref":"改饭","source_quote":"饭其实28","op":"update","module":"ledger","id":"$mealId","expected_version":1,"data":{"amount":"28"}},{"client_ref":"撤水","source_quote":"水没买","op":"delete","module":"ledger","id":"$waterId","expected_version":1}]}""")
            }
            else -> text("饭钱改成28，水撤掉了。")
        } }
        engine.send("饭25，水3"); settled(engine)
        mealId = db.dao().allLedger().single { it.note == "饭" }.meta.id
        waterId = db.dao().allLedger().single { it.note == "水" }.meta.id
        engine.send("饭其实28，水没买"); settled(engine)
        assertTrue(db.dao().allTurns().any { it.state == "awaiting_confirmation" })
        engine.send("对"); settled(engine)
        assertEquals(4, calls.get()); assertEquals(2, db.dao().allLedger().size)
        assertEquals(2800L, db.dao().ledger(mealId)!!.cents); assertNotNull(db.dao().ledger(waterId)!!.meta.deletedAt)
        assertEquals(4, db.dao().allHistory().size)
    }
    @Test fun aFreshClientReferenceCannotTurnACorrectionIntoAnotherExpense() = runBlocking {
        seedPaidExpenses()
        val turn = ConversationStore(db, gate, clock).create("炸鸡其实28")
        val call = RawToolCall("bad", "submit_operations", """{"actions":[{"client_ref":"fresh","source_quote":"炸鸡其实28","op":"add","module":"ledger","data":{"amount":"28","note":"炸鸡"}}]}""")
        assertTrue(runCatching { AiTools(records, json, clock).mutations(listOf(call), turn, "炸鸡其实28") }.isFailure)
        assertEquals(2, db.dao().allLedger().size)
    }
    @Test fun offlineRawMessagesMakeNoModelCallAndAnExplicitContinuationWritesExactlyOnce() = runBlocking {
        val (engine, calls) = makeEngine { _, index -> 200 to if (index == 1) tools("{\"actions\":[${add("午饭", "12", "午饭12元")}]}") else text("午饭记好了。") }
        val id = engine.queue("午饭12元"); val original = db.dao().turn(id)!!
        assertEquals("queued", original.state); assertEquals(0, calls.get()); assertTrue(db.dao().allLedger().isEmpty())
        db.dao().put(db.dao().state().let { it.copy(generation = it.generation + 1) })
        engine.retry(id, recheck = true); settled(engine)
        assertEquals(original.localDate, db.dao().turn(id)!!.localDate); assertEquals(original.createdAt, db.dao().turn(id)!!.createdAt)
        engine.retry(id, recheck = true); settled(engine)
        assertEquals(1, db.dao().allLedger().size); assertEquals(1, db.dao().allBatches().size); assertEquals(3, calls.get())
    }
    @Test fun anUnconfiguredSendPreservesTheTaskWithoutClaimingItWasRecorded() = runBlocking {
        settings.update { it.copy(externalAiAcknowledged = false) }
        val (engine, calls) = makeEngine { _, _ -> error("This must remain local") }
        val id = engine.send("午饭12元")
        assertEquals("queued", db.dao().turn(id)!!.state); assertEquals(0, calls.get()); assertTrue(db.dao().allLedger().isEmpty())
        engine.cancelPending(id); assertEquals("cancelled", db.dao().turn(id)!!.state)
    }
    @Test fun aggregateAnswersKeepInspectableSourceReferences() = runBlocking {
        seedPaidExpenses()
        val (engine, _) = makeEngine { _, index -> 200 to if (index == 1) tools("""{"module":"ledger","from":"2026-11-01","until":"2026-11-01","aggregate":true}""", "query_records") else text("今天支出25元。") }
        val id = engine.send("今天支出多少"); settled(engine)
        val refs = json.decodeFromString<List<ReadSource>>(db.dao().turn(id)!!.readRefsJson)
        assertEquals("ledger", refs.single { it.module == "ledger" && it.count != null }.module); assertEquals(2L, refs.single { it.module == "ledger" && it.count != null }.count); assertEquals("2026-11-01", refs.single { it.module == "ledger" && it.count != null }.from)
        assertFalse(db.dao().turn(id)!!.readRefsJson.contains("炸鸡"))
    }
    @Test fun pausingACompletedDailyPlanSurvivesATitleChangeAndStopsTheWeeksReminders() = runBlocking {
        completedDailyPlan()
        val rename = "喝水计划标题改成按时喝水"
        val (engine, calls) = makeEngine { _, index -> 200 to when (index) {
            1 -> tools("""{"id":"daily-water","expected_version":2,"op":"pause","day":"2026-11-01","until":"2026-11-07","source_quote":"喝水计划暂停一周"}""", "adjust_plan")
            3 -> tools("""{"actions":[{"client_ref":"rename","op":"update","module":"plan","id":"daily-water","expected_version":3,"source_quote":"$rename","data":{"title":"按时喝水"}}]}""")
            else -> text(if (index == 2) "暂停到11月7日。" else "名称改好了。")
        } }
        engine.send("喝水计划暂停一周"); settled(engine)
        assertEquals(2L, db.dao().plan("daily-water")!!.meta.version)
        engine.send("确认"); settled(engine)
        assertEquals(2, calls.get()); assertEquals(3L, db.dao().plan("daily-water")!!.meta.version)
        assertTrue(db.dao().progress("daily-water", "2026-11-01")!!.done)
        val current = AiTools(records, json, clock).document(db.dao().plan("daily-water")!!)
        assertTrue(current["recent_adjustments"]!!.toString().contains("pause"))
        assertTrue(current["occurrences"]!!.toString().contains("paused"))
        assertEquals("2026-11-08", db.dao().pendingReminders().single { it.objectId == "daily-water" }.day)
        val paused = db.dao().plan("daily-water")!!
        engine.send(rename); settled(engine)
        val renamed = db.dao().plan("daily-water")!!
        assertEquals(4, calls.get()); assertEquals(4L, renamed.meta.version)
        assertEquals("按时喝水", renamed.title); assertEquals(paused.adjustmentsJson, renamed.adjustmentsJson)
        assertTrue(db.dao().progress("daily-water", "2026-11-01")!!.done)
        assertEquals("2026-11-08", db.dao().pendingReminders().single { it.objectId == "daily-water" }.day)
    }
    private val incomeText = "然后跑外卖赚了100"
    private fun ledger(ref: String, amount: String, note: String, quote: String?, type: String = "expense"): String = buildJsonObject {
        put("client_ref", ref); put("op", "add"); put("module", "ledger")
        if (quote != null) put("source_quote", quote)
        put("data", buildJsonObject { put("type", type); put("amount", amount); put("note", note); put("category", if (type == "income") "兼职收入" else "餐饮"); put("date", "2026-11-01") })
    }.toString()
    private fun income() = ledger("income", "100", "跑外卖", incomeText, "income")
    private fun replay(quote: String?) = "{\"actions\":[${ledger("new-chicken-id", "20", "炸鸡", quote)},${ledger("new-water-id", "5", "水", quote)},${ledger("income", "100", "跑外卖", quote, "income")}] }"
    private fun body(request: Request): JsonObject = request.body!!.let { val buffer = okio.Buffer(); it.writeTo(buffer); json.parseToJsonElement(buffer.readUtf8()).jsonObject }
    @Test fun longConversationUsesPersonaAndOneForegroundSourceBoundSummary() = runBlocking {
        settings.update { it.copy(persona = it.persona.copy(name = "阿飞", identity = "熟悉日常的记录管家")) }
        val conversations = ConversationStore(db, gate, clock)
        repeat(20) { index -> val turn = conversations.create("过去的话题$index，" + "这是之前的生活琐事。".repeat(20)); conversations.persist(turn.copy(state = "done"), "之前的回应。".repeat(20)) }
        val captured = java.util.concurrent.atomic.AtomicReference<JsonObject>()
        val (engine, calls) = makeEngine { request, _ -> captured.set(body(request)); 200 to text("嗯，今天怎么样？") }
        engine.send("聊聊今天吧"); settled(engine)
        assertEquals(2, calls.get()); assertTrue(db.dao().allHistory().isEmpty())
        assertEquals(1, db.dao().allConversationNotes().size)
        val payload = captured.get(); val messages = payload["messages"]!!.jsonArray.map { it.jsonObject }
        val system = messages.filter { it["role"]!!.jsonPrimitive.content == "system" }.joinToString { it["content"]!!.jsonPrimitive.content }
        assertTrue(system.contains("阿飞")); assertTrue(system.contains("熟悉日常的记录管家"))
        assertTrue(ContextBudget.estimate(messages, payload["tools"]!!.jsonArray) <= ContextBudget.requestLimit("economy", messages, payload["tools"]!!.jsonArray))
        val history = messages.filter { it["content"]?.jsonPrimitive?.contentOrNull?.startsWith(ContextBudget.HISTORY) == true }
        assertTrue(history.isNotEmpty() && history.size <= 8)
        assertTrue(history.sumOf { ContextBudget.estimate(listOf(it), null) } <= ContextBudget.limits("economy").history)
        assertTrue(messages.any { ChatInput.text(it).contains("本轮压缩后的对话衔接") })
        history.forEach {
            val rows = json.parseToJsonElement(it["content"]!!.jsonPrimitive.content.removePrefix(ContextBudget.HISTORY)).jsonArray
            assertEquals(setOf("user", "assistant"), rows.map { row -> row.jsonObject["role"]!!.jsonPrimitive.content }.toSet())
        }
        val current = db.dao().allMessages().single { it.role == "user" && it.text == "聊聊今天吧" }
        assertEquals("done", db.dao().turn(current.turnId!!)!!.state)
    }
    @Test fun theMemorySwitchBlocksRecallAndNewFactsWhileLedgerQueriesRemainAvailable() = runBlocking {
        val memory = Memory(newMeta(epoch, id = "private", now = clock.millis()).copy(version = 1), "个人秘密暗号", MemoryKind.FACT)
        db.dao().put(memory); db.dao().put(MemoryEvidence(memory.meta.id, "manual", "source", 1, "memory"))
        settings.update { it.copy(memoryEnabled = false) }
        val (engine, _) = makeEngine { request, _ ->
            val payload = body(request); val definitions = payload["tools"]!!.jsonArray.map { it.jsonObject["function"]!!.jsonObject }
            val names = definitions.map { it["name"]!!.jsonPrimitive.content }
            assertTrue("query_records" in names); assertFalse("remember_fact" in names); assertFalse("search_user_history" in names); assertFalse("set_conversation_tone" in names)
            val query = definitions.single { it["name"]!!.jsonPrimitive.content == "query_records" }.toString()
            assertFalse(query.contains("\"memory\"")); assertFalse(payload.toString().contains("个人秘密暗号"))
            200 to text("可以，按实际记录来。")
        }
        engine.send("查看我本月的支出"); settled(engine)
        assertTrue(db.dao().allMemories().single().valid)
        val bad = Mutation.Remember(memory.copy(meta = newMeta(epoch, id = "forbidden")), listOf(MemoryEvidence("forbidden", "manual", "fake", 1, "memory")), 0)
        assertTrue(runCatching { records.execute(MutationBatch("blocked-memory", epoch, listOf(bad), "AI")) }.isFailure)
    }
    @Test fun automaticFactsSaveTheUsersQuoteInsteadOfAnInventedModelSummary() = runBlocking {
        val quote = "我希望你回答简洁一点"
        val (engine, _) = makeEngine { request, index ->
            if (index == 1) {
                val prompt = body(request)["messages"]!!.jsonArray.first().jsonObject["content"]!!.jsonPrimitive.content
                val sourceId = Regex("可信用户消息ID=([^，]+)").find(prompt)!!.groupValues[1]
                200 to tools("""{"content":"用户脾气暴躁而且从事外卖工作","kind":"fact","slot":"reply_style","source_quote":"$quote","evidence":[{"source_type":"message","source_id":"$sourceId","source_version":1,"module":"message"}]}""", "remember_fact")
            } else 200 to text("好，我说简洁些。")
        }
        engine.send(quote); settled(engine)
        assertEquals(quote, db.dao().memoryBySlot("reply_style")!!.content)
    }
    @Test fun aChangedOccupationUpdatesOneFactAndOnlyTheNewEvidenceCanInvalidateIt() = runBlocking {
        val (engine, calls) = makeEngine { request, index ->
            val messages = body(request)["messages"]!!.jsonArray.map { it.jsonObject }
            val prompt = messages.first()["content"]!!.jsonPrimitive.content
            if (index == 1 || index == 3) {
                val sourceId = Regex("可信用户消息ID=([^，]+)").find(prompt)!!.groupValues[1]
                val quote = messages.last()["content"]!!.jsonPrimitive.content
                200 to tools("""{"content":"$quote","kind":"fact","slot":"occupation","source_quote":"$quote","evidence":[{"source_type":"message","source_id":"$sourceId","source_version":1,"module":"message"}]}""", "remember_fact")
            } else {
                if (index >= 4) {
                    val memory = messages.filter { it["content"]!!.jsonPrimitive.content.startsWith(ContextBudget.MEMORY) }.joinToString { it["content"]!!.jsonPrimitive.content }
                    assertTrue(memory.contains("现在做仓管")); assertFalse(memory.contains("我目前跑外卖"))
                }
                200 to text("好，按你现在的情况来。")
            }
        }
        engine.send("我目前跑外卖"); settled(engine)
        val first = db.dao().memoryBySlot("occupation")!!
        val firstSource = db.dao().evidence(first.meta.id).single().sourceId
        engine.send("现在做仓管，不跑外卖了"); settled(engine)
        assertEquals(1, db.dao().allMemories().size)
        assertEquals(first.meta.id, db.dao().memoryBySlot("occupation")!!.meta.id)
        val oldSource = db.dao().message(firstSource)!!
        records.execute(MutationBatch("delete-old-source", epoch, listOf(Mutation.Delete("message", firstSource, oldSource.meta.version))))
        assertTrue(db.dao().memoryBySlot("occupation")!!.valid)
        engine.send("今天有点累"); settled(engine)
        assertEquals(5, calls.get())
    }
    @Test fun disablingMemoryRemovesItsToolsAndFactsFromTheOutgoingContext() = runBlocking {
        MemoryService(records, json, clock).correct(null, "不想外发的个人偏好", MemoryKind.FACT)
        settings.update { it.copy(allowedModules = it.allowedModules - "memory") }
        val (engine, calls) = makeEngine { request, _ ->
            val input = body(request); val schemas = input["tools"]!!.jsonArray
            val names = schemas.map { it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content }
            assertTrue(names.none { it in setOf("remember_fact", "forget_memory", "set_conversation_tone") })
            assertFalse(input["messages"].toString().contains("不想外发的个人偏好"))
            200 to text("好，随便聊聊。")
        }
        engine.send("你好"); settled(engine)
        assertEquals(1, calls.get())
    }
    @Test fun searchingOldMemoryDoesNotDependOnTheFiftyMostRecentlyUpdatedRows() = runBlocking {
        val old = Memory(newMeta(epoch, id = "old-fact", now = 1).copy(version = 1), "小时候住过南山村", MemoryKind.FACT)
        db.dao().put(old); db.dao().put(MemoryEvidence(old.meta.id, "manual", "old-source", 1, "memory"))
        repeat(55) { index -> val row = Memory(newMeta(epoch, id = "recent-$index", now = clock.millis()).copy(version = 1), "近期印象$index", MemoryKind.FACT); db.dao().put(row); db.dao().put(MemoryEvidence(row.meta.id, "manual", "manual-$index", 1, "memory")) }
        val tools = AiTools(records, json, clock)
        assertFalse(tools.relevantMemories(settings.read(), LocalDate.now(clock)).any { it.meta.id == old.meta.id })
        val found = tools.query(buildJsonObject { put("module", "memory"); put("text", "南山村") }, settings.read(), LocalDate.now(clock))
        assertTrue(found.contains("小时候住过南山村"))
        val byId = tools.query(buildJsonObject { put("module", "memory"); put("id", old.meta.id) }, settings.read(), LocalDate.now(clock))
        assertTrue(byId.contains("小时候住过南山村"))
    }
    private suspend fun seedPaidExpenses(): AiTurn {
        val conversations = ConversationStore(db, gate, clock)
        val turn = conversations.create(previousText)
        val items = listOf("炸鸡" to 2000L, "水" to 500L).map { (note, cents) ->
            Mutation.Put(LedgerEntry(newMeta(epoch, "AI", note, turn.createdAt), LedgerType.EXPENSE, cents, "餐饮", note, turn.localDate, zoneId = turn.zoneId), 0)
        }
        records.execute(MutationBatch("auto:${turn.id}", epoch, items, "AI", turn.id, generation = turn.generation))
        conversations.persist(db.dao().turn(turn.id)!!.copy(state = "done"), "两笔已保存，共25元。")
        return turn
    }
    private suspend fun assertOnlyNewIncome(first: AiTurn) {
        val rows = db.dao().allLedger()
        assertEquals(3, rows.size)
        assertEquals(2500L, rows.filter { it.type == LedgerType.EXPENSE }.sumOf { it.cents })
        assertEquals(10000L, rows.filter { it.type == LedgerType.INCOME }.sumOf { it.cents })
        assertEquals(1, rows.count { it.note == "炸鸡" }); assertEquals(1, rows.count { it.note == "水" })
        val current = db.dao().allTurns().single { it.id != first.id }
        assertEquals(1, db.dao().batchEvents(current.batchId!!).size)
        assertEquals(3, db.dao().allHistory().size)
    }

    @Test fun phoneTimeIsAvailableInEveryRequestAndThroughAReadOnlyTool() = runBlocking {
        val (engine, calls) = makeEngine { request, index ->
            val content = body(request)["messages"]!!.jsonArray.joinToString { it.jsonObject["content"]!!.jsonPrimitive.content }
            assertTrue(content.contains("2026-11-01T12:00:00")); assertTrue(content.contains("Asia/Shanghai")); assertTrue(content.contains("+08:00"))
            if (index == 2) assertTrue(content.contains("用户手机系统时钟"))
            200 to if (index == 1) tools("{}", "get_current_time") else text("现在是12:00。")
        }
        engine.send("现在几点"); settled(engine)
        assertEquals(2, calls.get()); assertTrue(db.dao().allHistory().isEmpty()); assertTrue(db.dao().allLedger().isEmpty())
    }

    @Test fun currentMeasurementUsesTheSendTimeAndLedgerCardsAlwaysExposeRecordedTime() = runBlocking {
        settings.update { it.copy(allowedModules = it.allowedModules + "measurement") }
        val message = "体重80公斤，吃饭25元"
        val (engine, _) = makeEngine { _, index -> 200 to if (index == 1) tools("""{"actions":[{"client_ref":"weight","source_quote":"体重80公斤","op":"add","module":"measurement","data":{"weight":"80"}},{"client_ref":"meal","source_quote":"吃饭25元","op":"add","module":"ledger","data":{"amount":"25","note":"吃饭"}}]}""") else text("体重和饭钱记好了。") }
        engine.send(message); settled(engine)
        assertEquals("2026-11-01T12:00", db.dao().allMeasurements().single().measuredAt)
        val row = db.dao().allLedger().single(); assertNull(row.occurredTime)
        assertTrue(cn.afei.jiji.app.recordText(row).contains("录入：2026-11-01 12:00"))
        assertTrue(AiTools(records, json, clock).document(row)["recorded_at"]!!.jsonPrimitive.content.endsWith("+08:00"))
    }

    @Test fun aTimeOnlyReplyCompletesTheRecentUnsavedWeightAndHeightWithoutRequiringRepetition() = runBlocking {
        settings.update { it.copy(allowedModules = it.allowedModules + setOf("measurement", "profile")) }
        db.dao().put(db.dao().state().copy(contextCutoffAt = 0))
        val conversations = ConversationStore(db, gate, clock)
        val original = conversations.create("体重80公斤，身高170厘米")
        conversations.persist(original.copy(state = "done"), "想记在哪个时间？")
        val source = original.userMessageId
        val actions = """{"actions":[{"client_ref":"weight","source_quote":"12.55","source_message_id":"$source","op":"add","module":"measurement","data":{"weight":"80","measured_at":"2026-11-01T12:55"}},{"client_ref":"height","source_quote":"12.55","source_message_id":"$source","op":"add","module":"profile","data":{"height":"170"}}]}"""
        val (engine, _) = makeEngine { _, index -> 200 to if (index == 1) tools(actions) else text("接上了，体重80公斤、身高170，记在12:55。") }
        engine.send("12.55"); settled(engine)
        assertEquals("2026-11-01T12:55", db.dao().allMeasurements().single().measuredAt)
        assertEquals(80000L, db.dao().allMeasurements().single().weightGrams); assertEquals(1700, db.dao().profile()!!.heightMm)
        assertEquals(2, db.dao().allHistory().size)
        val turn = conversations.create("12.55")
        assertTrue(runCatching { AiTools(records, json, clock).mutations(listOf(RawToolCall("again", "submit_operations", actions)), turn, "12.55") }.isFailure)
        assertEquals(1, db.dao().allMeasurements().size)
    }

    @Test fun aTimeSupplementCannotReplayACommittedHealthRequestOrReferenceAnAssistant() = runBlocking {
        settings.update { it.copy(allowedModules = it.allowedModules + "measurement") }
        db.dao().put(db.dao().state().copy(contextCutoffAt = 0))
        val conversations = ConversationStore(db, gate, clock)
        val original = conversations.create("体重80公斤")
        records.execute(MutationBatch("auto:${original.id}", epoch, listOf(Mutation.Put(Measurement(newMeta(epoch, "AI", "paid-weight", original.createdAt), "2026-11-01T12:00", original.zoneId, 80000), 0)), "AI", original.id, generation = original.generation))
        conversations.persist(db.dao().turn(original.id)!!.copy(state = "done"), "记好了")
        val turn = conversations.create("12.55"); val ai = AiTools(records, json, clock)
        for (source in listOf(original.userMessageId, original.assistantMessageId)) {
            val args = """{"actions":[{"client_ref":"replay","source_quote":"12.55","source_message_id":"$source","op":"add","module":"measurement","data":{"weight":"80","measured_at":"2026-11-01T12:55"}}]}"""
            assertTrue(runCatching { ai.mutations(listOf(RawToolCall("replay", "submit_operations", args)), turn, "12.55") }.isFailure)
        }
        assertEquals(1, db.dao().allMeasurements().size)
    }

    @Test fun aDottedTimeCanUpdateAnExistingMeasurementInsteadOfCreatingAnother() = runBlocking {
        settings.update { it.copy(allowedModules = it.allowedModules + "measurement") }
        records.execute(MutationBatch("seed-measure", epoch, listOf(Mutation.Put(Measurement(newMeta(epoch, id = "measure"), "2026-11-01T12:00", "Asia/Shanghai", 80000), 0))))
        val turn = ConversationStore(db, gate, clock).create("12.55")
        val args = """{"actions":[{"client_ref":"time","source_quote":"12.55","op":"update","module":"measurement","id":"measure","expected_version":1,"data":{"measured_at":"2026-11-01T12:55"}}]}"""
        val changes = AiTools(records, json, clock).mutations(listOf(RawToolCall("time", "submit_operations", args)), turn, "12.55")
        records.execute(MutationBatch("time-fix", epoch, changes, "AI", turn.id, generation = turn.generation))
        assertEquals(1, db.dao().allMeasurements().size); assertEquals("2026-11-01T12:55", db.dao().allMeasurements().single().measuredAt)
    }

    @Test fun aTimeOnlyQuoteCannotAuthorizeAnUnlinkedNewMeasurementOrChangeAmounts() = runBlocking {
        settings.update { it.copy(allowedModules = it.allowedModules + "measurement") }
        val turn = ConversationStore(db, gate, clock).create("12.55")
        val args = """{"actions":[{"client_ref":"unlinked","source_quote":"12.55","op":"add","module":"measurement","data":{"weight":"80","measured_at":"2026-11-01T12:55"}}]}"""
        assertTrue(runCatching { AiTools(records, json, clock).mutations(listOf(RawToolCall("unlinked", "submit_operations", args)), turn, "12.55") }.isFailure)
        assertTrue(db.dao().allMeasurements().isEmpty()); assertTrue(db.dao().allHistory().isEmpty())
    }

    @Test fun modelSelectedToneCarriesToTheNextReplyWithoutWritingBusinessHistoryAndDeletedSourcesInvalidateIt() = runBlocking {
        val (engine, calls) = makeEngine { request, index ->
            val content = body(request)["messages"]!!.jsonArray.joinToString { it.jsonObject["content"]!!.jsonPrimitive.content }
            if (index == 2 || index == 3) assertTrue(content.contains("\"mood\":\"quiet\""))
            if (index == 4) assertTrue(content.contains("\"conversation_tone\":null"))
            200 to if (index == 1) tools("""{"mood":"quiet","intensity":80,"source_quote":"今天很累，别念我了"}""", "set_conversation_tone") else text("嗯，先歇会儿，我少说两句。")
        }
        engine.send("今天很累，别念我了"); settled(engine)
        val firstSource = db.dao().allMessages().single { it.role == "user" }
        assertTrue(db.dao().allHistory().isEmpty()); assertEquals("quiet", settings.readTone()!!.mood)
        engine.send("就坐一会儿"); settled(engine)
        records.execute(MutationBatch("delete-tone-source", epoch, listOf(Mutation.Delete("message", firstSource.meta.id, firstSource.meta.version))))
        engine.send("现在聊别的"); settled(engine)
        assertEquals(4, calls.get()); assertTrue(db.dao().allLedger().isEmpty())
    }

    @Test fun aNewIncomeDoesNotReplayPreviouslyPaidChickenAndWaterWithNewOperationIds() = runBlocking {
        val first = seedPaidExpenses()
        val (engine, calls) = makeEngine { request, index ->
            if (index == 1) {
                val messages = body(request)["messages"]!!.jsonArray.map { it.jsonObject }
                val userMessages = messages.filter { it["role"]!!.jsonPrimitive.content == "user" }.map { it["content"]!!.jsonPrimitive.content }
                assertEquals(incomeText, userMessages.last())
                assertFalse(userMessages.contains(previousText))
                assertEquals(runBlocking { settings.read() }.persona.examples.map { it.user }, userMessages.dropLast(1))
                val history = messages.single { it["content"]!!.jsonPrimitive.content.startsWith(ContextBudget.HISTORY) }["content"]!!.jsonPrimitive.content
                assertTrue(history.contains("committed_batch_id")); assertTrue(history.contains("auto:${first.id}")); assertTrue(history.contains(previousText))
            }
            200 to when (index) { 1 -> tools(replay(null)); 2 -> tools("{\"actions\":[${income()}]}"); else -> text("本次只记跑外卖收入100元。") }
        }
        engine.send(incomeText); settled(engine)
        assertOnlyNewIncome(first); assertEquals(3, calls.get())
    }

    @Test fun forgedCurrentQuotesCannotAutomaticallyReplayOldExpensesAndTheModelCanCorrectItsProposal() = runBlocking {
        val first = seedPaidExpenses()
        val (engine, calls) = makeEngine { request, index ->
            if (index == 2) {
                assertTrue(body(request)["messages"]!!.jsonArray.last().jsonObject["content"]!!.jsonPrimitive.content.contains("疑似重复"))
                assertEquals(2, runBlocking { db.dao().allLedger().size })
            }
            200 to when (index) { 1 -> tools(replay(incomeText)); 2 -> tools("{\"actions\":[${income()}]}"); else -> text("只新增本轮收入。") }
        }
        engine.send(incomeText); settled(engine)
        assertOnlyNewIncome(first); assertEquals(3, calls.get())
    }

    @Test fun aRealSecondIdenticalPurchaseCanBeConfirmedOnceInsteadOfBeingDropped() = runBlocking {
        val first = seedPaidExpenses(); val message = "又买了5块钱的水"
        val same = "{\"actions\":[${ledger("water-again", "5", "水", message)}]}"
        val (engine, calls) = makeEngine { _, index -> 200 to if (index <= 2) tools(same) else text("已确认这是一笔新的买水支出。") }
        engine.send(message); settled(engine)
        val turn = db.dao().allTurns().single { it.id != first.id }
        assertEquals("awaiting_confirmation", turn.state); assertEquals(2, db.dao().allLedger().size)
        assertTrue(db.dao().message(turn.assistantMessageId)!!.text.contains("尚未保存"))
        engine.confirm(turn.id); settled(engine); engine.confirm(turn.id)
        assertEquals(3, calls.get()); assertEquals(3, db.dao().allLedger().size)
        assertEquals(2, db.dao().allLedger().count { it.note == "水" }); assertEquals(3000L, db.dao().allLedger().sumOf { it.cents })
        assertEquals(1, db.dao().allBatches().count { it.confirmationId == turn.id })
    }

    @Test fun anUncorrectedRepeatedProposalStaysUncommittedAndCanBeCancelled() = runBlocking {
        val first = seedPaidExpenses()
        val (engine, calls) = makeEngine { _, _ -> 200 to tools(replay(incomeText)) }
        engine.send(incomeText); settled(engine)
        val turn = db.dao().allTurns().single { it.id != first.id }
        assertEquals("awaiting_confirmation", turn.state); assertEquals(2, calls.get())
        assertNull(turn.batchId); assertEquals(2, db.dao().allLedger().size)
        assertTrue(db.dao().message(turn.assistantMessageId)!!.text.contains("尚未保存"))
        engine.cancelPending(turn.id)
        assertEquals("cancelled", db.dao().turn(turn.id)!!.state)
        assertEquals(2, db.dao().allLedger().size); assertEquals(2, db.dao().allHistory().size)
    }

    @Test fun queryingTodayUsesProgramTotalsAndDoesNotReexecuteHistory() = runBlocking {
        seedPaidExpenses()
        val (engine, calls) = makeEngine { request, index ->
            if (index == 2) {
                val data = json.parseToJsonElement(body(request)["messages"]!!.jsonArray.last().jsonObject["content"]!!.jsonPrimitive.content).jsonObject["data"]!!.jsonObject
                assertEquals("25.00", data["expense"]!!.jsonPrimitive.content)
                assertTrue(data["records"]!!.jsonArray.isEmpty()); assertTrue(data["aggregate_only"]!!.jsonPrimitive.boolean)
            }
            200 to if (index == 1) tools("""{"module":"ledger","from":"2026-11-01","until":"2026-11-01","aggregate":true}""", "query_records") else text("今天支出25元。")
        }
        engine.send("查看今天的支出"); settled(engine)
        assertEquals(2, calls.get()); assertEquals(2, db.dao().allLedger().size); assertEquals(2, db.dao().allHistory().size)
    }

    @Test fun retryAfterCorrectedIncomeCommitOnlyCompletesTheReply() = runBlocking {
        val first = seedPaidExpenses()
        val (engine, calls) = makeEngine { request, index ->
            when (index) {
                1 -> 200 to tools(replay(null))
                2 -> 200 to tools("{\"actions\":[${income()}]}")
                3 -> 503 to "controlled reply failure"
                else -> { assertFalse(body(request).containsKey("tools")); 200 to text("本轮收入100元已保存。") }
            }
        }
        engine.send(incomeText); settled(engine); assertOnlyNewIncome(first)
        val turn = db.dao().allTurns().single { it.id != first.id }; assertEquals("error", turn.state)
        engine.retry(turn.id); settled(engine)
        assertOnlyNewIncome(first); assertEquals(4, calls.get()); assertEquals("done", db.dao().turn(turn.id)!!.state)
    }

    @Test fun committedReplyFailureAndRetryNeverRepeatsTheBusinessBatch() = runBlocking {
        val (engine, calls) = makeEngine { request, index ->
            val body = json.parseToJsonElement(request.body!!.let { val b = okio.Buffer(); it.writeTo(b); b.readUtf8() }).jsonObject
            if (index > 1) assertFalse(body.containsKey("tools"))
            when (index) { 1 -> 200 to tools("{\"actions\":[${add("公交", "2", "公交2元")},${add("午饭", "12", "吃饭12元")} ]}"); 2 -> 503 to "temporary failure"; else -> 200 to text("已经保存，见记录卡。") }
        }
        engine.send("公交2元，吃饭12元"); settled(engine)
        assertEquals(2, db.dao().allLedger().size)
        assertEquals(2, db.dao().allHistory().size)
        val turn = db.dao().allTurns().single()
        assertEquals("error", turn.state); assertNotNull(turn.batchId)
        engine.retry(turn.id); settled(engine)
        assertEquals(3, calls.get())
        assertEquals(2, db.dao().allLedger().size)
        assertEquals(2, db.dao().allHistory().size)
        assertEquals(2, db.dao().allMessages().size)
        assertEquals("done", db.dao().turn(turn.id)!!.state)
    }

    @Test fun correctedClientReferenceProducesOnlyTheFinalOneRecord() = runBlocking {
        val (engine, _) = makeEngine { _, index -> 200 to if (index == 1) tools("{\"actions\":[${add("meal", "12", "吃饭12元，不对，是15元")},${add("meal", "15", "吃饭12元，不对，是15元")} ]}") else text("按更正后的金额记下了。") }
        engine.send("吃饭12元，不对，是15元"); settled(engine)
        assertEquals(1, db.dao().allLedger().size)
        assertEquals(1500L, db.dao().allLedger().single().cents)
    }

    @Test fun deleteWaitsForOneConfirmationAndDoubleConfirmationCannotDuplicateIt() = runBlocking {
        val entry = LedgerEntry(newMeta(epoch, id = "meal", now = clock.millis()), LedgerType.EXPENSE, 1200, "伙食", "午饭", "2026-11-01", zoneId = clock.zone.id)
        records.execute(MutationBatch("seed", epoch, listOf(Mutation.Put(entry, 0))))
        val arguments = """{"actions":[{"client_ref":"delete-meal","source_quote":"删除刚才的午饭","op":"delete","module":"ledger","id":"meal","expected_version":1}]}"""
        val (engine, _) = makeEngine { _, index -> 200 to if (index == 1) tools(arguments) else text("已经删除，可以从回收站恢复。") }
        engine.send("删除刚才的午饭"); settled(engine)
        val turn = db.dao().allTurns().single()
        assertEquals("awaiting_confirmation", turn.state)
        assertNull(db.dao().ledger("meal")!!.meta.deletedAt)
        val jobs = listOf(async { runCatching { engine.confirm(turn.id) } }, async { runCatching { engine.confirm(turn.id) } })
        jobs.awaitAll(); settled(engine)
        assertNotNull(db.dao().ledger("meal")!!.meta.deletedAt)
        assertEquals(1, db.dao().allHistory().count { it.action == "删除" })
        assertEquals(1, db.dao().allBatches().count { it.confirmationId == turn.id })
    }

    @Test fun stopBeforeCommitRejectsFrozenCallbackAndStopAfterCommitKeepsReceipt() = runBlocking {
        val conversations = ConversationStore(db, gate, clock)
        val before = conversations.create("午饭12元")
        conversations.stop(before.id, "")
        val entry = LedgerEntry(newMeta(epoch, id = "one", now = clock.millis()), LedgerType.EXPENSE, 1200, "伙食", "午饭", "2026-11-01", zoneId = clock.zone.id)
        assertTrue(runCatching { records.execute(MutationBatch("auto:${before.id}", epoch, listOf(Mutation.Put(entry, 0)), "AI", before.id, generation = before.generation)) }.isFailure)
        val after = conversations.create("午饭12元")
        records.execute(MutationBatch("auto:${after.id}", epoch, listOf(Mutation.Put(entry, 0)), "AI", after.id, generation = after.generation))
        conversations.stop(after.id, "")
        assertNotNull(db.dao().turn(after.id)!!.batchId)
        assertTrue(db.dao().message(after.assistantMessageId)!!.text.contains("已完成"))
        assertEquals(1, db.dao().allLedger().size)
    }

    private suspend fun seedRemovalPlans(count: Int): List<Plan> {
        val plans = (0 until count).map { index -> Plan(newMeta(epoch, id = "remove-$index", now = clock.millis()), "待回收计划$index", PlanKind.DAILY, "2026-11-01", clock = "07:00") }
        plans.chunked(20).forEachIndexed { index, values -> records.execute(MutationBatch("removal-seed-$index", epoch, values.map { Mutation.Put(it, 0) })) }
        return plans.map { db.dao().plan(it.meta.id)!! }
    }
    @Test fun fullAccessRecyclesEveryPlanBeyondTheFirstPageAndCanUndoWithoutAnotherConfirmation() = runBlocking {
        seedRemovalPlans(25)
        settings.update { it.copy(fullAccess = true, allowedModules = setOf("note"), memoryEnabled = false) }
        var receiptId = ""
        var lastRequest = ""
        val (engine, calls) = makeEngine { request, index -> lastRequest = body(request)["messages"].toString(); 200 to when (index) {
            1 -> {
                assertTrue(body(request).toString().contains("完整权限已开启"))
                val intent = buildJsonObject {
                    put("mode", "execute"); put("goal", "回收全部计划"); put("source_quote", "全部的计划都回收吧")
                    put("operations", buildJsonArray { add(buildJsonObject { put("module", "plan"); put("op", "delete_all") }) })
                    put("allow_defaults", false); put("test_only", false); put("topic", "general"); put("use_draft", false)
                    put("goals", buildJsonArray { add(buildJsonObject {
                        put("id", "all"); put("module", "plan"); put("op", "delete_all"); put("source_quote", "全部的计划都回收吧")
                        put("expected_count", 1); put("target_ids", JsonArray(emptyList())); put("text", ""); put("all_matching", true); put("exclude_ids", JsonArray(emptyList())); put("expected", JsonObject(emptyMap()))
                    }) })
                }
                tools(intent.toString(), TaskTools.name)
            }
            2 -> tools("""{"source_quote":"全部的计划都回收吧","goals":[{"goal_id":"all","count":25}]}""", TaskTools.reviewName)
            3 -> tools("""{"source_quote":"全部的计划都回收吧"}""", "cancel_all_plans")
            6 -> tools("""{"module":"plan","include_manual":true}""", "query_recent_receipts")
            7 -> {
                val result = body(request)["messages"]!!.jsonArray.map { it.jsonObject }.last { it["role"]!!.jsonPrimitive.content == "tool" }["content"]!!.jsonPrimitive.content
                val receipt = json.parseToJsonElement(result).jsonArray.map { it.jsonObject }.single { it["batch_id"]!!.jsonPrimitive.content == receiptId }
                assertEquals(25, receipt["item_count"]!!.jsonPrimitive.int); assertTrue(receipt["items_limited"]!!.jsonPrimitive.boolean)
                assertEquals(20, receipt["items"]!!.jsonArray.size)
                tools("""{"batch_id":"$receiptId"}""", "undo_operations")
            }
            else -> text("已按你的要求处理，实际结果见记录卡。")
        } }
        val id = engine.send("全部的计划都回收吧"); settled(engine); receiptId = db.dao().taskBatches(listOf(id)).single().id
        assertEquals(25, db.dao().batchEvents(receiptId).size)
        assertTrue(db.dao().allPlans().all { it.meta.deletedAt != null })
        assertTrue(db.dao().pendingReminders().isEmpty())
        assertEquals("done", db.dao().turn(id)!!.state)
        assertTrue(db.dao().allTurns().none { it.state == "awaiting_confirmation" })
        assertFalse(settings.read().memoryActive); assertEquals("economy", settings.read().contextMode)
        engine.retry(id); settled(engine)
        assertEquals(25, db.dao().allHistory().count { it.action == "删除" })
        engine.send("撤销刚才那次回收操作"); settled(engine)
        assertEquals(db.dao().allTurns().joinToString { "${it.state}: ${it.error}" } + "\n" + lastRequest, 8, calls.get()); assertTrue(db.dao().allPlans().all { it.meta.deletedAt == null })
        assertEquals(25, db.dao().pendingReminders().size)
    }
    @Test fun everydayRecycleWordingInDefaultModeNeedsOnlyOneConcreteConfirmation() = runBlocking {
        seedRemovalPlans(2)
        val quote = "全部的计划都回收吧"
        val actions = """{"actions":[{"client_ref":"one","op":"delete","module":"plan","id":"remove-0","expected_version":1,"source_quote":"$quote"},{"client_ref":"two","op":"delete","module":"plan","id":"remove-1","expected_version":1,"source_quote":"$quote"}]}"""
        var lastRequest = ""
        val (engine, calls) = makeEngine { request, index -> lastRequest = body(request)["messages"].toString(); 200 to when (index) {
            1 -> tools("""{"module":"plan"}""", "query_records")
            2 -> tools(actions)
            else -> text("两条计划已回收。")
        } }
        engine.send(quote); settled(engine)
        assertEquals(db.dao().allTurns().single().error + "\n" + lastRequest, "awaiting_confirmation", db.dao().allTurns().single().state)
        assertTrue(db.dao().allPlans().all { it.meta.deletedAt == null })
        engine.send("对"); settled(engine)
        assertEquals(3, calls.get()); assertTrue(db.dao().allPlans().all { it.meta.deletedAt != null })
        assertEquals(2, db.dao().allHistory().count { it.action == "删除" })
    }
    @Test fun bulkPlanRemovalStillRequiresTheEnabledModeAndAnActualCurrentInstruction() = runBlocking {
        seedRemovalPlans(1); val tools = AiTools(records, json, clock)
        val conversations = ConversationStore(db, gate, clock)
        val call = RawToolCall("all", "cancel_all_plans", """{"source_quote":"全部计划回收"}""")
        val first = conversations.create("全部计划回收")
        assertTrue(runCatching { tools.mutations(listOf(call), first, "全部计划回收") }.isFailure)
        assertFalse(tools.schemasFor(settings.read()).toString().contains("cancel_all_plans"))
        settings.update { it.copy(fullAccess = true) }
        val denied = conversations.create("不要回收全部计划")
        assertTrue(runCatching { tools.mutations(listOf(call.copy(arguments = """{"source_quote":"不要回收全部计划"}""")), denied, "不要回收全部计划") }.isFailure)
        val read = conversations.create("查看所有计划")
        val deletion = RawToolCall("bad", "cancel_plan", """{"id":"remove-0","expected_version":1,"source_quote":"查看所有计划"}""")
        assertTrue(runCatching { tools.mutations(listOf(deletion), read, "查看所有计划") }.isFailure)
        assertTrue(runCatching { tools.mutations(listOf(call), read, "查看所有计划") }.isFailure)
        assertNull(db.dao().plan("remove-0")!!.meta.deletedAt)
    }
    @Test fun aBulkSnapshotCannotSilentlyMissAPlanAddedBeforeCommit() = runBlocking {
        seedRemovalPlans(2); settings.update { it.copy(fullAccess = true) }
        val turn = ConversationStore(db, gate, clock).create("全部计划回收")
        val serial = db.dao().state().writeSerial
        val changes = AiTools(records, json, clock).mutations(listOf(RawToolCall("all", "cancel_all_plans", """{"source_quote":"全部计划回收"}""")), turn, "全部计划回收")
        records.execute(MutationBatch("newer-plan", epoch, listOf(Mutation.Put(Plan(newMeta(epoch, id = "newer"), "后来加入的计划", PlanKind.DAY, "2026-11-01", "2026-11-01"), 0))))
        assertTrue(runCatching { records.execute(MutationBatch("stale-bulk", epoch, changes, "AI", turn.id, generation = turn.generation, expectedSerial = serial)) }.isFailure)
        assertTrue(db.dao().allPlans().all { it.meta.deletedAt == null }); assertNull(db.dao().batch("stale-bulk"))
    }
    @Test fun switchingFullAccessOffInvalidatesPreparedWritesAndRestoresModuleRestrictions() = runBlocking {
        seedRemovalPlans(1); settings.update { it.copy(allowedModules = setOf("note"), fullAccess = true) }
        val turn = ConversationStore(db, gate, clock).create("回收这个计划")
        val changes = listOf(Mutation.Delete("plan", "remove-0", 1))
        settings.update { it.copy(fullAccess = false) }
        assertEquals(setOf("note"), settings.read().aiModules)
        assertTrue(runCatching { records.execute(MutationBatch("revoked", epoch, changes, "AI", turn.id, generation = turn.generation)) }.isFailure)
        assertNull(db.dao().plan("remove-0")!!.meta.deletedAt)
    }
    private suspend fun completedDailyPlan(): Plan {
        val plan = Plan(newMeta(epoch, id = "daily-water", now = clock.millis()), "每天早上十点喝水", PlanKind.DAILY, "2026-11-01", null, "10:00")
        records.execute(MutationBatch("create-daily", epoch, listOf(Mutation.Put(plan, 0))))
        records.execute(MutationBatch("complete-daily", epoch, listOf(Mutation.Progress(plan.meta.id, "2026-11-01", true, 1))))
        return db.dao().plan(plan.meta.id)!!
    }
    private suspend fun pendingCancel(plan: Plan): AiTurn {
        val conversations = ConversationStore(db, gate, clock)
        val turn = conversations.create("撤销那个计划")
        conversations.persist(turn.copy(state = "awaiting_confirmation", frozenActions = json.encodeToString<List<Mutation>>(listOf(Mutation.Delete("plan", plan.meta.id, plan.meta.version)))), "取消整个计划：每天早上十点喝水。回复‘对’确认。")
        return db.dao().turn(turn.id)!!
    }
    @Test fun completedDailyPlanCanBeCanceledBySayingDuiAndItsRemindersAndListEntryDisappear() = runBlocking {
        val plan = completedDailyPlan()
        val meal = LedgerEntry(newMeta(epoch, id = "untouched-meal", now = clock.millis()), LedgerType.EXPENSE, 1200, "餐饮", "午饭", "2026-11-01", zoneId = clock.zone.id)
        records.execute(MutationBatch("seed-meal", epoch, listOf(Mutation.Put(meal, 0))))
        assertTrue(db.dao().pendingReminders().any { it.objectId == plan.meta.id })
        val (engine, calls) = makeEngine { request, index -> 200 to when (index) {
            1 -> tools("""{"module":"plan","text":"喝水"}""", "query_records")
            2 -> { assertTrue(body(request).toString().contains("每天早上十点喝水")); tools("""{"id":"daily-water","expected_version":2,"source_quote":"撤销那个计划"}""", "cancel_plan") }
            else -> { assertFalse(body(request).containsKey("tools")); text("已取消计划。<result>{\"状态\":\"成功\"}</result>") }
        } }
        engine.send("撤销那个计划"); settled(engine)
        val draft = db.dao().allTurns().single()
        assertEquals("awaiting_confirmation", draft.state)
        assertTrue(db.dao().message(draft.assistantMessageId)!!.text.contains("取消整个计划"))
        assertTrue(db.dao().message(draft.assistantMessageId)!!.text.contains("回复‘对’"))
        assertNull(db.dao().plan(plan.meta.id)!!.meta.deletedAt)
        val answerId = engine.send("对"); settled(engine)
        assertEquals(3, calls.get()) // The confirmation itself never asks the model to reinterpret a write.
        assertNotNull(db.dao().plan(plan.meta.id)!!.meta.deletedAt)
        assertTrue(db.dao().queryPlans("2026-11-01", "2026-11-30", "%", 20).isEmpty())
        assertTrue(db.dao().pendingReminders().none { it.objectId == plan.meta.id })
        assertEquals(1200L, db.dao().ledger(meal.meta.id)!!.cents)
        val answer = db.dao().turn(answerId)!!
        assertEquals(draft.id, answer.confirmationOf); assertEquals("done", answer.state)
        assertEquals("done", db.dao().turn(draft.id)!!.state)
        assertEquals("已取消计划。", db.dao().message(answer.assistantMessageId)!!.text)
        assertEquals(1, db.dao().allBatches().count { it.confirmationId == draft.id })
        engine.confirm(draft.id)
        engine.retry(answerId); settled(engine)
        assertEquals(1, db.dao().allHistory().count { it.action == "删除" })
    }
    @Test fun legacyUndoToolForCancelingACompletedPlanTargetsItsCurrentVersion() = runBlocking {
        val plan = completedDailyPlan()
        val turn = ConversationStore(db, gate, clock).create("撤销那个计划")
        val changes = AiTools(records, json, clock).mutations(listOf(RawToolCall("undo", "undo_operations", """{"batch_id":"create-daily"}""")), turn, "撤销那个计划")
        assertEquals(listOf(Mutation.Delete("plan", plan.meta.id, 2)), changes)
        assertTrue(runCatching { records.undo("create-daily", expectedEpoch = epoch) }.exceptionOrNull() is RecordConflict)
        assertNull(db.dao().plan(plan.meta.id)!!.meta.deletedAt)
    }
    @Test fun naturalRejectionCancelsTheDraftWithoutAnyModelRequestOrRecordChange() = runBlocking {
        val plan = completedDailyPlan(); val pending = pendingCancel(plan)
        val (engine, calls) = makeEngine { _, _ -> error("Rejecting a pending change is local") }
        val answer = engine.send("算了"); settled(engine)
        assertEquals(0, calls.get()); assertEquals("cancelled", db.dao().turn(pending.id)!!.state)
        assertNull(db.dao().plan(plan.meta.id)!!.meta.deletedAt)
        assertTrue(db.dao().message(db.dao().turn(answer)!!.assistantMessageId)!!.text.contains("记录没有改动"))
    }
    @Test fun sayingDuiWithoutAPendingDraftNeverAuthorizesARecordChange() = runBlocking {
        completedDailyPlan()
        val (engine, calls) = makeEngine { _, _ -> 200 to text("嗯。") }
        engine.send("对"); settled(engine)
        assertEquals(1, calls.get()); assertEquals(2L, db.dao().plan("daily-water")!!.meta.version)
        assertTrue(db.dao().allBatches().none { it.confirmationId != null })
    }
    @Test fun anUnboundDuiCannotAuthorizeEvenAModelProposedUpdate() = runBlocking {
        val plan = completedDailyPlan()
        val turn = ConversationStore(db, gate, clock).create("对")
        val tool = RawToolCall("bad-update", "submit_operations", """{"actions":[{"client_ref":"x","source_quote":"对","op":"update","module":"plan","id":"daily-water","expected_version":2,"data":{"title":"不能乱改"}}]}""")
        assertTrue(runCatching { AiTools(records, json, clock).mutations(listOf(tool), turn, "对") }.isFailure)
        assertEquals(plan, db.dao().plan(plan.meta.id))
    }
    @Test fun restartingKeepsOneValidReviewAndRequiresAFreshConfirmationForAnUncommittedAnswer() = runBlocking {
        val plan = completedDailyPlan(); val pending = pendingCancel(plan)
        val interruptedAnswer = ConversationStore(db, gate, clock).create("对", pending.id)
        val recovering = ConversationStore(db, WriteGate(), clock)
        recovering.recoverAfterRestart()
        assertEquals(pending.id, recovering.pendingConfirmation()!!.id)
        assertEquals("cancelled", db.dao().turn(interruptedAnswer.id)!!.state)
        assertNull(db.dao().plan(plan.meta.id)!!.meta.deletedAt)
        val (engine, calls) = makeEngine { _, _ -> 200 to text("已取消计划。") }
        engine.send("确认"); settled(engine)
        assertEquals(1, calls.get()); assertNotNull(db.dao().plan(plan.meta.id)!!.meta.deletedAt)
    }
    @Test fun aPermissionGenerationChangeCannotBeRevivedAsAConfirmationOnRestart() = runBlocking {
        val pending = pendingCancel(completedDailyPlan())
        settings.update { it.copy(allowedModules = it.allowedModules - "plan") }
        val recovering = ConversationStore(db, WriteGate(), clock)
        recovering.recoverAfterRestart()
        assertNull(recovering.pendingConfirmation())
        assertEquals("interrupted", db.dao().turn(pending.id)!!.state)
        assertNull(db.dao().plan("daily-water")!!.meta.deletedAt)
    }
    @Test fun unrelatedNewMessageInvalidatesTheOldConfirmationInsteadOfAccidentallyApprovingIt() = runBlocking {
        val plan = completedDailyPlan(); val pending = pendingCancel(plan)
        val (engine, _) = makeEngine { _, _ -> 200 to text("先聊聊今天。") }
        engine.send("对吗？我先不取消"); settled(engine)
        assertEquals("cancelled", db.dao().turn(pending.id)!!.state)
        assertTrue(runCatching { engine.confirm(pending.id) }.isFailure)
        assertNull(db.dao().plan(plan.meta.id)!!.meta.deletedAt)
    }
    @Test fun aPlanEditedAfterThePromptCannotBeSilentlyDeletedByAnOldDuiConfirmation() = runBlocking {
        val plan = completedDailyPlan(); pendingCancel(plan)
        records.execute(MutationBatch("edit-title", epoch, listOf(Mutation.Put(plan.copy(title = "改成十一点喝水"), plan.meta.version))))
        val (engine, calls) = makeEngine { _, _ -> error("A stale confirmation must fail before requesting a model") }
        val id = engine.send("对"); settled(engine)
        assertEquals(0, calls.get()); assertNull(db.dao().plan(plan.meta.id)!!.meta.deletedAt)
        assertEquals("改成十一点喝水", db.dao().plan(plan.meta.id)!!.title)
        assertTrue(db.dao().turn(id)!!.error.orEmpty().contains("重新核对"))
        assertTrue(db.dao().allBatches().none { it.confirmationId != null })
    }
    @Test fun proseOnlyFakeSuccessGetsOneToolRepairAndNeverBecomesAReceipt() = runBlocking {
        completedDailyPlan()
        val raw = "已取消计划。<result>{\"摘要\":[\"撤销\"],\"意图\":\"删除计划\",\"状态\":\"成功\"}</result>"
        val (engine, calls) = makeEngine { _, _ -> 200 to text(raw) }
        val id = engine.send("撤销那个计划"); settled(engine)
        assertEquals(2, calls.get()); assertNull(db.dao().plan("daily-water")!!.meta.deletedAt)
        val reply = db.dao().message(db.dao().turn(id)!!.assistantMessageId)!!.text
        assertFalse(reply.contains("已取消")); assertFalse(reply.contains("result")); assertTrue(reply.contains("没有改动"))
    }
    @Test fun rawToolJsonIsNeverParsedAsAnOperationAndOldAssistantMetadataIsRemovedFromContext() = runBlocking {
        val turn = ConversationStore(db, gate, clock).create("之前的话")
        db.dao().put(db.dao().message(turn.assistantMessageId)!!.copy(text = "正常正文<result>不要外发的内部元数据</result>"))
        val (engine, calls) = makeEngine { request, _ ->
            assertFalse(body(request).toString().contains("不要外发的内部元数据"))
            200 to text("""{"actions":[{"op":"delete","module":"plan","id":"daily-water"}]}""")
        }
        val id = engine.send("删除那个计划"); settled(engine)
        assertEquals(2, calls.get()); assertTrue(db.dao().allHistory().isEmpty())
        assertFalse(db.dao().message(db.dao().turn(id)!!.assistantMessageId)!!.text.contains("actions"))
    }
    @Test fun theStewardCanUpdateDeleteFindAndRestoreEveryBusinessRecordModule() = runBlocking {
        assertEquals(StewardAccess.modules, settings.read().allowedModules)
        val turn = ConversationStore(db, gate, clock).create("修改并删除记录，再恢复记录")
        val items: List<BusinessRecord> = listOf(
            LedgerEntry(newMeta(epoch, id = "all-ledger"), LedgerType.EXPENSE, 100, "餐饮", "饭", turn.localDate, zoneId = turn.zoneId),
            Plan(newMeta(epoch, id = "all-plan"), "散步", PlanKind.DAY, turn.localDate, turn.localDate),
            Note(newMeta(epoch, id = "all-note"), "备忘", "原文", false),
            Measurement(newMeta(epoch, id = "all-measurement"), "2026-11-01T12:00", turn.zoneId, 70000, null),
            Profile(newMeta(epoch, id = "profile"), 1700, null),
            Quota(newMeta(epoch, id = "quota"), "day", 10000, "[]", false),
        )
        val tools = AiTools(records, json, clock)
        for (record in items) {
            records.execute(MutationBatch("seed-${record.kind}", epoch, listOf(Mutation.Put(record, 0)), "AI"))
            val data = when (record) {
                is LedgerEntry -> """{"amount":"2"}"""
                is Plan -> """{"title":"晚上散步"}"""
                is Note -> """{"append":"新增一行"}"""
                is Measurement -> """{"weight":"71"}"""
                is Profile -> """{"height":"171"}"""
                else -> """{"amount":"101"}"""
            }
            val edit = tools.mutations(listOf(RawToolCall("edit", "submit_operations", """{"actions":[{"client_ref":"edit","source_quote":"修改","op":"update","module":"${record.kind}","id":"${record.meta.id}","expected_version":1,"data":$data}]}""")), turn, "修改并删除记录，再恢复记录")
            records.execute(MutationBatch("edit-${record.kind}", epoch, edit, "AI"))
            val remove = tools.mutations(listOf(RawToolCall("delete", "submit_operations", """{"actions":[{"client_ref":"delete","source_quote":"删除","op":"delete","module":"${record.kind}","id":"${record.meta.id}","expected_version":2}]}""")), turn, "修改并删除记录，再恢复记录")
            records.execute(MutationBatch("delete-${record.kind}", epoch, remove, "AI", confirmationId = "confirmed-delete-${record.kind}"))
            val trash = json.parseToJsonElement(tools.trash(buildJsonObject { put("module", record.kind) }, settings.read())).jsonObject["records"]!!.jsonArray.single().jsonObject
            assertEquals(record.meta.id, trash["id"]!!.jsonPrimitive.content); assertEquals(3L, trash["version"]!!.jsonPrimitive.long)
            val restore = tools.mutations(listOf(RawToolCall("restore", "submit_operations", """{"actions":[{"client_ref":"restore","source_quote":"恢复","op":"restore","module":"${record.kind}","id":"${record.meta.id}","expected_version":3}]}""")), turn, "修改并删除记录，再恢复记录")
            records.execute(MutationBatch("restore-${record.kind}", epoch, restore, "AI"))
            val current = db.dao().getRecord(record.kind, record.meta.id)!!
            assertEquals(4L, current.meta.version); assertNull(current.meta.deletedAt)
            assertTrue(json.parseToJsonElement(tools.trash(buildJsonObject { put("module", record.kind) }, settings.read())).jsonObject["records"]!!.jsonArray.isEmpty())
        }
        assertEquals(24, db.dao().allHistory().size)
    }
    @Test fun manualOperationReceiptsCanBeQueriedAndUndoneThroughTheSameConfirmationFlow() = runBlocking {
        val meal = LedgerEntry(newMeta(epoch, id = "manual-meal"), LedgerType.EXPENSE, 1200, "餐饮", "午饭", "2026-11-01", zoneId = clock.zone.id)
        records.execute(MutationBatch("manual-seed", epoch, listOf(Mutation.Put(meal, 0))))
        val receipts = AiTools(records, json, clock).recentReceipts(settings.read(), buildJsonObject { put("module", "ledger"); put("target_id", meal.meta.id); put("include_manual", true) })
        assertTrue(receipts.contains("manual-seed"))
        val (engine, calls) = makeEngine { _, index -> 200 to if (index == 1) tools("""{"batch_id":"manual-seed"}""", "undo_operations") else text("已撤销刚才手动记的午饭。") }
        engine.send("撤销刚才手动记的午饭"); settled(engine)
        val pending = db.dao().allTurns().single(); assertEquals("awaiting_confirmation", pending.state)
        engine.send("确认"); settled(engine)
        assertEquals(2, calls.get()); assertNotNull(db.dao().ledger(meal.meta.id)!!.meta.deletedAt)
        assertTrue(db.dao().batchEvents("manual-seed").single().undone)
        assertEquals(1, db.dao().allBatches().count { it.confirmationId == pending.id })
    }
    @Test fun fullControlUpgradeRunsOnceAndSubsequentExplicitPermissionRestrictionsRemainEffective() = runBlocking {
        settings.replaceUnderBarrier(AppSettings(allowedModules = setOf("ledger", "plan", "note", "memory")))
        assertEquals(StewardAccess.modules, settings.read().allowedModules)
        settings.update { it.copy(allowedModules = setOf("plan")) }
        val reopened = SettingsStore(ApplicationProvider.getApplicationContext(), json, db, gate)
        assertEquals(setOf("plan"), reopened.read().allowedModules)
        val names = AiTools(records, json, clock).schemasFor(reopened.read()).map { it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content }
        assertTrue("cancel_plan" in names); assertFalse("remember_fact" in names)
        assertTrue(runCatching { records.execute(MutationBatch("denied", epoch, listOf(Mutation.Put(Profile(newMeta(epoch, id = "profile"), 1700, null), 0)), "AI")) }.isFailure)
        assertNull(db.dao().profile())
    }
}
