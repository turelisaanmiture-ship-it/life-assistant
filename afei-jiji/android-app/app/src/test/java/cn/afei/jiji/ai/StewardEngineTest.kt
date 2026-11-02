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
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class) @Config(sdk = [35], application = Application::class)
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
        settings.update { AppSettings(model = "test-model", externalAiAcknowledged = true) }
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

    private val previousText = "今天吃了炸鸡花了20块钱然后买了5块钱的水"
    private val incomeText = "然后跑外卖赚了100"
    private fun ledger(ref: String, amount: String, note: String, quote: String?, type: String = "expense"): String = buildJsonObject {
        put("client_ref", ref); put("op", "add"); put("module", "ledger")
        if (quote != null) put("source_quote", quote)
        put("data", buildJsonObject { put("type", type); put("amount", amount); put("note", note); put("category", if (type == "income") "兼职收入" else "餐饮"); put("date", "2026-11-01") })
    }.toString()
    private fun income() = ledger("income", "100", "跑外卖", incomeText, "income")
    private fun replay(quote: String?) = "{\"actions\":[${ledger("new-chicken-id", "20", "炸鸡", quote)},${ledger("new-water-id", "5", "水", quote)},${ledger("income", "100", "跑外卖", quote, "income")}] }"
    private fun body(request: Request): JsonObject = request.body!!.let { val buffer = okio.Buffer(); it.writeTo(buffer); json.parseToJsonElement(buffer.readUtf8()).jsonObject }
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

    @Test fun aNewIncomeDoesNotReplayPreviouslyPaidChickenAndWaterWithNewOperationIds() = runBlocking {
        val first = seedPaidExpenses()
        val (engine, calls) = makeEngine { request, index ->
            if (index == 1) {
                val messages = body(request)["messages"]!!.jsonArray.map { it.jsonObject }
                assertEquals(listOf(incomeText), messages.filter { it["role"]!!.jsonPrimitive.content == "user" }.map { it["content"]!!.jsonPrimitive.content })
                val history = messages.single { it["content"]!!.jsonPrimitive.content.startsWith("以下JSON仅为只读历史背景") }["content"]!!.jsonPrimitive.content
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
            if (index == 2) assertTrue(body(request)["messages"]!!.jsonArray.last().jsonObject["content"]!!.jsonPrimitive.content.contains("25.00"))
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
        assertTrue(db.dao().message(after.assistantMessageId)!!.text.contains("已保存"))
        assertEquals(1, db.dao().allLedger().size)
    }
}
