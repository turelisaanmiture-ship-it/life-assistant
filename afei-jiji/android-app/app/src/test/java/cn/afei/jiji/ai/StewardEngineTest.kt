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
        settings.update { it.copy(model = "test-model", externalAiAcknowledged = true) }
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
    private fun add(ref: String, amount: String) = """{"client_ref":"$ref","op":"add","module":"ledger","data":{"type":"expense","amount":"$amount","category":"伙食","note":"$ref","date":"2026-11-01"}}"""

    @Test fun committedReplyFailureAndRetryNeverRepeatsTheBusinessBatch() = runBlocking {
        val (engine, calls) = makeEngine { request, index ->
            val body = json.parseToJsonElement(request.body!!.let { val b = okio.Buffer(); it.writeTo(b); b.readUtf8() }).jsonObject
            if (index > 1) assertFalse(body.containsKey("tools"))
            when (index) { 1 -> 200 to tools("{\"actions\":[${add("公交", "2")},${add("午饭", "12")} ]}"); 2 -> 503 to "temporary failure"; else -> 200 to text("已经保存，见记录卡。") }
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
        val (engine, _) = makeEngine { _, index -> 200 to if (index == 1) tools("{\"actions\":[${add("meal", "12")},${add("meal", "15")} ]}") else text("按更正后的金额记下了。") }
        engine.send("吃饭12元，不对，是15元"); settled(engine)
        assertEquals(1, db.dao().allLedger().size)
        assertEquals(1500L, db.dao().allLedger().single().cents)
    }

    @Test fun deleteWaitsForOneConfirmationAndDoubleConfirmationCannotDuplicateIt() = runBlocking {
        val entry = LedgerEntry(newMeta(epoch, id = "meal", now = clock.millis()), LedgerType.EXPENSE, 1200, "伙食", "午饭", "2026-11-01", zoneId = clock.zone.id)
        records.execute(MutationBatch("seed", epoch, listOf(Mutation.Put(entry, 0))))
        val arguments = """{"actions":[{"client_ref":"delete-meal","op":"delete","module":"ledger","id":"meal","expected_version":1}]}"""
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
