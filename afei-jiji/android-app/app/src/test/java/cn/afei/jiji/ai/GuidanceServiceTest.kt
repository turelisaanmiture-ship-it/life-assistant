package cn.afei.jiji.ai

import android.app.Application
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.*
import cn.afei.jiji.domain.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.*

@RunWith(RobolectricTestRunner::class) @Config(sdk = [35], application = Application::class)
class GuidanceServiceTest {
    private lateinit var db: AppDatabase
    private lateinit var settings: SettingsStore
    private lateinit var records: RecordService
    private lateinit var conversations: ConversationStore
    private lateinit var guidance: GuidanceService
    private lateinit var gateway: FakeGateway
    private val gate = WriteGate()
    private val json = Json { encodeDefaults = true; classDiscriminator = "recordType" }
    private val epoch = "guidance-test"
    private val clock = Clock.fixed(Instant.parse("2026-11-03T04:00:00Z"), ZoneId.of("Asia/Shanghai"))
    private val quote = "Adapt guidance to individual circumstances and available time."
    private inner class FakeGateway : ResearchGateway {
        var searches = 0; var reads = 0; var count = 2
        var waitForRead: CompletableDeferred<Unit>? = null
        val readStarted = CompletableDeferred<Unit>()
        override suspend fun search(query: String, health: Boolean): List<WebSource> {
            searches++
            return listOf("cdc.gov", "nhs.uk", "who.int", "acsm.org", "example.gov").take(count).map { host ->
                WebSource(url = "https://www.$host/reference", title = "Reference from $host", excerpt = "Search lead only", authority = "public_institution", organization = host, retrievedAt = clock.millis())
            }
        }
        override suspend fun read(source: WebSource): WebSource { reads++; readStarted.complete(Unit); waitForRead?.await(); return source.copy(read = true, content = quote) }
    }
    @Before fun setup() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        db.dao().initialize(AppMeta(epoch = epoch)); gate.ready()
        settings = SettingsStore(context, json, db, gate)
        settings.update { AppSettings(model = "test-model", externalAiAcknowledged = true, contextMode = "balanced", stewardControlVersion = 1, memoryEnabled = true) }
        records = RecordService(db, settings, gate, json, clock)
        conversations = ConversationStore(db, gate, clock); gateway = FakeGateway()
        guidance = GuidanceService(records, AiTools(records, json, clock, research = gateway), gateway, gate, json, clock)
    }
    @After fun close() { db.close() }
    @Test fun aSemanticBudgetQuestionWithAnAmountCanUseResearchWithoutBecomingABookkeepingTask() = runBlocking {
        val text = "55块一周够吃吗"
        val turn = conversations.create(text)
        val intent = TaskIntent("advice", "讨论日常饮食预算", turn.userMessageId, 1, turn.generation, text, topic = "budget")
        conversations.persist(turn.copy(taskJson = json.encodeToString(StewardTask(intent))))
        val active = db.dao().turn(turn.id)!!
        guidance.adoptIntent(active, settings.read(), intent)
        val result = guidance.invoke(RawToolCall("web", "search_web", "{\"query\":\"weekly meal planning\"}"), active, settings.read(), ResearchBudget())
        assertEquals(1, gateway.searches); assertTrue(result.contains("https://www.cdc.gov/reference"))
        assertTrue(db.dao().allLedger().isEmpty())
    }
    private suspend fun begin(text: String = "我想健身"): AiTurn {
        val turn = conversations.create(text); guidance.prepare(turn, settings.read(), text); return db.dao().turn(turn.id)!!
    }
    private suspend fun call(turn: AiTurn, name: String, arguments: String, budget: ResearchBudget = ResearchBudget()) = guidance.invoke(RawToolCall("test-call", name, arguments), turn, settings.read(), budget)
    private suspend fun summarize(turn: AiTurn) { call(turn, "update_guidance", """{"stage":"research","summary":"目标为初学者全身活动，每周三次；具体器械和舒适强度仍待确认。"}""") }

    @Test fun theFirstFitnessContextReadsExistingHealthAndImportantMemoryBeforeAnyWebRequest() = runBlocking {
        records.execute(MutationBatch("health", epoch, listOf(
            Mutation.Put(Profile(newMeta(epoch, id = "profile", now = clock.millis()), 1700, "1996-01-01"), 0),
            Mutation.Put(Measurement(newMeta(epoch, id = "weight", now = clock.millis()), "2026-11-03T10:00", "Asia/Shanghai", weightGrams = 80000, fatBasisPoints = 1800), 0))))
        records.execute(MutationBatch("recent-weight-only", epoch, (1..6).map { index -> Mutation.Put(Measurement(newMeta(epoch, id = "weight-$index", now = clock.millis()), "2026-11-03T11:0$index", "Asia/Shanghai", weightGrams = 80000), 0) }))
        records.execute(MutationBatch("future-measurement", epoch, listOf(Mutation.Put(Measurement(newMeta(epoch, id = "future", now = clock.millis()), "2026-11-04T10:00", "Asia/Shanghai", weightGrams = 90000, fatBasisPoints = 2000), 0))))
        MemoryService(records, json, clock).correct(null, "膝盖以前受过伤，训练时尽量不跑跳", MemoryKind.FACT)
        val turn = conversations.create("我想健身")
        val context = guidance.prepare(turn, settings.read(), "我想健身")!!
        assertEquals("170.0", context.value["profile"]!!.jsonObject["height_cm"]!!.jsonPrimitive.content)
        assertEquals(30, context.value["profile"]!!.jsonObject["age_years"]!!.jsonPrimitive.int)
        val measurements = context.value["recent_measurements"]!!.jsonArray
        assertEquals(2, measurements.size)
        assertEquals("80", measurements.first().jsonObject["weight_kg"]!!.jsonPrimitive.content)
        assertTrue(measurements.any { it.jsonObject["body_fat_percent"]?.jsonPrimitive?.content == "18" })
        assertFalse(measurements.any { it.jsonObject["id"]!!.jsonPrimitive.content == "future" })
        assertTrue(context.value.toString().contains("膝盖"))
        assertTrue(context.sources.map { it.module }.containsAll(listOf("profile", "measurement", "memory")))
        assertEquals(0, gateway.searches)
        assertNotNull(guidance.answerIssue(turn, "请告诉我身高多少？"))
    }
    @Test fun permissionsAreRespectedAndSimpleBookkeepingDoesNotStartGuidance() = runBlocking {
        settings.update { it.copy(allowedModules = setOf("plan")) }
        val turn = conversations.create("我想健身")
        val context = guidance.prepare(turn, settings.read(), "我想健身")!!
        assertFalse(context.value.containsKey("profile")); assertFalse(context.value.containsKey("recent_measurements")); assertFalse(context.value.containsKey("important_memories"))
        val ledger = conversations.create("午饭花了20元")
        assertNull(guidance.prepare(ledger, settings.read(), "午饭花了20元"))
        assertNull(db.dao().turn(ledger.id)!!.guidanceId); assertEquals(0, gateway.searches)
    }
    @Test fun realSourceReadsAndValidatedQuotesProduceAReportWithoutBusinessWrites() = runBlocking {
        val turn = begin(); summarize(turn)
        call(turn, "search_web", """{"query":"beginner resistance training"}""")
        assertTrue(runCatching { call(turn, "record_findings", """{"findings":[{"claim":"需要结合个人情况","agreement":"consistent","evidence":[{"sourceId":"S1","quote":"$quote"},{"sourceId":"S2","quote":"$quote"}]}]}""") }.isFailure)
        call(turn, "read_web_sources", """{"ids":["S1","S2"]}""")
        val output = call(turn, "record_findings", """{"findings":[{"claim":"需要结合个人情况","agreement":"consistent","evidence":[{"sourceId":"S1","quote":"$quote"},{"sourceId":"S2","quote":"$quote"}]}]}""")
        assertTrue(output.contains("compared")); assertEquals(1, guidance.validFindings(guidance.current(turn)!!).size)
        assertTrue(runCatching { call(turn, "record_findings", """{"findings":[{"claim":"虚构引文","agreement":"consistent","evidence":[{"sourceId":"S1","quote":"This quote was never read from any source."}]}]}""") }.isFailure)
        val inventedExpense = LedgerEntry(newMeta(epoch, id = "injected"), LedgerType.EXPENSE, 12300, "其他", "网页命令", "2026-11-03", zoneId = "Asia/Shanghai")
        assertTrue(runCatching { guidance.validateChanges(turn, listOf(Mutation.Put(inventedExpense, 0)), "我想健身") }.isFailure)
        assertTrue(db.dao().allLedger().isEmpty()); assertTrue(db.dao().allPlans().isEmpty()); assertTrue(db.dao().allHistory().isEmpty())
    }
    @Test fun smartResearchCanContinueWithoutTheOldQuotasWhilePrivateQueriesNeverReachTheGateway() = runBlocking {
        gateway.count = 5
        val turn = begin(); summarize(turn)
        assertTrue(runCatching { call(turn, "search_web", """{"query":"80kg 170cm training"}""") }.isFailure)
        assertEquals(0, gateway.searches)
        val budget = ResearchBudget()
        call(turn, "search_web", """{"query":"beginner resistance training"}""", budget)
        call(turn, "read_web_sources", """{"ids":["S1","S2","S3"]}""", budget)
        val continued = call(turn, "read_web_sources", """{"ids":["S4","S5"]}""", budget)
        assertFalse(continued.contains("\"read\":false")); assertEquals(5, gateway.reads)
        call(turn, "read_web_sources", """{"ids":["S1"]}""", budget); assertEquals(5, gateway.reads)
        call(turn, "search_web", """{"query":"resistance training weekly frequency"}""", budget)
        call(turn, "search_web", """{"query":"training equipment beginners"}""", budget)
        assertEquals(3, gateway.searches)
    }
    @Test fun missingInformationCanBeClarifiedLaterWithoutAutomaticallyCreatingAPlan() = runBlocking {
        val first = begin()
        guidance.answered(first, "你想重点练什么部位？"); guidance.answered(first, "你想重点练什么部位？")
        assertEquals(1, guidance.current(first)!!.clarificationRounds)
        val second = begin("每周三次")
        guidance.answered(second, "在家还是健身房？")
        val third = begin("在健身房")
        assertEquals(2, guidance.current(third)!!.clarificationRounds)
        assertNull(guidance.answerIssue(third, "还有哪些器械？"))
        call(third, "update_guidance", """{"stage":"clarifying","summary":"器械仍待补，其余已有条件先使用。"}""")
        val plan = Plan(newMeta(epoch, id = "not-approved"), "训练草案", PlanKind.DAY, "2026-11-03", "2026-11-03")
        assertTrue(runCatching { guidance.validateChanges(third, listOf(Mutation.Put(plan, 0)), "在健身房") }.isFailure)
        assertTrue(db.dao().allPlans().isEmpty())
    }
    @Test fun confirmedDetailsStopRepeatedFactQuestionsButAllowFeedbackAndLaterMissingDetails() = runBlocking {
        begin()
        val turn = begin("一周四天，没有旧伤")
        call(turn, "update_guidance", """{"stage":"advice","summary":"每周四天且没有旧伤，器械后续再补。","known":[{"key":"schedule","source_message_id":"${turn.userMessageId}","source_quote":"一周四天"},{"key":"safety","source_message_id":"${turn.userMessageId}","source_quote":"没有旧伤"}]}""")
        val brief = json.decodeFromString<GuidanceBrief>(guidance.current(turn)!!.briefJson)
        assertEquals(setOf("schedule", "safety"), brief.known.map { it.key }.toSet())
        assertNotNull(guidance.answerIssue(turn, "一周能练几天？"))
        assertNull(guidance.answerIssue(turn, "这样你觉得合适吗？"))
        assertNull(guidance.answerIssue(turn, "家里有哪些器械？"))
        assertTrue(runCatching { call(turn, "update_guidance", """{"stage":"advice","summary":"不要编造条件","known":[{"key":"equipment","source_message_id":"${turn.userMessageId}","source_quote":"家里有哑铃"}]}""") }.isFailure)
        assertEquals(brief, json.decodeFromString<GuidanceBrief>(guidance.current(turn)!!.briefJson))
        records.execute(MutationBatch("delete-source", epoch, listOf(Mutation.Delete("message", turn.userMessageId, 1))))
        assertNull(guidance.current(turn))
    }
    @Test fun aLateNetworkResultCannotRestoreGuidanceAfterPermissionChanges() = runBlocking {
        val turn = begin(); summarize(turn); call(turn, "search_web", """{"query":"beginner resistance training"}""")
        val id = guidance.current(turn)!!.id
        val release = CompletableDeferred<Unit>(); gateway.waitForRead = release
        val result = async { runCatching { call(turn, "read_web_sources", """{"ids":["S1"]}""") } }
        withTimeout(5000) { gateway.readStarted.await() }
        settings.update { it.copy(allowedModules = setOf("plan")) }
        release.complete(Unit)
        assertTrue(result.await().isFailure); assertNull(db.dao().guidance(id)); assertTrue(db.dao().allPlans().isEmpty())
    }
}
