package cn.afei.jiji.app

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import cn.afei.jiji.ai.*
import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.*
import cn.afei.jiji.domain.*
import cn.afei.jiji.platform.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.io.IOException
import java.time.*
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal class TestApiSecrets : ApiSecretStore {
    val values = ConcurrentHashMap<String, String>()
    var failSave = false
    override fun read(address: String) = values[address]
    override fun configured(address: String) = values[address] != null
    override fun clear() { values.clear() }
    override fun save(address: String, value: String) { if (failSave) throw IOException("controlled storage failure"); values[address] = value }
}
internal fun apiProbeResponse(): String {
    val tool = buildJsonObject { put("index", 0); put("id", "probe-1"); put("function", buildJsonObject { put("name", "connection_probe"); put("arguments", "{\"ok\":true}") }) }
    val choice = buildJsonObject { put("delta", buildJsonObject { put("tool_calls", JsonArray(listOf(tool))) }); put("finish_reason", "tool_calls") }
    return "data: " + buildJsonObject { put("choices", JsonArray(listOf(choice))) } + "\n\ndata: [DONE]\n\n"
}
internal fun apiTextResponse(text: String): String = "data: " + buildJsonObject {
    put("choices", buildJsonArray { add(buildJsonObject { put("delta", buildJsonObject { put("content", text) }); put("finish_reason", "stop") }) })
} + "\n\ndata: [DONE]\n\n"

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class ApiSetupTest {
    private lateinit var db: AppDatabase
    private lateinit var settings: SettingsStore
    private lateinit var vm: AccountViewModel
    private val models = ViewModelStore()
    private val secrets = TestApiSecrets()
    private val requests = Collections.synchronizedList(mutableListOf<Request>())
    private val releases = mutableListOf<CountDownLatch>()
    private val json = Json { encodeDefaults = true; classDiscriminator = "recordType" }
    private val draft = ApiDraft("deepseek", "https://provider.example/v1", "Wrong Display Name", "test-only-key", setOf("ledger"))
    @Volatile private var reply: (Request) -> Pair<Int, String> = { request ->
        val continued = request.body?.let { val b = okio.Buffer(); it.writeTo(b); Json.parseToJsonElement(b.readUtf8()).jsonObject["messages"]?.jsonArray?.any { it.jsonObject["role"]?.jsonPrimitive?.content == "tool" } } == true
        200 to if (request.method == "GET") "{\"data\":[{\"id\":\"real-id\",\"name\":\"Pretty Display Name\"},{\"id\":\"backup-id\"}]}" else if (continued) apiTextResponse("连接成功。") else apiProbeResponse()
    }
    @Before fun setup() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val gate = WriteGate(); val privacy = MemoryPrivacy(); val clock = Clock.fixed(Instant.parse("2026-11-02T02:00:00Z"), ZoneId.of("Asia/Shanghai"))
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        db.dao().initialize(AppMeta(epoch = "api-test")); gate.ready()
        settings = SettingsStore(context, json, db, gate); settings.update { AppSettings() }
        val records = RecordService(db, settings, gate, json, clock, privacy)
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request(); requests += request; val (status, body) = reply(request)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("controlled-api-test")
                .body(body.toResponseBody((if (request.method == "GET") "application/json" else "text/event-stream").toMediaType())).build()
        }.build()
        val backup = BackupService(context, db, settings, gate, json, clock, privacy, RestoreCheckpoints { })
        vm = AccountViewModel(records, NoticeBus(), settings, backup, secrets, ChatClient(http, json), MemoryService(records, json, clock), json, clock, DateTicker(clock))
        models.put("account", vm)
    }
    @After fun close() = runBlocking { releases.forEach { it.countDown() }; models.clear(); delay(60); db.close() }
    private fun await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000
        do { shadowOf(Looper.getMainLooper()).idle(); if (condition()) return; Thread.sleep(10) } while (System.nanoTime() < deadline)
        throw AssertionError("API setup did not reach expected state: ${vm.apiSetup.value}")
    }
    private fun connected(input: ApiDraft = draft): String {
        await { vm.currentEpoch() != null }; var selected = ""
        vm.fetchModels(input) { selected = it }; await { vm.apiSetup.value.connected || vm.apiSetup.value.failed }
        assertTrue(vm.apiSetup.value.message, vm.apiSetup.value.connected)
        return selected
    }

    @Test fun fetchAutomaticallyTestsRealIdsWithoutAHiddenAcknowledgementGateAndSaveEnablesChat() {
        assertFalse(runBlocking { settings.read().externalAiAcknowledged })
        val selected = connected(); assertEquals("real-id", selected)
        assertEquals(3, requests.size); assertEquals("/v1/models", requests[0].url.encodedPath)
        val request = requests[1]; assertEquals("/v1/chat/completions", request.url.encodedPath)
        val body = json.parseToJsonElement(request.body!!.let { val b = okio.Buffer(); it.writeTo(b); b.readUtf8() }).jsonObject
        assertEquals("real-id", body["model"]!!.jsonPrimitive.content); assertTrue(body["stream"]!!.jsonPrimitive.boolean)
        assertFalse(body.containsKey("thinking")); assertFalse(body.toString().contains("test-only-key"))
        var saved = false; vm.saveApi(draft.copy(model = selected)) { saved = true }; await { saved }
        val actual = runBlocking { settings.read() }; assertEquals("real-id", actual.model); assertTrue(actual.externalAiAcknowledged)
        assertEquals("test-only-key", secrets.values[draft.base]); assertEquals(3, requests.size)
        assertTrue(runBlocking { db.dao().allLedger().isEmpty() && db.dao().allMessages().isEmpty() })
    }
    @Test fun authenticationFailureIsVisibleInlineAndCannotBeSaved() {
        reply = { 401 to "provider echoed test-only-key" }; await { vm.currentEpoch() != null }
        vm.fetchModels(draft) { fail("No model should be selected") }; await { vm.apiSetup.value.failed }
        assertTrue(vm.apiSetup.value.message!!.contains("401")); assertFalse(vm.apiSetup.value.message!!.contains("test-only-key"))
        var saved = false; vm.saveApi(draft.copy(model = "real-id")) { saved = true }; await { vm.apiSetup.value.message?.startsWith("保存失败") == true }
        assertFalse(saved); assertFalse(runBlocking { settings.read().externalAiAcknowledged }); assertTrue(secrets.values.isEmpty())
    }
    @Test fun aSeparateSmartModelIsActuallyProbedAndSaved() {
        val input = draft.copy(smartModel = "backup-id")
        val selected = connected(input)
        assertEquals(5, requests.size)
        val used = requests.filter { it.method == "POST" }.map { request -> request.body!!.let { val b = okio.Buffer(); it.writeTo(b); json.parseToJsonElement(b.readUtf8()).jsonObject["model"]!!.jsonPrimitive.content } }
        assertEquals(listOf("real-id", "real-id", "backup-id", "backup-id"), used)
        var saved = false; vm.saveApi(input.copy(model = selected)) { saved = true }; await { saved }
        assertEquals("real-id", runBlocking { settings.read().activeModel })
        runBlocking { settings.update { it.copy(contextMode = "balanced") } }
        assertEquals("backup-id", runBlocking { settings.read().activeModel })
        assertEquals(5, requests.size)
    }
    @Test fun failureOfTheSmartProbeCannotBeReportedAsBothModesConnected() {
        val normal = reply
        reply = { request ->
            val model = request.body?.let { val b = okio.Buffer(); it.writeTo(b); json.parseToJsonElement(b.readUtf8()).jsonObject["model"]?.jsonPrimitive?.content }
            if (model == "backup-id") 400 to "unsupported model" else normal(request)
        }
        await { vm.currentEpoch() != null }
        vm.fetchModels(draft.copy(smartModel = "backup-id")) { }; await { vm.apiSetup.value.failed }
        assertFalse(vm.apiSetup.value.connected); assertEquals(4, requests.size)
        var saved = false; vm.saveApi(draft.copy(model = "real-id", smartModel = "backup-id")) { saved = true }; await { vm.apiSetup.value.message?.startsWith("保存失败") == true }
        assertFalse(saved); assertFalse(runBlocking { settings.read().externalAiAcknowledged })
    }
    @Test fun editingConfigurationInvalidatesTheOldSuccessfulCheck() {
        val selected = connected(); vm.resetApiSetup()
        var saved = false; vm.saveApi(draft.copy(model = selected)) { saved = true }; await { vm.apiSetup.value.failed }
        assertFalse(saved); assertFalse(runBlocking { settings.read().externalAiAcknowledged }); assertEquals(3, requests.size)
    }
    @Test fun selectingAnotherModelTestsItAndRejectsSavingThePreviouslyVerifiedModel() {
        connected(); vm.selectApiModel(draft.copy(model = "backup-id")); await { vm.apiSetup.value.connected }
        assertEquals(5, requests.size)
        var saved = false; vm.saveApi(draft.copy(model = "real-id")) { saved = true }; await { vm.apiSetup.value.failed }
        assertFalse(saved); vm.saveApi(draft.copy(model = "backup-id")) { saved = true }; await { saved }
        assertEquals("backup-id", runBlocking { settings.read().model })
    }
    @Test fun lateModelResultsCannotReplaceEditedInputsOrStartAPaidProbe() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1); releases += release
        reply = { entered.countDown(); release.await(3, TimeUnit.SECONDS); 200 to "{\"data\":[{\"id\":\"obsolete\"}]}" }
        await { vm.currentEpoch() != null }; var selected = false
        vm.fetchModels(draft) { selected = true }; await { entered.count == 0L }
        vm.resetApiSetup(); release.countDown()
        repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        assertFalse(selected); assertEquals(ApiSetupState(), vm.apiSetup.value); assertEquals(1, requests.size)
    }
    @Test fun keyStorageFailureStaysInlineAndDoesNotFalselyEnableTheConfiguration() {
        val selected = connected(); secrets.failSave = true
        var saved = false; vm.saveApi(draft.copy(model = selected)) { saved = true }; await { vm.apiSetup.value.failed }
        assertFalse(saved); assertTrue(vm.apiSetup.value.message!!.contains("本机")); assertFalse(runBlocking { settings.read().externalAiAcknowledged })
    }
    @Test fun theOfficialDeepSeekAddressUsesItsProtocolEvenWhenTheCustomPresetWasChosen() {
        connected(draft.copy(provider = "custom", base = "https://api.deepseek.com/v1"))
        val body = requests[1].body!!.let { val b = okio.Buffer(); it.writeTo(b); json.parseToJsonElement(b.readUtf8()).jsonObject }
        assertEquals("disabled", body["thinking"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals(5, requests.size)
        val smart = requests[3].body!!.let { val b = okio.Buffer(); it.writeTo(b); json.parseToJsonElement(b.readUtf8()).jsonObject }
        assertEquals("enabled", smart["thinking"]!!.jsonObject["type"]!!.jsonPrimitive.content)
    }
    @Test fun missingKeyAndInvalidAddressProduceInlineFeedbackBeforeAnyRequest() {
        await { vm.currentEpoch() != null }
        vm.fetchModels(draft.copy(key = "")) { fail("No model should be selected") }; await { vm.apiSetup.value.failed }
        assertTrue(vm.apiSetup.value.message!!.contains("密钥")); assertTrue(requests.isEmpty())
        vm.resetApiSetup()
        vm.fetchModels(draft.copy(base = "http://provider.example")) { fail("No model should be selected") }; await { vm.apiSetup.value.failed }
        assertTrue(vm.apiSetup.value.message!!.contains("HTTPS")); assertTrue(requests.isEmpty())
    }
}
