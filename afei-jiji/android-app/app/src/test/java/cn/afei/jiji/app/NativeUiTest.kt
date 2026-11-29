package cn.afei.jiji.app

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import cn.afei.jiji.ai.*
import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.*
import cn.afei.jiji.domain.*
import cn.afei.jiji.platform.*
import cn.afei.jiji.feature.chat.DefaultVoiceControllerFactory
import cn.afei.jiji.feature.chat.VoiceControllerFactory
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.flow.first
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
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import java.time.*
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w393dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE) @LooperMode(LooperMode.Mode.PAUSED)
class NativeUiTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var db: AppDatabase
    private lateinit var records: RecordService
    private lateinit var engine: StewardEngine
    private lateinit var conversations: ConversationStore
    private lateinit var ledger: LedgerViewModel
    private lateinit var plans: PlansViewModel
    private lateinit var notes: NotesViewModel
    private lateinit var health: HealthViewModel
    private lateinit var chat: ChatViewModel
    private lateinit var account: AccountViewModel
    private lateinit var shell: ShellViewModel
    private lateinit var apiKeys: TestApiSecrets
    private val apiRequests = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val store = ViewModelStore()
    @Before fun setup() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val json = Json { encodeDefaults = true; classDiscriminator = "recordType" }
        val gate = WriteGate(); val privacy = MemoryPrivacy()
        val clock = Clock.fixed(Instant.parse("2026-11-01T04:00:00Z"), ZoneId.of("Asia/Shanghai"))
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        db.dao().initialize(AppMeta(epoch = "ui-test")); gate.ready()
        val settings = SettingsStore(context, json, db, gate)
        settings.update { AppSettings() }
        val service = RecordService(db, settings, gate, json, clock, privacy)
        records = service
        val notices = NoticeBus(); val ticker = DateTicker(clock)
        val secret = TestApiSecrets(); apiKeys = secret
        val client = ChatClient(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            apiRequests += "${request.method} ${request.url.encodedPath}"
            val unauthorized = request.header("Authorization") == "Bearer bad-key"
            val body = when {
                unauthorized -> "server echoed bad-key"
                request.method == "GET" && request.url.encodedPath == "/v1/models" -> "{\"data\":[{\"id\":\"test-model\",\"name\":\"Display Name\"},{\"id\":\"reasoning-model\"}]}"
                request.method == "POST" && request.url.encodedPath == "/v1/chat/completions" -> {
                    val input = request.body!!.let { val buffer = okio.Buffer(); it.writeTo(buffer); json.parseToJsonElement(buffer.readUtf8()).jsonObject }
                    val probe = input["tools"]?.jsonArray?.any { it.jsonObject["function"]?.jsonObject?.get("name")?.jsonPrimitive?.content == "connection_probe" } == true
                    val continued = input["messages"]!!.jsonArray.any { it.jsonObject["role"]?.jsonPrimitive?.content == "tool" }
                    if (probe && !continued) apiProbeResponse() else apiTextResponse("配置已生效，可以正常聊天。")
                }
                else -> "{}"
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(if (unauthorized) 401 else 200).message("controlled-native-ui")
                .body(body.toResponseBody((if (request.method == "GET") "application/json" else "text/event-stream").toMediaType())).build()
        }.build(), json)
        val backup = BackupService(context, db, settings, gate, json, clock, privacy, RestoreCheckpoints { })
        conversations = ConversationStore(db, gate, clock)
        engine = StewardEngine(conversations, service, settings, secret, client, AiTools(service, json, clock), gate, json, clock)
        ledger = LedgerViewModel(service, notices, ticker, clock); plans = PlansViewModel(service, notices, settings, clock, ticker)
        notes = NotesViewModel(service, notices, clock); health = HealthViewModel(service, notices, ticker, clock)
        chat = ChatViewModel(service, notices, engine, settings, json, clock)
        account = AccountViewModel(service, notices, settings, backup, secret, client, MemoryService(service, json, clock), json, clock, ticker)
        shell = ShellViewModel(settings, notices, service)
        listOf<ViewModel>(ledger, plans, notes, health, chat, account, shell).forEachIndexed { i, model -> store.put(i.toString(), model) }
    }
    @After fun close() = runBlocking { compose.runOnIdle { store.clear() }; if (::engine.isInitialized) engine.close(); delay(50); if (::db.isInitialized) db.close() }
    private fun launch(voiceFactory: VoiceControllerFactory = DefaultVoiceControllerFactory) { compose.setContent { AfeiTheme { MainNavigation(shell = shell, ledger = ledger, plans = plans, notes = notes, health = health, chat = chat, account = account, voiceControllerFactory = voiceFactory) } } }
    @Test fun dateUnitMenuChangesBothVisibleRecordsAndSummaryAcrossDayMonthAndYear() = runBlocking {
        val values = listOf("2026-10-31" to 1000L, "2026-11-01" to 2000L, "2026-11-15" to 3000L, "2026-12-31" to 4000L, "2027-01-01" to 5000L)
        records.execute(MutationBatch("period-fixture", "ui-test", values.mapIndexed { i, pair -> Mutation.Put(LedgerEntry(newMeta("ui-test", id = "period-$i"), LedgerType.EXPENSE, pair.second, "伙食", "日期$i", pair.first, zoneId = "Asia/Shanghai"), 0) }))
        launch(); compose.onNodeWithContentDescription("打开记账").performClick()
        awaitUi { ledger.summary.value.totals?.expense == 5000L }; compose.onNodeWithTag("ledger-expense-label").assertTextEquals("支出"); compose.onNodeWithTag("ledger-expense").assertTextEquals("¥ 50.00")
        compose.onNodeWithContentDescription("选择日期范围").performClick(); compose.onNodeWithText("今日").performClick()
        awaitUi { ledger.summary.value.totals?.expense == 2000L }; compose.onNodeWithTag("ledger-expense-label").assertTextEquals("支出"); compose.onNodeWithTag("ledger-expense").assertTextEquals("¥ 20.00"); compose.onNodeWithText("日期2").assertDoesNotExist()
        capture("35-ledger-daily")
        compose.onNodeWithContentDescription("上一天").performClick(); awaitUi { ledger.summary.value.totals?.expense == 1000L }; compose.onNodeWithTag("ledger-expense-label").assertTextEquals("支出"); compose.onNodeWithTag("ledger-expense").assertTextEquals("¥ 10.00")
        compose.onNodeWithContentDescription("选择日期范围").performClick(); compose.onNodeWithText("本年").performClick()
        awaitUi { ledger.summary.value.totals?.expense == 10000L }; compose.onNodeWithTag("ledger-expense-label").assertTextEquals("支出"); compose.onNodeWithTag("ledger-expense").assertTextEquals("¥ 100.00"); capture("36-ledger-yearly")
        compose.onNodeWithContentDescription("下一年").performClick(); awaitUi { ledger.summary.value.totals?.expense == 5000L }
        compose.onNodeWithContentDescription("选择日期范围").performClick(); compose.onNodeWithText("本月").performClick()
        awaitUi { ledger.summary.value.totals?.expense == 5000L && ledger.month.value == YearMonth.of(2026, 11) }
    }
    @Test fun memorySwitchUsesTheAppThemeAndRetainsUserManagedFactsWhenOff() {
        launch(); compose.onNodeWithContentDescription("管家更多选项").performClick(); capture("37-steward-menu")
        compose.onNodeWithText("记忆").performClick(); compose.onNodeWithContentDescription("启用记忆").assertIsOff()
        compose.onNodeWithContentDescription("启用记忆").performClick()
        awaitUi { runBlocking { shell.settingsStore.read().memoryActive } }
        compose.onNodeWithText("亲自补充").performClick(); compose.onNodeWithText("你的说明").performTextInput("我喜欢简洁自然的回答")
        compose.onNodeWithText("保存").performClick()
        awaitUi { compose.onAllNodesWithText("记忆").fetchSemanticsNodes().isNotEmpty() && compose.onAllNodesWithContentDescription("启用记忆").fetchSemanticsNodes().isNotEmpty() && compose.onAllNodesWithText("我喜欢简洁自然的回答").fetchSemanticsNodes().isNotEmpty() && runBlocking { db.dao().allMemories().singleOrNull()?.content == "我喜欢简洁自然的回答" } }
        capture("38-memory")
        compose.onNodeWithContentDescription("启用记忆").performClick(); awaitUi { runBlocking { !shell.settingsStore.read().memoryActive } }
        assertEquals("我喜欢简洁自然的回答", runBlocking { db.dao().allMemories().single().content })
    }
    @Test fun aLateVoiceResultCannotReviveAClearedConversationAndUnconfiguredSpeechIsKeptPending() {
        launch()
        awaitUi { chat.voiceTarget() != null }
        val target = chat.voiceTarget()!!
        compose.runOnIdle { chat.clearConversation() }
        awaitUi { "chat-clear" !in chat.busy.value && chat.voiceTarget()?.generation != target.generation }
        compose.runOnIdle { chat.sendSpeech("午饭二十五元", true, target) }
        awaitUi { "chat-send" !in chat.busy.value }
        assertTrue(runBlocking { db.dao().allMessages().isEmpty() }); assertTrue(chat.draft.value.isEmpty())
        val fresh = chat.voiceTarget()!!
        compose.runOnIdle { chat.sendSpeech("今天午饭二十五元", true, fresh) }
        awaitUi { "chat-send" !in chat.busy.value && runBlocking { db.dao().allMessages().any { it.role == "user" && it.text == "今天午饭二十五元" } } && compose.onAllNodesWithText("今天午饭二十五元").fetchSemanticsNodes().isNotEmpty() }
        val turn = runBlocking { db.dao().allTurns().single() }
        assertEquals("queued", turn.state)
        assertEquals(1, runBlocking { db.dao().pendingCount().first() })
        assertTrue(runBlocking { db.dao().allLedger().isEmpty() })
        compose.onNodeWithText("今天午饭二十五元").assertIsDisplayed()

    }
    @Test fun grantingMicrophonePermissionDoesNotRecordUntilHeldAndTheKeyboardToggleRestoresFocus() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        org.robolectric.Shadows.shadowOf(context as Application).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        var captures = 0
        launch { _, result -> VoiceInputController({ object : SpeechDecoder {
            override fun begin() {}; override fun accept(samples: FloatArray) = ""; override fun finish() = ""; override fun close() {}
        } }, { captures++; error("Permission must not automatically start recording") }, result) }
        compose.onNodeWithContentDescription("语音转文字").performClick()
        awaitUi { compose.onAllNodesWithText("按住说话").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, captures); capture("41-voice-ready")
        compose.onNodeWithContentDescription("切换键盘输入").performClick()
        compose.onNode(hasSetTextAction()).assertIsFocused(); assertEquals(0, captures)
    }
    @Test fun aNextDraftCanStillBeTypedWhileVoiceAndSendingAreUnavailable() {
        compose.setContent { AfeiTheme { cn.afei.jiji.feature.chat.VoiceComposer(chat, enabled = false, image = { }) { } } }
        compose.onNode(hasSetTextAction()).assertIsEnabled().performTextInput("下一笔先写在这里")
        assertEquals("下一笔先写在这里", chat.draft.value)
        compose.onNodeWithContentDescription("语音转文字").assertIsNotEnabled()
    }
    @Test fun voiceHoldGestureSendsOnReleaseAndDiscardsAnUpwardSwipe() {
        var starts = 0; val releases = mutableListOf<Boolean>()
        compose.setContent { AfeiTheme { cn.afei.jiji.feature.chat.VoiceHoldButton(VoiceState(VoicePhase.READY), true, { starts++; true }, { releases += it }, { }, Modifier.fillMaxWidth()) } }
        val hold = compose.onNodeWithContentDescription("按住说话，上滑取消")
        hold.performTouchInput { down(center); advanceEventTime(800); up() }
        assertEquals(1, starts); assertEquals(listOf(false), releases)
        hold.performTouchInput { down(center); moveTo(center.copy(y = -200f)); up() }
        assertEquals(2, starts); assertEquals(listOf(false, true), releases)
    }
    @Test fun theTwoRowComposerKeepsItsModesAndThreeButtonsBelowTheFullWidthInput() {
        launch()
        val input = compose.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot
        val plus = compose.onNodeWithContentDescription("更多输入方式").fetchSemanticsNode().boundsInRoot
        val voice = compose.onNodeWithContentDescription("语音转文字").fetchSemanticsNode().boundsInRoot
        val send = compose.onNodeWithContentDescription("发送消息").fetchSemanticsNode().boundsInRoot
        val full = compose.onNodeWithContentDescription("完整权限").fetchSemanticsNode().boundsInRoot
        val smart = compose.onNodeWithContentDescription("智能").fetchSemanticsNode().boundsInRoot
        assertTrue(input.bottom <= plus.top + 1f); assertTrue(input.width > plus.width + voice.width + send.width)
        assertTrue(full.right <= smart.left + 1f); assertTrue(smart.right <= plus.left + 1f)
        assertTrue(plus.right <= voice.left + 1f); assertTrue(voice.right <= send.left + 1f)
        assertEquals(plus.bottom, voice.bottom, 1f); assertEquals(voice.bottom, send.bottom, 1f)
        compose.onNodeWithText("随手记，慢慢说").assertDoesNotExist(); compose.onNodeWithText("试试：一句话记两笔").assertDoesNotExist()
        capture("42-inline-composer")
        compose.onNodeWithContentDescription("更多输入方式").performClick()
        compose.onNodeWithText("拍照").assertIsDisplayed(); compose.onNodeWithText("相册").assertIsDisplayed(); capture("43-photo-panel")
        compose.onNodeWithContentDescription("收起更多输入方式").performClick()
        compose.onNodeWithText("拍照").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).performTextInput("炸鸡50元\n买水2元")
        compose.onNodeWithContentDescription("发送消息").assertIsEnabled()
    }
    @Test fun composerModesChangeRealSettingsIndependentlyWithoutErasingTheDraft() {
        launch(); awaitUi { chat.controls.value != null }
        compose.onNode(hasSetTextAction()).performTextInput("今天炸鸡50元")
        val generation = runBlocking { db.dao().state().generation }
        compose.onNodeWithContentDescription("完整权限").performClick()
        awaitUi { runBlocking { shell.settingsStore.read().fullAccess } }
        assertEquals("economy", runBlocking { shell.settingsStore.read().contextMode })
        compose.onNodeWithContentDescription("智能").performClick()
        awaitUi { runBlocking { shell.settingsStore.read().let { it.fullAccess && it.contextMode == "balanced" } } }
        assertEquals("今天炸鸡50元", chat.draft.value)
        assertTrue(runBlocking { db.dao().state().generation > generation })
        capture("49-composer-modes-on")
        compose.onNodeWithContentDescription("完整权限").performClick()
        awaitUi { runBlocking { !shell.settingsStore.read().fullAccess } }
        assertEquals("balanced", runBlocking { shell.settingsStore.read().contextMode })
        compose.onNodeWithContentDescription("智能").performClick()
        awaitUi { runBlocking { shell.settingsStore.read().contextMode == "economy" } }
        assertTrue(runBlocking { db.dao().allLedger().isEmpty() && db.dao().allPlans().isEmpty() }); assertTrue(apiRequests.isEmpty())
    }
    @Test fun anOffDayStillExposesTheSavedPlanAndCanOpenItsNextScheduledDate() {
        runBlocking {
            val plan = Plan(newMeta(db.dao().state().epoch, id = "off-day-plan"), "非执行日也能找到的计划", PlanKind.DAILY, "2026-11-01", weekdaysJson = "[1,3,5]")
            records.execute(MutationBatch("off-day-seed", plan.meta.epoch, listOf(Mutation.Put(plan, 0))))
        }
        launch(); openPlans()
        awaitUi { plans.plans.value.size == 1 && compose.onAllNodesWithText("全部计划 · 1 项").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("全部计划 · 1 项").performScrollTo().performClick()
        compose.onNodeWithText("非执行日也能找到的计划").assertExists()
        compose.onNodeWithText("日程中的下次安排：2026-11-02 星期一").assertExists()
        capture("51-off-day-all-plans", dialog = true)
        compose.onNodeWithText("查看安排日期").performClick()
        awaitUi {
            plans.week.value.selected?.toString() == "2026-11-02" &&
                plans.rows.value.any { it.plan.meta.id == "off-day-plan" && it.day.toString() == "2026-11-02" } &&
                compose.onAllNodesWithText("查看安排日期").fetchSemanticsNodes().isEmpty() &&
                compose.onAllNodesWithText("非执行日也能找到的计划").fetchSemanticsNodes().size == 1
        }
        compose.onNodeWithText("非执行日也能找到的计划").assertExists()
        capture("52-next-scheduled-day")
    }
    @Test @Config(qualifiers = "w320dp-h720dp-xhdpi") fun aNarrowLargeFontComposerKeepsTheRightButtonsVisibleAndItsModesReachable() {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                AfeiTheme { MainNavigation(shell = shell, ledger = ledger, plans = plans, notes = notes, health = health, chat = chat, account = account) }
            }
        }
        awaitUi { chat.controls.value != null }
        val input = compose.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot
        val plus = compose.onNodeWithContentDescription("更多输入方式").fetchSemanticsNode().boundsInRoot
        val send = compose.onNodeWithContentDescription("发送消息").fetchSemanticsNode().boundsInRoot
        assertTrue(input.bottom <= plus.top + 1f)
        assertTrue(send.right <= compose.onRoot().fetchSemanticsNode().boundsInRoot.right)
        compose.onNodeWithContentDescription("智能").performScrollTo().performClick()
        awaitUi { runBlocking { shell.settingsStore.read().contextMode == "balanced" } }
        compose.onNodeWithContentDescription("语音转文字").assertIsDisplayed(); compose.onNodeWithContentDescription("发送消息").assertIsDisplayed()
        capture("50-narrow-composer-large-font")
    }
    @Test fun recordingHidesTheActualAppChromeTracksTheFingerAndReturnsWithoutMovingChat() {
        runBlocking { val turn = conversations.create("录音时这条聊天留在原位"); conversations.persist(turn.copy(state = "done"), "位置保持不动") }
        val harness = UiVoiceHarness(); grantMicrophone(); launch(harness.factory)
        awaitUi { chat.voiceTarget() != null && compose.onAllNodesWithText("位置保持不动").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("语音转文字").performClick()
        awaitUi { compose.onAllNodesWithText("按住说话").fetchSemanticsNodes().isNotEmpty() }
        val anchor = compose.onNodeWithText("位置保持不动").fetchSemanticsNode().boundsInRoot
        val center = compose.onNodeWithContentDescription("按住说话，上滑取消").fetchSemanticsNode().boundsInRoot.center
        val root = compose.onRoot()
        root.performTouchInput { down(center) }
        awaitUi { compose.onAllNodesWithContentDescription("录音覆盖层").fetchSemanticsNodes().isNotEmpty() && (harness.capture?.samples ?: 0) >= 6400 }
        compose.onNodeWithContentDescription("打开记账").assertDoesNotExist(); compose.onNodeWithContentDescription("更多输入方式").assertDoesNotExist()
        assertEquals(anchor, compose.onNodeWithText("位置保持不动").fetchSemanticsNode().boundsInRoot)
        capture("39-voice-recording")
        root.performTouchInput { moveTo(center + Offset(-180f, -30f)); advanceEventTime(160) }; capture("44-voice-left")
        root.performTouchInput { moveTo(center + Offset(180f, -30f)); advanceEventTime(160) }; capture("45-voice-right")
        root.performTouchInput { moveTo(center + Offset(80f, -180f)); advanceEventTime(160) }
        compose.onNodeWithText("松手取消").assertIsDisplayed(); capture("40-voice-cancel")
        root.performTouchInput { moveTo(center + Offset(30f, -105f)); advanceEventTime(160) }
        compose.onNodeWithText("松手取消").assertIsDisplayed()
        root.performTouchInput { moveTo(center + Offset(10f, -60f)); advanceEventTime(160) }
        compose.onNodeWithText("松手发送，上滑取消").assertIsDisplayed(); capture("46-voice-return")
        root.performTouchInput { up() }
        awaitUi { runBlocking { db.dao().allMessages().count { it.role == "user" && it.text.contains("炸鸡50") } == 1 } }
        awaitUi { compose.onAllNodesWithContentDescription("录音覆盖层").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithContentDescription("打开记账").assertIsDisplayed()
        assertTrue(runBlocking { db.dao().allLedger().isEmpty() }); capture("47-voice-sent")
    }
    @Test fun theOverlayCanCancelWithoutSendingAndAnEditedDraftDisablesLateAutoSend() {
        val gate = java.util.concurrent.CountDownLatch(1)
        val harness = UiVoiceHarness(gate); grantMicrophone(); launch(harness.factory)
        awaitUi { chat.voiceTarget() != null }
        compose.onNodeWithContentDescription("语音转文字").performClick()
        awaitUi { compose.onAllNodesWithText("按住说话").fetchSemanticsNodes().isNotEmpty() }
        try {
            val center = compose.onNodeWithContentDescription("按住说话，上滑取消").fetchSemanticsNode().boundsInRoot.center
            compose.onRoot().performTouchInput { down(center) }
            awaitUi { harness.capture?.closed == false && (harness.capture?.samples ?: 0) >= 6400 }
            val actions = compose.onNodeWithContentDescription("录音覆盖层").fetchSemanticsNode().config[SemanticsActions.CustomActions]
            compose.runOnIdle { assertTrue(actions.first { it.label == "取消这段语音" }.action()) }
            compose.onRoot().performTouchInput { up() }
            awaitUi { harness.capture?.closed == true }
            assertTrue(runBlocking { db.dao().allMessages().isEmpty() })
            awaitUi { compose.onAllNodesWithText("按住说话").fetchSemanticsNodes().isNotEmpty() }
            val next = compose.onNodeWithContentDescription("按住说话，上滑取消").fetchSemanticsNode().boundsInRoot.center
            compose.onRoot().performTouchInput { down(next) }
            awaitUi { harness.capture?.closed == false && (harness.capture?.samples ?: 0) >= 6400 }
            compose.onRoot().performTouchInput { up() }
            awaitUi { harness.finishing.count == 0L }
            compose.onNodeWithContentDescription("切换键盘输入").performClick()
            compose.onNode(hasSetTextAction()).performTextInput("我先补一句：")
            capture("48-transcribing-edit")
            gate.countDown()
            awaitUi { chat.draft.value.contains("炸鸡50") }
            assertTrue(chat.draft.value.startsWith("我先补一句：")); assertTrue(runBlocking { db.dao().allMessages().isEmpty() })
        } finally { gate.countDown() }
    }
    @Test fun assistantMarkdownRendersBoldWithoutShowingDelimitersOrInternalBlocks() {
        compose.setContent { AfeiTheme { cn.afei.jiji.feature.chat.AssistantBody(AssistantText.visible("<analysis>内部步骤</analysis>**先说今天这笔午饭。 **\n\n- 午饭15元\n\n`2 * 3`"), Modifier.fillMaxWidth()) } }
        awaitUi { compose.onAllNodesWithText("先说今天这笔午饭。").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("先说今天这笔午饭。").assertIsDisplayed()
        compose.onNodeWithText("**先说今天这笔午饭。**").assertDoesNotExist()
        compose.onNodeWithText("**先说今天这笔午饭。 **").assertDoesNotExist()
        compose.onNodeWithText("内部步骤", substring = true).assertDoesNotExist()
        compose.onNodeWithText("2 * 3", substring = true).assertIsDisplayed()
        capture("32-native-markdown")
    }
    @Test fun clearingFromTheChatMenuKeepsSavedRecordsAndStartsAnEmptyConversation() {
        runBlocking {
            val turn = conversations.create("这是待清理的旧聊天")
            conversations.persist(turn.copy(state = "done"), "旧回复")
            records.execute(MutationBatch("clear-kept-ledger", "ui-test", listOf(Mutation.Put(LedgerEntry(newMeta("ui-test", id = "kept"), LedgerType.EXPENSE, 1500, "餐饮", "午饭", "2026-11-01", zoneId = "Asia/Shanghai"), 0))))
        }
        launch(); awaitUi { compose.onAllNodesWithText("这是待清理的旧聊天").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("管家更多选项").performClick()
        compose.onNodeWithText("清理对话").performClick()
        compose.onNodeWithText("清理这段对话？").assertIsDisplayed()
        compose.onNodeWithText("清理对话").performClick()
        awaitUi { runBlocking { db.dao().recentMessages().isEmpty() } }
        compose.onNodeWithText("这是待清理的旧聊天").assertDoesNotExist()
        assertEquals(1500L, runBlocking { db.dao().ledger("kept")!!.cents })
        capture("33-cleared-chat")
    }
    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun shortChatWithLargeFontsAndAnAttachmentKeepsConversationAndSendAvailable() {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                AfeiTheme { Box(Modifier.fillMaxWidth().height(420.dp)) { cn.afei.jiji.feature.chat.ChatScreen(chat, {}, {}) } }
            }
        }
        compose.runOnIdle { chat.draftImages.value = listOf(testChatImage()); chat.changeDraft("这是保留在输入框中的多行内容\n第二行继续说明\n第三行依然可以编辑") }
        awaitUi { compose.onAllNodesWithContentDescription("聊天图片1").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("发送消息").assertIsDisplayed().assertIsEnabled()
        val before = compose.onNodeWithContentDescription("聊天记录").fetchSemanticsNode().boundsInRoot
        assertTrue("Conversation needs visible reading space", before.height >= 128f)
        capture("rc19-chat-short-320-font2")
        compose.onNodeWithContentDescription("更多输入方式").performClick()
        compose.onNodeWithText("拍照").assertIsDisplayed(); compose.onNodeWithText("相册").assertIsDisplayed()
        assertEquals(before.height, compose.onNodeWithContentDescription("聊天记录").fetchSemanticsNode().boundsInRoot.height, 1f)
        assertTrue(runBlocking { db.dao().allLedger().isEmpty() })
    }

    @Test fun imageDraftCanBeQueuedWithoutTextAndTheVoiceAndPhotoEntrypointsAreVisible() {
        launch(); compose.runOnIdle { chat.draftImages.value = listOf(testChatImage()) }
        awaitUi { compose.onAllNodesWithContentDescription("聊天图片1").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("聊天图片1").performClick()
        compose.onNodeWithText("图片预览").assertIsDisplayed()
        compose.onNodeWithText("关闭").performClick()
        awaitUi { compose.onAllNodesWithText("图片预览").fetchSemanticsNodes().isEmpty() }
        assertEquals(1, chat.draftImages.value.size)
        compose.onNodeWithContentDescription("更多输入方式").assertIsDisplayed()
        compose.onNodeWithContentDescription("语音转文字").assertIsDisplayed()
        compose.onNodeWithContentDescription("发送消息").assertIsEnabled().performClick()
        awaitUi { runBlocking { db.dao().allImages().size == 1 && db.dao().allTurns().singleOrNull()?.state == "queued" } }
        assertTrue(runBlocking { db.dao().allLedger().isEmpty() }); assertTrue(apiRequests.isEmpty())
        assertTrue(runBlocking { db.dao().allTurns().single().state == "queued" })
        awaitUi { compose.onAllNodesWithText("原话已保留，尚未提交这次操作。配置 AI 后可从待处理列表继续。").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("原话已保留，尚未提交这次操作。配置 AI 后可从待处理列表继续。").assertIsDisplayed()
        capture("34-photo-message")
    }
    @Test fun recognizedSpeechCanBeCorrectedBeforeTheUserSendsIt() {
        launch(); compose.runOnIdle { chat.appendSpeech("午饭五十元") }
        awaitUi { compose.onAllNodesWithText("午饭五十元").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(runBlocking { db.dao().allTurns().isEmpty() }); assertTrue(apiRequests.isEmpty())
        compose.onNode(hasSetTextAction()).performTextReplacement("午饭十五元")
        storeDraftPending()
        awaitUi { runBlocking { db.dao().allTurns().size == 1 } }
        val source = runBlocking { db.dao().message(db.dao().allTurns().single().userMessageId)!! }
        assertEquals("午饭十五元", source.text)
        assertTrue(runBlocking { db.dao().allLedger().isEmpty() }); assertTrue(apiRequests.isEmpty())
    }
    @Test fun aTrainingPlanLetsTheUserCheckOneActionWithoutCompletingTheOthers() {
        runBlocking {
            val plan = Plan(newMeta("ui-test", id = "workout"), "推日训练", PlanKind.DAY, "2026-11-01", "2026-11-01", "16:00",
                stepsJson = Json.encodeToString(listOf(PlanStep("warmup", "热身", "舒适活动5分钟"), PlanStep("press", "推举", "按确认的方案完成"))))
            records.execute(MutationBatch("training-ui", "ui-test", listOf(Mutation.Put(plan, 0))))
        }
        launch(); openPlans()
        awaitUi { compose.onAllNodesWithText("动作 0/2 · 展开").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("动作 0/2 · 展开").performClick()
        compose.onNodeWithContentDescription("动作：热身").performClick()
        awaitUi { runBlocking { db.dao().progress("workout", "2026-11-01")?.completedStepsJson?.contains("warmup") == true } }
        compose.onNodeWithContentDescription("动作：热身").assertIsOn()
        compose.onNodeWithContentDescription("动作：推举").assertIsOff()
        assertFalse(runBlocking { db.dao().progress("workout", "2026-11-01")!!.done })
        assertTrue(apiRequests.isEmpty()); capture("30-training-action-checklist")
    }
    @Test fun aGuidanceReportShowsActualSourceTypesAndDisappearsWhenItsGoalIsRemoved() {
        val value = runBlocking {
            val turn = conversations.create("我想健身")
            val sentence = "Use relevant guidance to adapt activity to individual needs."
            val sources = listOf(
                WebSource("S1", "https://www.cdc.gov/physical-activity-basics/guidelines/adults.html", "CDC · 公开活动资料", sentence, "public_institution", "cdc.gov", turn.createdAt, content = sentence, read = true),
                WebSource("S2", "https://www.nhs.uk/live-well/exercise/how-to-improve-strength-flexibility/", "NHS · 力量与柔韧性", sentence, "public_institution", "nhs.uk", turn.createdAt, content = sentence, read = true))
            val findings = listOf(WebEvidence.assess(ResearchFinding("建议需要结合个人条件", "consistent", sources.map { EvidenceQuote(it.id, sentence) }), sources))
            val guide = GuidanceSession("ui-guidance", "ui-test", turn.generation, "fitness", turn.userMessageId, turn.createdAt, turn.createdAt,
                stage = "advice", summary = "先确认目标、训练经验和能安排的时间，再完善具体计划。", sourcesJson = Json.encodeToString(sources), findingsJson = Json.encodeToString(findings))
            db.dao().put(guide)
            conversations.persist(turn.copy(state = "done", guidanceId = guide.id), "先看看目标和时间安排，建议可以继续完善。")
            turn
        }
        launch()
        awaitUi { compose.onAllNodesWithText("查看方案与公开资料").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("查看方案与公开资料").performClick()
        compose.onNodeWithText("讨论概要").assertIsDisplayed()
        compose.onNodeWithText("不同机构资料已对照 · 模型判断一致").assertIsDisplayed()
        capture("31-guidance-report-and-sources", dialog = true)
        runBlocking { records.execute(MutationBatch("remove-guidance-goal", "ui-test", listOf(Mutation.Delete("message", value.userMessageId, 1)))) }
        awaitUi { compose.onAllNodesWithText("方案讨论与资料").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("查看方案与公开资料").assertDoesNotExist()
        assertNull(runBlocking { db.dao().guidance("ui-guidance") })
    }
    @Test fun ledgerFiltersShareOneRowAndAnOverQuotaMonthHasAClearStatus() {
        runBlocking {
            records.execute(MutationBatch("quota-ui-seed", "ui-test", listOf(
                Mutation.Put(Quota(newMeta("ui-test", id = "quota"), "day", 2500, "[]", false), 0),
                Mutation.Put(LedgerEntry(newMeta("ui-test", id = "water-over-quota"), LedgerType.EXPENSE, 3000, "饮品", "买水", "2026-11-01", zoneId = "Asia/Shanghai"), 0))))
        }
        launch(); compose.onNodeWithContentDescription("打开记账").performClick()
        awaitUi { compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "已超额，已使用120%")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("超额 ¥5.00 · 120%").assertIsDisplayed()
        compose.onNodeWithText("已花 ¥30.00").assertIsDisplayed()
        compose.onNodeWithText("每日配额").assertIsDisplayed()
        compose.onNodeWithText("¥25.00").assertIsDisplayed()
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "已超额，已使用120%")).assertIsDisplayed()
        val tops = listOf("全部", "支出", "收入", "退款", "转账", "其他").map { compose.onNode(hasText(it) and hasClickAction()).fetchSemanticsNode().boundsInRoot.top }
        assertTrue("All six filters must share one row", tops.max() - tops.min() < .5f)
        capture("27-ledger-filters-and-over-quota")
        compose.onNodeWithText("其他").performClick()
        compose.onNodeWithText("分类、备注或金额").performTextInput("买水")
        compose.onNodeWithText("应用筛选").performClick()
        awaitUi { ledger.filter.value.query == "买水" }
        compose.onNodeWithContentDescription("下个月").performClick()
        awaitUi { ledger.month.value == YearMonth.of(2026, 12) }
        compose.onNodeWithText("本月").assertIsDisplayed()
        val date = compose.onNodeWithText("2026年12月").fetchSemanticsNode().boundsInRoot
        val range = compose.onNodeWithTag("ledger-period-control").fetchSemanticsNode().boundsInRoot
        val center = compose.onRoot().fetchSemanticsNode().boundsInRoot.center.x
        assertEquals(center, date.center.x, .5f)
        assertTrue(range.top >= compose.onNodeWithTag("ledger-summary").fetchSemanticsNode().boundsInRoot.bottom)
        capture("28-ledger-other-month")
    }
    /** Layout review only: a realistic week of records seeded straight into the store, so the main pages can be compared with the design references. */
    @Test fun mainPagesWithAWeekOfRecordsForLayoutReview() {
        runBlocking {
            val put = mutableListOf<Mutation>()
            put += Mutation.Put(BalanceAccount(newMeta("ui-test", id = "balance"), 492200, 0), 0)
            put += Mutation.Put(LedgerEntry(newMeta("ui-test", id = "g-income"), LedgerType.INCOME, 500000, "收入", "工资", "2026-11-01", zoneId = "Asia/Shanghai"), 0)
            listOf(Triple("便利店", "伙食", 4550L), Triple("咖啡厅", "伙食", 3200L), Triple("聚餐", "伙食", 70250L), Triple("打车", "交通", 22000L),
                Triple("超市采购", "购物", 20280L), Triple("日用品", "购物", 7720L)).forEachIndexed { i, (note, category, cents) ->
                put += Mutation.Put(LedgerEntry(newMeta("ui-test", id = "g-expense-$i"), LedgerType.EXPENSE, cents, category, note, "2026-11-01", zoneId = "Asia/Shanghai"), 0)
            }
            listOf("09:30" to "团队周会", "14:00" to "健身计划", "15:00" to "牙医预约").forEachIndexed { i, (clock, title) ->
                put += Mutation.Put(Plan(newMeta("ui-test", id = "g-plan-$i"), title, PlanKind.DAY, "2026-11-01", "2026-11-01", clock), 0)
            }
            listOf("今天灵感" to "去超市买牛奶、鸡蛋、面包", "晚上 19:00" to "回复小王消息", "给绿植浇水" to "已完成", "周末计划" to "看《繁花》").forEachIndexed { i, (title, body) ->
                put += Mutation.Put(Note(newMeta("ui-test", id = "g-note-$i"), title, body, false), 0)
            }
            listOf(62900L, 62800L, 62600L, 62700L, 62600L, 62800L, 62500L).forEachIndexed { i, grams ->
                put += Mutation.Put(Measurement(newMeta("ui-test", id = "g-weight-$i"), "2026-10-%02dT07:30".format(26 + i).replace("2026-10-32", "2026-11-01"), "Asia/Shanghai", grams, 1830 - i * 2), 0)
            }
            put += Mutation.Put(Profile(newMeta("ui-test", id = "profile"), 1750, null, birthYear = 1998), 0)
            put.chunked(20).forEachIndexed { i, part -> records.execute(MutationBatch("layout-review-$i", "ui-test", part)) }
        }
        launch()
        // The page view models only collect while their page is on screen, so wait on the steward page itself.
        awaitUi { compose.onAllNodesWithTag("magazine-title").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        // The highlights are the seeded records themselves: at noon the next open plan is the 14:00 one.
        awaitUi { compose.onAllNodesWithText("下一项：下午 14:00 健身计划").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("最近一笔：", substring = true).assertIsDisplayed()
        compose.onNodeWithText("最新小字条：", substring = true).assertIsDisplayed()
        capture("g1-steward")
        openPlans(fold = false)
        awaitUi { plans.rows.value.size == 3 && compose.onAllNodesWithText("今日日程").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("2026-11-30").assertIsDisplayed()
        capture("g2-plans")
        compose.onNodeWithContentDescription("收起月历").performClick()
        capture("g3-plans-week")
        compose.onNodeWithText("小字条").performClick()
        awaitUi { compose.onAllNodesWithText("周末计划").fetchSemanticsNodes().isNotEmpty() }
        // In 小字条 mode the highlighted tab says so instead of 计划.
        compose.onNodeWithTag("nav-icon-plan", useUnmergedTree = true).assertTextEquals("小字条")
        capture("g4-notes")
        compose.onNodeWithContentDescription("打开记账").performClick()
        awaitUi { compose.onAllNodesWithText("超市采购").fetchSemanticsNodes().isNotEmpty() || compose.onAllNodesWithText("支出分布 · BY CATEGORY").fetchSemanticsNodes().isNotEmpty() }
        capture("g5-ledger")
        compose.waitForIdle(); compose.onNode(hasScrollAction() and hasAnyDescendant(hasText("支出分布 · BY CATEGORY"))).performTouchInput { swipeUp() }; compose.waitForIdle()
        capture("g6-ledger-receipts")
        compose.onNodeWithContentDescription("打开健康").performClick()
        awaitUi { compose.onAllNodesWithText("近7天").fetchSemanticsNodes().isNotEmpty() && health.recent.value.size == 6 }
        capture("g7-health")
        compose.waitForIdle(); compose.onNode(hasScrollAction() and hasAnyDescendant(hasText("近7天"))).performTouchInput { swipeUp() }; compose.waitForIdle()
        // Five readings show, each with its time and where it came from.
        assertTrue(compose.onAllNodesWithText("早 07:30  ·  手动记录").fetchSemanticsNodes().size >= 3)
        capture("g8-health-recent")
        compose.onNodeWithContentDescription("打开我的").performClick()
        awaitUi { compose.onAllNodesWithText("连续记录", substring = true).fetchSemanticsNodes().isNotEmpty() }
        capture("g9-account")
    }
    @Test fun theCalendarOpensOnTheWholeMonthAndFoldsToTheChosenWeek() {
        launch(); openPlans(fold = false)
        awaitUi { plans.week.value.selected == LocalDate.parse("2026-11-01") }
        compose.onNodeWithContentDescription("2026-11-30").assertIsDisplayed()
        compose.onNodeWithText("2026年11月").assertIsDisplayed()
        compose.onNodeWithContentDescription("2026-11-01，今天").assertIsSelected()
        capture("57-plan-month-open")
        compose.onNodeWithContentDescription("收起月历").performClick()
        compose.onNodeWithContentDescription("2026-10-31").assertIsDisplayed()
        compose.onNodeWithContentDescription("2026-11-30").assertDoesNotExist()
        compose.onNodeWithContentDescription("展开整月").performClick()
        compose.onNodeWithContentDescription("2026-11-30").assertIsDisplayed()
    }
    @Test fun theSelectedDateAndTheRealTodayHaveIndependentMarkers() {
        launch(); openPlans()
        awaitUi { plans.week.value.selected == LocalDate.parse("2026-11-01") }
        compose.onNodeWithText("今天").assertIsDisplayed()
        compose.onNodeWithContentDescription("2026-10-31").performClick()
        awaitUi { plans.week.value.selected == LocalDate.parse("2026-10-31") }
        compose.onNodeWithText("今天").assertDoesNotExist()
        compose.onNodeWithContentDescription("2026-10-31").assertIsSelected()
        compose.onNodeWithContentDescription("2026-11-01，今天").assertIsNotSelected()
        val heading = compose.onNodeWithText("2026年10月").fetchSemanticsNode().boundsInRoot.center.x
        assertEquals(compose.onRoot().fetchSemanticsNode().boundsInRoot.center.x, heading, .5f)
        capture("29-plan-selected-date-and-today")
    }
    @Test fun globalSearchFindsLedgerPlanAndNoteWithoutCallingTheModel() {
        runBlocking {
            records.execute(MutationBatch("rent-seed", "ui-test", listOf(
                Mutation.Put(LedgerEntry(newMeta("ui-test", id = "rent-ledger"), LedgerType.EXPENSE, 100000, "生活", "房租支出", "2026-11-01", zoneId = "Asia/Shanghai"), 0),
                Mutation.Put(Plan(newMeta("ui-test", id = "rent-plan"), "交房租计划", PlanKind.DAY, "2026-11-01", "2026-11-01"), 0),
                Mutation.Put(Note(newMeta("ui-test", id = "rent-note"), "房租字条", "房东账号", false), 0))))
        }
        launch(); compose.onNodeWithContentDescription("全局搜索").performClick()
        compose.onNodeWithText("搜索记录").performTextInput("房租")
        awaitUi(15_000) { compose.onAllNodesWithText("房租支出").fetchSemanticsNodes().isNotEmpty() && compose.onAllNodesWithText("交房租计划").fetchSemanticsNodes().isNotEmpty() && compose.onAllNodesWithText("房租字条").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(apiRequests.isEmpty()); capture("22-local-global-search", dialog = true)
    }
    @Test fun rawMessagesCanBeSavedAndDiscardedInThePendingSheetWithoutNetworkAccess() {
        launch()
        compose.onNodeWithText("说点什么…").performTextInput("午饭12元，先留着")
        awaitUi { chat.draft.value == "午饭12元，先留着" }
        storeDraftPending()
        awaitUi { runBlocking { db.dao().allTurns().any { it.state == "queued" } } }
        compose.onNodeWithContentDescription("管家更多选项").performClick()
        awaitUi { compose.onAllNodesWithText("待处理 · 1").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("待处理 · 1").performClick()
        awaitUi { compose.onAllNodesWithText("原话已保留，尚未入账").fetchSemanticsNodes().isNotEmpty() }
        capture("23-pending-raw-message", dialog = true)
        compose.onNodeWithText("取消这次操作").performClick()
        awaitUi { runBlocking { db.dao().allTurns().all { it.state == "cancelled" } } }
        assertTrue(apiRequests.isEmpty()); assertTrue(runBlocking { db.dao().allLedger().isEmpty() })
    }
    @Test fun flingingThePersonaFormAtTheBottomSettlesWithoutMovingTheSheetAgain() {
        launch(); compose.onNodeWithContentDescription("打开我的").performClick()
        compose.onNodeWithText("管家的性格").performClick()
        compose.onNodeWithText("保存性格")
        compose.onNodeWithText("示例二 · 希望它回应").performScrollTo()
        val scroll = hasScrollAction() and hasAnyDescendant(hasText("管家的名字")) and hasAnyDescendant(hasText("示例二 · 希望它回应"))
        repeat(3) { compose.onNode(scroll).performTouchInput { swipeUp() } }
        compose.mainClock.advanceTimeBy(2000); compose.waitForIdle()
        val title = hasText("管家的性格") and hasAnyAncestor(isDialog())
        val top = compose.onNode(title).fetchSemanticsNode().boundsInRoot.top
        repeat(12) { compose.mainClock.advanceTimeBy(100); compose.waitForIdle(); assertEquals(top, compose.onNode(title).fetchSemanticsNode().boundsInRoot.top, 0.5f) }
        compose.onNodeWithText("保存性格").assertIsDisplayed(); capture("24-persona-scroll-stable", dialog = true)
    }
    @Test @Config(qualifiers = "w320dp-h720dp-xhdpi") fun largeFontsOnANarrowScreenKeepThePersonaSaveButtonAccessible() {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                AfeiTheme { MainNavigation(shell = shell, ledger = ledger, plans = plans, notes = notes, health = health, chat = chat, account = account) }
            }
        }
        compose.onNodeWithContentDescription("打开我的").performClick()
        compose.onNodeWithText("管家的性格").performScrollTo().performClick()
        compose.onNodeWithText("保存性格").assertIsDisplayed()
        capture("25-narrow-screen-large-font", dialog = true)
    }
    @Test fun skippingOnePlanOccurrenceKeepsTheNextDaysArrangement() {
        runBlocking { records.execute(MutationBatch("skip-seed", "ui-test", listOf(Mutation.Put(Plan(newMeta("ui-test", id = "skip-water"), "喝水", PlanKind.DAILY, "2026-11-01", clock = "16:00"), 0)))) }
        launch(); openPlans()
        awaitUi { compose.onAllNodesWithContentDescription("调整计划喝水").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("调整计划喝水").performClick()
        compose.onNodeWithText("确认调整").performClick()
        awaitUi { compose.onAllNodesWithText("这次已跳过").fetchSemanticsNodes().isNotEmpty() }
        assertNull(runBlocking { PlanSchedule(db.dao().plan("skip-water")!!).timing(LocalDate.parse("2026-11-02")).state })
        capture("26-plan-skip-once")
    }
    private fun storeDraftPending() {
        compose.onNodeWithContentDescription("管家更多选项").performClick()
        compose.onNodeWithText("存为待处理").performClick()
    }
    private fun grantMicrophone() {
        shadowOf(ApplicationProvider.getApplicationContext<Context>() as Application).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
    }
    /** UI-only input double. Production recognition is checked separately with real native audio. */
    private class UiVoiceHarness(private val gate: java.util.concurrent.CountDownLatch? = null) {
        @Volatile var capture: UiVoiceCapture? = null
        val finishing = java.util.concurrent.CountDownLatch(1)
        val factory: VoiceControllerFactory = { _, result -> VoiceInputController({ object : SpeechDecoder {
            override fun begin() { }
            override fun accept(samples: FloatArray) = ""
            override fun finish(): String {
                finishing.countDown()
                check(gate?.await(8, java.util.concurrent.TimeUnit.SECONDS) != false)
                return "帮我记一下今天吃了炸鸡50块钱"
            }
            override fun close() { }
        } }, { UiVoiceCapture().also { capture = it } }, result) }
    }
    private class UiVoiceCapture : SpeechCapture {
        @Volatile var samples = 0
        @Volatile var closed = false
        @Volatile private var stopped = false
        override fun start() { }
        override fun read(buffer: ShortArray): Int {
            Thread.sleep(100)
            if (stopped) return 0
            buffer.fill((1200 + samples / 1600 % 7 * 250).toShort()); samples += buffer.size
            return buffer.size
        }
        override fun stop() { stopped = true }
        override fun close() { stopped = true; closed = true }
    }
    /** 计划 opens on the whole month; tests about the day's list fold it to the week first, as a user would. */
    private fun openPlans(fold: Boolean = true) {
        compose.onNodeWithContentDescription("打开计划").performClick(); compose.waitForIdle()
        if (fold && compose.onAllNodesWithContentDescription("收起月历").fetchSemanticsNodes().isNotEmpty()) { compose.onNodeWithContentDescription("收起月历").performClick(); compose.waitForIdle() }
    }
    private fun awaitUi(timeout: Long = 10_000, condition: () -> Boolean) {
        compose.waitUntil(timeout) { shadowOf(Looper.getMainLooper()).idle(); condition() }
    }
    private fun capture(name: String, dialog: Boolean = false, settle: Boolean = true) {
        if (settle) compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        val directory = File(System.getProperty("afei.ui.captureDirectory")); directory.mkdirs()
        File(directory, "$name.png").outputStream().use { (if (dialog) compose.onNode(isDialog()) else compose.onRoot()).captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun replyingDuiToTheNativeConfirmationRemovesACompletedDailyPlanAndHidesOldInternalTags() {
        runBlocking {
            shell.settingsStore.update { it.copy(apiBase = "https://provider.example/v1", model = "test-model", externalAiAcknowledged = true) }
            apiKeys.values["https://provider.example/v1"] = "test-only-key"
            records.execute(MutationBatch("water-seed", "ui-test", listOf(Mutation.Put(Plan(newMeta("ui-test", id = "daily-water"), "每天早上十点喝水", PlanKind.DAILY, "2026-11-01", null, "10:00"), 0))))
            records.execute(MutationBatch("water-complete", "ui-test", listOf(Mutation.Progress("daily-water", "2026-11-01", true, 1))))
            val turn = conversations.create("撤销那个计划")
            val json = Json { encodeDefaults = true; classDiscriminator = "recordType" }
            conversations.persist(turn.copy(state = "awaiting_confirmation", frozenActions = json.encodeToString<List<Mutation>>(listOf(Mutation.Delete("plan", "daily-water", 2)))), "取消整个计划：每天早上十点喝水。回复‘对’确认。")
            // Old rc5 content must be filtered at rendering time as well as on new persistence.
            val message = db.dao().message(turn.assistantMessageId)!!
            db.dao().put(message.copy(text = message.text + "<result>{\"摘要\":[\"对\"],\"意图\":\"撤销\",\"状态\":\"待确认\"}</result>", meta = message.meta.copy(createdAt = message.meta.createdAt - 1000)))
            val user = db.dao().message(turn.userMessageId)!!
            db.dao().put(user.copy(meta = user.meta.copy(createdAt = user.meta.createdAt - 1000)))
        }
        launch()
        awaitUi { compose.onAllNodesWithText("确认修改").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("<result>", substring = true).assertDoesNotExist()
        compose.onNodeWithText("\"摘要\"", substring = true).assertDoesNotExist()
        capture("19-plan-cancel-confirmation")
        compose.onNodeWithText("说点什么…").performTextInput("对")
        awaitUi { chat.draft.value == "对" }
        compose.onNodeWithContentDescription("发送消息").performClick()
        awaitUi(15_000) { runBlocking { db.dao().plan("daily-water")!!.meta.deletedAt != null } && engine.live.value == null && compose.onAllNodesWithText("实际记录 · 1 项").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("对").assertIsDisplayed()
        compose.onNodeWithText("确认修改").assertDoesNotExist()
        compose.onNodeWithText("<result>", substring = true).assertDoesNotExist()
        capture("20-plan-cancel-receipt")
        openPlans()
        awaitUi { compose.onAllNodesWithText("过往计划").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("每天早上十点喝水").assertDoesNotExist()
        assertTrue(runBlocking { db.dao().pendingReminders().none { it.objectId == "daily-water" } })
        capture("21-plan-canceled-list")
    }

    @Test fun personaAndContextPreferencesSaveAndAnExplicitProfileFactIsVisibleInMemory() {
        launch(); compose.onNodeWithContentDescription("打开我的").performClick()
        compose.onNodeWithText("管家的性格").performClick()
        compose.onNodeWithText("管家的名字").performTextReplacement("阿飞")
        compose.onNodeWithText("它是什么样的管家").performTextReplacement("陪我记清日常，也能聊聊家常")
        capture("16-steward-persona", dialog = true)
        compose.onNodeWithText("管家模式").assertDoesNotExist()
        compose.onNodeWithText("节省（默认）").assertDoesNotExist()
        capture("17-steward-context-budget", dialog = true)
        compose.onNodeWithText("保存性格").performClick()
        awaitUi { runBlocking { shell.settingsStore.read().persona.name == "阿飞" } }
        compose.onNodeWithContentDescription("打开AI 管家").performClick()
        compose.onNodeWithContentDescription("智能").performClick()
        awaitUi { runBlocking { shell.settingsStore.read().contextMode == "balanced" } }
        capture("17-steward-context-budget")
        compose.onNodeWithContentDescription("管家更多选项").performClick()
        compose.onNodeWithText("记忆").performClick()
        compose.onNodeWithText("亲自补充").performClick()
        compose.onNodeWithText("你的说明").performTextInput("现在做仓管，不跑外卖了")
        compose.onNodeWithText("类别：其他记忆").performClick()
        compose.onNodeWithText("目前工作").performClick()
        compose.onNodeWithText("保存").performClick()
        awaitUi { runBlocking { db.dao().memoryBySlot("occupation")?.content == "现在做仓管，不跑外卖了" } && compose.onAllNodesWithText("个人资料 · 目前工作").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("个人资料 · 目前工作").assertIsDisplayed()
        capture("18-steward-profile-memory", dialog = true)
    }

    @Test fun nativePageAndNavigationStartTogetherAndFinishWithinTheSameShortTransition() {
        launch()
        compose.onNodeWithTag("magazine-title").assertTextEquals("今天，\n想记点什么？")
        compose.onNodeWithText("今日亮点").assertIsDisplayed()
        val startPill = compose.onNodeWithTag("tab-pill", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        compose.mainClock.autoAdvance = false
        fun advanceFrames(count: Int) { repeat(count) {
            compose.mainClock.advanceTimeByFrame()
            // Scaffold and NavDisplay subcompose during Android layout, outside the test clock.
            compose.waitForIdle()
        } }
        fun pixels(): Triple<Int, Int, IntArray> {
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            val values = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(values, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            return Triple(bitmap.width, bitmap.height, values)
        }
        try {
            compose.onNodeWithContentDescription("打开健康").performClick()
            advanceFrames(4)
            capture("rc20-navigation-start-64ms", settle = false)
            // The new page and the sliding pill both start at once; neither waits for the other.
            compose.onNodeWithText("留意变化，也照顾好自己").assertIsDisplayed()
            val moving = compose.onNodeWithTag("tab-pill", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue("The pill waited for the page", moving.left > startPill.left + .5f)
            advanceFrames(8)
            capture("rc20-navigation-transfer-192ms", settle = false)
            advanceFrames(63)
            capture("rc20-navigation-complete-1200ms", settle = false)
            compose.onNodeWithTag("nav-health").assertIsSelected()
            compose.onNodeWithTag("magazine-title").assertTextEquals("健康")
            val pill = compose.onNodeWithTag("tab-pill", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val slot = compose.onNodeWithTag("nav-health").fetchSemanticsNode().boundsInRoot
            assertEquals("The pill did not land on the chosen tab", slot.center.x, pill.center.x, 1.5f)
            val completed = pixels()
            advanceFrames(20)
            capture("rc20-navigation-settled-1520ms", settle = false)
            val settled = pixels()
            assertEquals(completed.first, settled.first); assertEquals(completed.second, settled.second)
            val channels = intArrayOf(0, 8, 16, 24)
            val changed = completed.third.indices.count { index -> channels.any { shift ->
                kotlin.math.abs(((completed.third[index] ushr shift) and 255) - ((settled.third[index] ushr shift) and 255)) > 2
            } }
            assertEquals("Page or navigation still visibly moving after 1.2 s", 0, changed)
        } finally { compose.mainClock.autoAdvance = true }
    }

    @Test fun nativeBalanceSettingAndLedgerWritesUpdateTheExactReadout() {
        launch()
        compose.onNodeWithContentDescription("打开记账").performClick()
        compose.onNodeWithContentDescription("记账更多选项").performClick()
        compose.onNodeWithText("设置当前余额").performClick()
        awaitUi { compose.onAllNodesWithText("当前余额（元）").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("当前余额（元）").performTextInput("100.10")
        compose.onNodeWithText("保存").performClick()
        awaitUi { ledger.balance.value?.cents == 10010L }
        compose.onNodeWithTag("ledger-balance").assertTextEquals("当前余额 ¥100.10")
        val date = compose.onNodeWithTag("date-title").fetchSemanticsNode().boundsInRoot
        val card = compose.onNodeWithTag("ledger-summary").fetchSemanticsNode().boundsInRoot
        val range = compose.onNodeWithTag("ledger-period-control").fetchSemanticsNode().boundsInRoot
        assertEquals(card.center.x, date.center.x, 1f); assertTrue(range.top >= card.bottom)
        runBlocking {
            val entry = LedgerEntry(newMeta("ui-test", id = "balance-ui-expense"), LedgerType.EXPENSE, 10, "伙食", "支出反馈", "2026-11-01", zoneId = "Asia/Shanghai")
            records.execute(MutationBatch("balance-ui-expense", "ui-test", listOf(Mutation.Put(entry, 0))))
        }
        awaitUi { ledger.balance.value?.cents == 10000L }
        compose.onNodeWithTag("ledger-balance").assertTextEquals("当前余额 ¥100.00")
        capture("rc21-green-balance-native")
        runBlocking {
            val entry = LedgerEntry(newMeta("ui-test", id = "balance-ui-income"), LedgerType.INCOME, 10000, "收入", "收入反馈", "2026-11-01", zoneId = "Asia/Shanghai")
            records.execute(MutationBatch("balance-ui-income", "ui-test", listOf(Mutation.Put(entry, 0))))
        }
        awaitUi { ledger.balance.value?.cents == 20000L }
        compose.onNodeWithTag("ledger-balance").assertTextEquals("当前余额 ¥200.00")
        compose.onNodeWithContentDescription("打开健康").performClick()
        compose.onNodeWithContentDescription("打开记账").performClick()
        compose.onNodeWithTag("ledger-balance").assertTextEquals("当前余额 ¥200.00")
    }

    @Test fun fiveNativeTabsOpenWithAnEmptyFirstInstall() {
        launch()
        compose.onNodeWithTag("magazine-title").assertTextEquals("今天，\n想记点什么？")
        compose.onNodeWithText("今日亮点").assertIsDisplayed()
        capture("01-ai-empty")
        compose.onNodeWithContentDescription("打开记账").performClick()
        compose.onNodeWithTag("ledger-expense-label").assertTextEquals("支出")
        capture("02-ledger-empty")
        openPlans()
        compose.onNodeWithText("过往计划").assertIsDisplayed()
        capture("03-plans-empty")
        compose.onNodeWithContentDescription("打开健康").performClick()
        compose.onNodeWithText("身高未填写").assertIsDisplayed()
        capture("04-health-empty")
        compose.onNodeWithContentDescription("打开我的").performClick()
        compose.onNodeWithText("AI 服务接入").assertIsDisplayed()
        capture("05-account")
        assertTrue(runBlocking { db.dao().allLedger().isEmpty() && db.dao().allMeasurements().isEmpty() && db.dao().allNotes().isEmpty() })
    }

    @Test fun nativeLedgerFormSavesExactCentsAndKeepsUnknownOccurrenceTimeEmpty() {
        launch()
        compose.onNodeWithContentDescription("打开记账").performClick()
        compose.onNodeWithContentDescription("记账更多选项").performClick(); compose.onNodeWithText("记一笔").performClick()
        compose.onNodeWithText("金额（元）").performTextInput("0.10")
        compose.onNodeWithText("备注").performTextInput("自动检查的记录")
        compose.onNodeWithText("保存").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { runBlocking { db.dao().allLedger().size == 1 } }
        val record = runBlocking { db.dao().allLedger().single() }
        assertEquals(10L, record.cents); assertNull(record.occurredTime)
        compose.onNodeWithText("¥ 0.10").assertIsDisplayed()
        capture("06-ledger-saved")
    }

    @Test fun aDayPlanCompletesByTextWithoutEndingTheWholeWeeklyGoal() {
        runBlocking {
            records.execute(MutationBatch("plan-seed", "ui-test", listOf(Mutation.Put(Plan(newMeta("ui-test", id = "week"), "跑七公里", PlanKind.WEEK, "2026-11-01", "2026-11-07"), 0))))
        }
        launch(); openPlans()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("跑七公里").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("跑七公里").performClick()
        compose.waitUntil(10_000) { runBlocking { db.dao().progress("week", "2026-11-01")?.done == true } }
        assertTrue(runBlocking { db.dao().planEvents("week").none { it.state == "achieved" } })
        capture("07-plan-completed-today")
    }

    @Test fun aNativeNoteSavesWhenCollapsedAndUnchangedReopenAddsNoHistory() {
        launch(); openPlans()
        compose.onNodeWithText("小字条").performClick()
        compose.onNodeWithContentDescription("小字条更多选项").performClick(); compose.onNodeWithText("添加小字条").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("字条正文").fetchSemanticsNodes().size == 1 }
        compose.onNodeWithContentDescription("字条正文").performTextInput("第一行\n第二行")
        compose.runOnIdle { assertEquals("第一行\n第二行", notes.editing.value!!.draft.body) }
        compose.onNodeWithContentDescription("收起字条").performClick()
        try { compose.waitUntil(10_000) {
            compose.onAllNodesWithContentDescription("收起字条").fetchSemanticsNodes().isEmpty() && runBlocking { db.dao().allNotes().size == 1 }
        } }
        catch (failure: Throwable) {
            val trees = runCatching { compose.onAllNodes(isRoot())[0].printToString() }.getOrDefault("Semantics tree unavailable")
            throw AssertionError("Note did not commit. editor=${notes.editing.value}; busy=${notes.busy.value}; closing=${notes.closing.value}\n$trees", failure)
        }
        val note = runBlocking { db.dao().allNotes().single() }
        assertEquals("第一行", note.title); assertEquals("第一行\n第二行", note.body)
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("收起字条").fetchSemanticsNodes().isEmpty() && notes.editing.value == null }
        capture("08-note-grid")
        compose.waitUntil(10_000) { compose.onAllNodesWithText("第一行").fetchSemanticsNodes().isNotEmpty() }
        // Exercise the post-dialog accessibility action; device touch dispatch is a separate acceptance check.
        compose.onNodeWithText("第一行").performSemanticsAction(SemanticsActions.OnClick) { assertTrue(it()) }
        try { awaitUi { compose.onAllNodesWithContentDescription("收起字条", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() && notes.editing.value != null } }
        catch (failure: Throwable) { throw AssertionError("Note reopen: editing=${notes.editing.value}; busy=${notes.busy.value}; closing=${notes.closing.value}\n${compose.onRoot().printToString()}", failure) }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithContentDescription("收起字条", useUnmergedTree = true).performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("收起字条").fetchSemanticsNodes().isEmpty() && notes.editing.value == null }
        assertEquals(1L, runBlocking { db.dao().allNotes().single().meta.version })
        assertEquals(1, runBlocking { db.dao().allHistory().count { it.targetType == "note" } })
    }

    @Test fun weightOnlyEntryDoesNotCreateAFakeBodyFatPoint() {
        launch(); compose.onNodeWithContentDescription("打开健康").performClick()
        compose.onNodeWithContentDescription("健康更多选项").performClick(); compose.onNodeWithText("记录测量").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("测量体重").fetchSemanticsNodes().size == 1 }
        compose.onNodeWithContentDescription("测量体重").performScrollTo().performTextInput("71.2")
        compose.onNodeWithText("保存").performClick()
        compose.waitUntil(10_000) { runBlocking { db.dao().allMeasurements().size == 1 } }
        val measurement = runBlocking { db.dao().allMeasurements().single() }
        assertEquals(71_200L, measurement.weightGrams); assertNull(measurement.fatBasisPoints)
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("测量体重").fetchSemanticsNodes().isEmpty() && health.editor.value == null }
        capture("09-health-weight-only")
        compose.onNodeWithContentDescription("查看体脂曲线").performClick()
        compose.onNodeWithText("还没有体脂测量点，记录后就能看到变化。").assertIsDisplayed()
    }

    @Test fun aChatReceiptShowsLaterManualChangesAndProtectsThemFromOldUndo() {
        runBlocking {
            val turn = conversations.create("记账，吃饭12元")
            val entry = LedgerEntry(newMeta(turn.epoch, "AI", "chat-meal", turn.createdAt), LedgerType.EXPENSE, 1200, "伙食", "吃饭", "2026-11-01", zoneId = turn.zoneId)
            records.execute(MutationBatch("auto:${turn.id}", turn.epoch, listOf(Mutation.Put(entry, 0)), "AI", turn.id, generation = turn.generation))
            conversations.persist(db.dao().turn(turn.id)!!.copy(state = "done"), "这笔记好了。")
        }
        launch()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("伙食 ¥12.00", substring = true).fetchSemanticsNodes().size == 1 }
        runBlocking {
            val current = db.dao().ledger("chat-meal")!!
            records.execute(MutationBatch("manual-correction", current.meta.epoch, listOf(Mutation.Put(current.copy(cents = 1500), current.meta.version))))
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("伙食 ¥15.00", substring = true).fetchSemanticsNodes().size == 1 }
        compose.onNodeWithText("后来有更新，显示的是当前记录").assertIsDisplayed()
        capture("10-chat-current-record")
        compose.onNodeWithText("撤销").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("这些记录后来发生过变化", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1500L, runBlocking { db.dao().ledger("chat-meal")!!.cents })
        assertEquals(2, runBlocking { db.dao().allHistory().size })
    }
    @Test fun aSeparateSmartModelCanBeSelectedVerifiedAndSaved() {
        launch(); compose.onNodeWithContentDescription("打开我的").performClick()
        compose.onNodeWithText("AI 服务接入").performClick()
        compose.onNodeWithContentDescription("服务地址 URL").performTextReplacement("https://provider.example/v1")
        compose.onNodeWithContentDescription("API 密钥 Key").performTextInput("test-only-key")
        compose.onNodeWithText("获取模型列表并测试连接").performScrollTo().performClick()
        awaitUi(15_000) { account.apiSetup.value.connected }
        compose.onNodeWithContentDescription("选择智能模型").performScrollTo().performClick()
        compose.onNodeWithContentDescription("智能模型 reasoning-model").performClick()
        awaitUi(15_000) { account.apiSetup.value.connected && account.apiSetup.value.message.orEmpty().contains("智能模型 reasoning-model") }
        compose.onNodeWithContentDescription("选择智能模型").performScrollTo()
        capture("53-smart-model-selection", dialog = true)
        compose.onNodeWithText("保存配置").performClick()
        awaitUi { runBlocking { shell.settingsStore.read().smartModel == "reasoning-model" } }
        awaitUi { compose.onAllNodesWithContentDescription("服务地址 URL").fetchSemanticsNodes().isEmpty() }
        assertEquals("test-model", runBlocking { shell.settingsStore.read().model })
    }
    @Test fun aZeroCommitFailureShowsOneErrorAndRetryInsteadOfContinueRemainingSteps() {
        val error = "操作参数自动修正未完成，请重新尝试"
        runBlocking {
            val turn = conversations.create("明天十点吃炸鸡，预算四十五块，只建计划")
            val intent = TaskIntent("execute", "明天的吃饭计划", turn.userMessageId, 1, turn.generation, "明天十点吃炸鸡，预算四十五块，只建计划",
                listOf(TaskPermission("plan", "add")), goals = listOf(TaskGoal("food", "plan", "add", "明天十点吃炸鸡")))
            conversations.persist(turn.copy(state = "error", error = error, taskJson = account.json.encodeToString(StewardTask(intent))), error)
        }
        launch()
        awaitUi { compose.onAllNodesWithText("主动重试").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText(error).assertCountEquals(1)
        compose.onNodeWithText("继续剩余步骤").assertDoesNotExist()
        assertTrue(runBlocking { db.dao().allHistory().isEmpty() })
        capture("55-zero-commit-retry")
    }

    @Test fun planCalendarRemainsBelowTabsAfterScrollingAndCountsExplainTodayVersusAll() {
        runBlocking {
            val values = (1..8).map { Plan(newMeta("ui-test", id = "today-$it"), "当天任务$it", PlanKind.DAILY, "2026-11-01") } +
                Plan(newMeta("ui-test", id = "future-plan"), "下月开始的安排", PlanKind.DAY, "2026-12-01", endDate = "2026-12-01")
            records.execute(MutationBatch("calendar-fixture", "ui-test", values.map { Mutation.Put(it, 0) }))
        }
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.4f)) {
                AfeiTheme { MainNavigation(shell = shell, ledger = ledger, plans = plans, notes = notes, health = health, chat = chat, account = account) }
            }
        }
        openPlans()
        awaitUi { plans.rows.value.size == 8 && compose.onAllNodesWithText("全部计划 · 9 项").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("当天安排 · 8 项").assertExists()
        val before = compose.onNodeWithText("2026年11月").fetchSemanticsNode().boundsInRoot
        val tabs = compose.onNodeWithText("小字条").fetchSemanticsNode().boundsInRoot
        assertTrue(before.top >= tabs.bottom)
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("当天任务8"))
        compose.onNodeWithText("2026年11月").assertIsDisplayed()
        assertEquals(before.top, compose.onNodeWithText("2026年11月").fetchSemanticsNode().boundsInRoot.top, 1f)
        capture("56-fixed-calendar-large-font")
    }

    @Test fun everyActualStepOfOneTaskIsVisibleInTheConversation() {
        val id = runBlocking {
            shell.settingsStore.update { it.copy(fullAccess = true) }
            val created = conversations.create("把两张备忘都记好")
            val task = StewardTask(TaskIntent("execute", "把两张备忘都记好", created.userMessageId, 1, created.generation, "把两张备忘都记好",
                listOf(TaskPermission("note", "add"), TaskPermission("note", "add"))))
            val turn = created.copy(taskJson = account.json.encodeToString(task)); conversations.persist(turn)
            val first = Note(newMeta(turn.epoch, id = "step-one"), "第一步备忘", "第一项已保存")
            val second = Note(newMeta(turn.epoch, id = "step-two"), "第二步备忘", "第二项已保存")
            records.execute(MutationBatch("first-real-step", turn.epoch, listOf(Mutation.Put(first, 0)), "AI", turn.id, generation = turn.generation))
            records.execute(MutationBatch("second-real-step", turn.epoch, listOf(Mutation.Put(second, 0)), "AI", turn.id, generation = turn.generation))
            conversations.persist(db.dao().turn(turn.id)!!.copy(state = "done"), "两张备忘都记好了。")
            turn.id
        }
        launch()
        awaitUi { chat.cards.value.taskBatches[id]?.size == 2 && compose.onAllNodesWithText("实际记录 · 第2步 · 1 项").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("实际记录 · 第1步 · 1 项").assertExists()
        compose.onNodeWithText("实际记录 · 第2步 · 1 项").assertExists()
        capture("54-task-step-receipts")
    }
    @Test fun apiSetupAutomaticallyTestsThenSavesAndTheStewardCanReply() {
        launch(); compose.onNodeWithContentDescription("打开我的").performClick()
        compose.onNodeWithText("AI 服务接入").performClick()
        compose.onNodeWithContentDescription("服务地址 URL").performTextReplacement("https://provider.example/v1")
        compose.onNodeWithContentDescription("API 密钥 Key").performTextInput("test-only-key")
        compose.onNodeWithText("保存配置").assertIsNotEnabled()
        compose.onNodeWithText("获取模型列表并测试连接").performScrollTo().performClick()
        awaitUi(15_000) { compose.onAllNodesWithText("连接成功", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("测试连接与工具").assertDoesNotExist()
        capture("11-api-connected", dialog = true)
        compose.onNodeWithText("保存配置").assertIsEnabled().performClick()
        awaitUi { compose.onAllNodesWithContentDescription("服务地址 URL").fetchSemanticsNodes().isEmpty() }
        assertEquals("test-only-key", apiKeys.values["https://provider.example/v1"])
        compose.onNodeWithContentDescription("打开AI 管家").performClick()
        compose.onNodeWithText("说点什么…").performTextInput("你好")
        awaitUi { chat.draft.value == "你好" }
        // The save Snackbar temporarily overlaps the composer. Verify the exposed button action and the real engine path.
        compose.onNodeWithContentDescription("发送消息").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick) { assertTrue(it()) }
        try {
            awaitUi(15_000) { runBlocking { db.dao().allMessages().any { it.role == "assistant" && it.text == "配置已生效，可以正常聊天。" } } }
            awaitUi { compose.onAllNodesWithText("配置已生效，可以正常聊天。").fetchSemanticsNodes().isNotEmpty() }
            capture("13-api-chat-reply")
        } catch (failure: Throwable) {
            capture("13-api-chat-failure")
            val messages = runBlocking { db.dao().allMessages() }
            val turn = runBlocking { messages.firstNotNullOfOrNull { it.turnId }?.let { db.dao().turn(it) } }
            val tree = runCatching { compose.onRoot().printToString() }.getOrDefault("Semantics unavailable")
            throw AssertionError("Chat after save did not reply: paths=$apiRequests; draft=${chat.draft.value}; busy=${chat.busy.value}; live=${engine.live.value}; turn=$turn; messages=$messages\n$tree", failure)
        }
    }
    @Test fun sendingWhileReadingOlderPagedMessagesShowsTheNewUserBubbleAboveTheComposer() {
        runBlocking {
            shell.settingsStore.update { it.copy(apiBase = "https://provider.example/v1", model = "test-model", externalAiAcknowledged = true) }
            apiKeys.values["https://provider.example/v1"] = "test-only-key"
            val sentAt = Instant.parse("2026-11-01T04:00:00Z").toEpochMilli()
            repeat(80) { index ->
                db.dao().put(Message(newMeta("ui-test", id = "history-$index", now = sentAt - (80 - index) * 60_000L).copy(version = 1),
                    if (index % 2 == 0) "user" else "assistant", "这是第${index}条旧消息。".repeat(5), null))
            }
        }
        launch()
        awaitUi { compose.onAllNodesWithText("这是第79条旧消息。".repeat(5)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("聊天记录").performScrollToIndex(35)
        compose.onNodeWithText("说点什么…").performTextInput("这句发送后应该直接看见")
        awaitUi { chat.draft.value == "这句发送后应该直接看见" }
        compose.onNodeWithContentDescription("发送消息").performClick()
        awaitUi(15_000) { chat.draft.value.isEmpty() && compose.onAllNodesWithText("这句发送后应该直接看见").fetchSemanticsNodes().isNotEmpty() && engine.live.value == null && compose.onAllNodesWithText("配置已生效，可以正常聊天。").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("这句发送后应该直接看见").assertIsDisplayed()
        compose.onNodeWithText("配置已生效，可以正常聊天。").assertIsDisplayed()
        val bubble = compose.onNodeWithText("这句发送后应该直接看见").fetchSemanticsNode().boundsInRoot
        val composer = compose.onNodeWithText("说点什么…").fetchSemanticsNode().boundsInRoot
        assertTrue("New user text must be above the input, without a manual swipe", bubble.bottom <= composer.top)
        capture("14-chat-send-from-history")
    }
    @Test fun aTallReceiptAndChangingViewportDoNotHideTheNewUserMessage() {
        runBlocking {
            shell.settingsStore.update { it.copy(apiBase = "https://provider.example/v1", model = "test-model", externalAiAcknowledged = true) }
            apiKeys.values["https://provider.example/v1"] = "test-only-key"
            val old = conversations.create("吃饭25元，喝水3元，跑外卖赚100元")
            val changes = listOf("吃饭" to 2500L, "喝水" to 300L, "跑外卖" to 10000L).map { (note, cents) ->
                Mutation.Put(LedgerEntry(newMeta(old.epoch, "AI", note, old.createdAt).copy(createdZone = old.zoneId),
                    if (note == "跑外卖") LedgerType.INCOME else LedgerType.EXPENSE, cents, "餐饮", note, old.localDate, zoneId = old.zoneId), 0)
            }
            records.execute(MutationBatch("auto:${old.id}", old.epoch, changes, "AI", old.id, generation = old.generation))
            conversations.persist(db.dao().turn(old.id)!!.copy(state = "done"), "这三笔记好了。")
            for (id in listOf(old.userMessageId, old.assistantMessageId)) {
                val message = db.dao().message(id)!!
                db.dao().put(message.copy(meta = message.meta.copy(createdAt = message.meta.createdAt - 60_000)))
            }
        }
        val height = mutableStateOf(650)
        compose.setContent { AfeiTheme { Box(Modifier.fillMaxWidth().height(height.value.dp)) { cn.afei.jiji.feature.chat.ChatScreen(chat, {}, {}) } } }
        awaitUi { compose.onAllNodesWithText("实际记录 · 3 项").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("说点什么…").performTextInput("今天就先歇会儿")
        awaitUi { chat.draft.value == "今天就先歇会儿" }
        compose.onNodeWithContentDescription("发送消息").performClick()
        awaitUi(15_000) { chat.draft.value.isEmpty() && compose.onAllNodesWithText("今天就先歇会儿").fetchSemanticsNodes().isNotEmpty() && engine.live.value == null && compose.onAllNodesWithText("配置已生效，可以正常聊天。").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { height.value = 420 }
        compose.waitForIdle(); compose.onNodeWithText("今天就先歇会儿").assertIsDisplayed()
        compose.runOnIdle { height.value = 650 }
        compose.waitForIdle(); compose.onNodeWithText("今天就先歇会儿").assertIsDisplayed()
        assertEquals(3, runBlocking { db.dao().allLedger().size })
        capture("15-chat-viewport-resize")
    }
    @Test fun apiAuthenticationFailureIsVisibleInsideTheSheetAndSaveStaysDisabled() {
        launch(); compose.onNodeWithContentDescription("打开我的").performClick()
        compose.onNodeWithText("AI 服务接入").performClick()
        compose.onNodeWithContentDescription("服务地址 URL").performTextReplacement("https://provider.example/v1")
        compose.onNodeWithContentDescription("API 密钥 Key").performTextInput("bad-key")
        compose.onNodeWithText("获取模型列表并测试连接").performScrollTo().performClick()
        awaitUi(15_000) { compose.onAllNodesWithText("401", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("保存配置").assertIsNotEnabled()
        assertFalse(account.apiSetup.value.message.orEmpty().contains("bad-key"))
        capture("12-api-failed", dialog = true)
    }
    @Test fun reportedAgeAndUnknownMeasurementTimeAreVisibleInHealth() {
        runBlocking {
            records.execute(MutationBatch("rc17-health", "ui-test", listOf(
                Mutation.Put(Profile(newMeta("ui-test", id = "profile", now = 1), 1700, null, reportedAge = 42, ageAsOf = "2026-11-01"), 0),
                Mutation.Put(Measurement(newMeta("ui-test", id = "date-only", now = 1), "2026-10-31T00:00", "Asia/Shanghai", 80000, timeKnown = false), 0))))
        }
        launch(); compose.onNodeWithContentDescription("打开健康").performClick()
        awaitUi { health.profile.value?.reportedAge == 42 && health.series.value.records.size == 1 }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(3)
        compose.onNodeWithText("身高 170 cm").assertIsDisplayed()
        compose.onNodeWithText("42 岁（2026-11-01 提供）").assertIsDisplayed()
        capture("57-health-reported-age")
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
        compose.onNodeWithTag("chart-time").assertTextEquals("2026-10-31（时分未提供）").assertIsDisplayed()
        capture("58-health-date-only")
    }

    @Test fun splitQuotaShowsCategoryOverspendingAndBothLimitsRemainEditable() {
        runBlocking {
            records.execute(MutationBatch("split-quota-ui", "ui-test", listOf(
                Mutation.Put(Quota(newMeta("ui-test", id = "quota"), "day", 2500, "[\"餐饮\",\"水\"]", false, "{\"餐饮\":2000,\"水\":500}"), 0),
                Mutation.Put(LedgerEntry(newMeta("ui-test", id = "food-quota-ui"), LedgerType.EXPENSE, 2300, "伙食", "餐费", "2026-11-01", zoneId = "Asia/Shanghai"), 0),
                Mutation.Put(LedgerEntry(newMeta("ui-test", id = "water-quota-ui"), LedgerType.EXPENSE, 100, "水", "买水", "2026-11-01", zoneId = "Asia/Shanghai"), 0))))
        }
        launch(); compose.onNodeWithContentDescription("打开记账").performClick()
        awaitUi { compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "分类超额，已使用96%")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("分类超额 · 96%").assertIsDisplayed()
        compose.onNodeWithText("已花 ¥24.00").assertIsDisplayed()
        compose.onNodeWithText("每日配额只统计", substring = true).assertDoesNotExist()
        capture("rc20-ledger-quota-compact")
        compose.onNodeWithContentDescription("记账更多选项").performClick(); compose.onNodeWithText("配额").performClick()
        compose.onNodeWithText("伙食：已花 ¥23.00 / 限额 ¥20.00").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("饮水：已花 ¥1.00 / 限额 ¥5.00").performScrollTo().assertIsDisplayed()
        capture("59-quota-category-limits", dialog = true)
        compose.onNodeWithText("总限额（元）").performScrollTo().performTextReplacement("27")
        compose.onNodeWithText("伙食限额（元，可留空）").performScrollTo().performTextReplacement("24")
        compose.onNodeWithText("保存").performClick()
        awaitUi { runBlocking { db.dao().quota()?.limitCents == 2700L && QuotaRules.limits(db.dao().quota()!!)["伙食"] == 2400L } && ledger.editor.value == null }
        assertEquals(500L, runBlocking { QuotaRules.limits(db.dao().quota()!!)["饮水"] })
    }

    @Test fun quotaReceiptsCollapseIntoOneStableResultAndHistoryKeepsTheRealEarlierValues() {
        val id = runBlocking {
            shell.settingsStore.update { it.copy(fullAccess = true) }
            val created = conversations.create("设置餐饮20、水5，合计25元限额")
            val task = StewardTask(TaskIntent("execute", "配额设置", created.userMessageId, 1, created.generation, "设置餐饮20、水5，合计25元限额",
                listOf(TaskPermission("quota", "add"), TaskPermission("quota", "update"), TaskPermission("quota", "update"))))
            val turn = created.copy(taskJson = account.json.encodeToString(task)); conversations.persist(turn)
            val first = Quota(newMeta(turn.epoch, id = "quota"), "day", 2000, "[\"伙食\"]", false)
            records.execute(MutationBatch("quota-ui-first", turn.epoch, listOf(Mutation.Put(first, 0)), "AI", turn.id, generation = turn.generation))
            val second = db.dao().quota()!!.copy(categoriesJson = "[\"伙食\",\"饮水\"]")
            records.execute(MutationBatch("quota-ui-second", turn.epoch, listOf(Mutation.Put(second, 1)), "AI", turn.id, generation = turn.generation))
            val third = db.dao().quota()!!.copy(limitCents = 2500, categoryLimitsJson = "{\"伙食\":2000,\"饮水\":500}")
            records.execute(MutationBatch("quota-ui-third", turn.epoch, listOf(Mutation.Put(third, 2)), "AI", turn.id, generation = turn.generation))
            conversations.persist(db.dao().turn(turn.id)!!.copy(state = "done"), "配额已设好，合计25元。")
            val later = db.dao().quota()!!.copy(limitCents = 3000)
            records.execute(MutationBatch("quota-ui-later", turn.epoch, listOf(Mutation.Put(later, 3))))
            turn.id
        }
        launch()
        awaitUi { chat.cards.value.taskBatches[id]?.size == 3 && compose.onAllNodesWithText("本次配额设置").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("本次配额设置").assertCountEquals(1)
        compose.onNodeWithText("每日总配额 ¥25.00", substring = true).assertIsDisplayed()
        compose.onNodeWithText("每日总配额 ¥30.00", substring = true).assertDoesNotExist()
        compose.onNodeWithText("实际记录 · 第2步 · 1 项").assertDoesNotExist()
        compose.onNodeWithText("[\"伙食\"", substring = true).assertDoesNotExist()
        capture("60-quota-stable-receipt")
        compose.onNodeWithText("查看修改经过").performScrollTo().performClick()
        compose.onNodeWithText("配额修改经过").assertIsDisplayed()
        compose.onAllNodesWithText("每日总配额 ¥20.00", substring = true).onFirst().assertIsDisplayed()
        capture("61-quota-historical-values", dialog = true)
    }
}
