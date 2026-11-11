package cn.afei.jiji.ai

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.*
import cn.afei.jiji.domain.*
import cn.afei.jiji.platform.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.*

@RunWith(RobolectricTestRunner::class) @Config(sdk = [35], application = Application::class)
class BusinessCapabilitiesTest {
    private lateinit var db: AppDatabase
    private lateinit var settings: SettingsStore
    private lateinit var records: RecordService
    private lateinit var store: ConversationStore
    private lateinit var tools: AiTools
    private lateinit var planner: TaskPlanner
    private val gate = WriteGate()
    private val json = Json { encodeDefaults = true; classDiscriminator = "recordType" }
    private val clock = Clock.fixed(Instant.parse("2026-11-11T01:45:00Z"), ZoneId.of("Asia/Shanghai"))
    private val day = LocalDate.now(clock)
    private fun obj(raw: String) = json.parseToJsonElement(raw).jsonObject
    private fun meta(id: String) = newMeta("capabilities", id = id, now = clock.millis()).copy(version = 1)
    @Before fun setup() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        db.dao().initialize(AppMeta(epoch = "capabilities")); gate.ready()
        settings = SettingsStore(context, json, db, gate); settings.update { AppSettings(fullAccess = true, contextMode = "balanced") }
        records = RecordService(db, settings, gate, json, clock); store = ConversationStore(db, gate, clock, json)
        tools = AiTools(records, json, clock, reminderInspection = ReminderInspection { ReminderEnvironment(false, false, emptySet()) })
        planner = TaskPlanner(records, tools, json, clock)
    }
    @After fun close() { db.close() }
    private suspend fun query(raw: String) = obj(tools.query(obj(raw), settings.read(), day))
    private suspend fun read(name: String, raw: String) = obj(tools.support.invoke(name, obj(raw), settings.read()))
    private fun measurement(id: String, weight: Long, date: String = "2026-11-10T23:37") = Measurement(meta(id), date, clock.zone.id, weight)
    private suspend fun task(text: String, goals: List<TaskGoal>): AiTurn {
        val turn = store.create(text)
        val intent = TaskIntent("execute", text, turn.userMessageId, 1, turn.generation, text, goals.map { TaskPermission(it.module, it.op) }.distinct(), goals = goals)
        store.persist(turn.copy(taskJson = json.encodeToString(StewardTask(planner.resolve(intent)))))
        return db.dao().turn(turn.id)!!
    }
    private suspend fun commit(turn: AiTurn, change: Mutation, batch: String): AiTurn {
        val bound = planner.bind(turn, emptyList(), listOf(change)); store.persist(turn.copy(taskJson = json.encodeToString(bound)))
        records.execute(MutationBatch(batch, turn.epoch, listOf(change), "AI", turn.id, generation = turn.generation))
        return db.dao().turn(turn.id)!!
    }

    @Test fun allFortyFiveSameDayLedgerRecordsCanBeReadWithoutGapsAndChangingDataInvalidatesThePage() = runBlocking {
        repeat(45) { i -> db.dao().put(LedgerEntry(meta("entry-%02d".format(i)), LedgerType.EXPENSE, 100, "伙食", "早餐", day.toString(), zoneId = clock.zone.id)) }
        val ids = mutableSetOf<String>(); var offset = 0
        do {
            val page = query("""{"module":"ledger","limit":20,"offset":$offset}""")
            assertEquals(45L, page["matched_count"]!!.jsonPrimitive.long)
            ids += page["data"]!!.jsonObject["records"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }
            offset = page["next_offset"]?.jsonPrimitive?.intOrNull ?: -1
        } while (offset >= 0)
        assertEquals(45, ids.size)
        val serial = query("""{"module":"ledger"}""")["read_serial"]!!.jsonPrimitive.long
        records.execute(MutationBatch("new-entry", "capabilities", listOf(Mutation.Put(LedgerEntry(meta("added").copy(version = 0), LedgerType.INCOME, 100, "其他", "收入", day.toString(), zoneId = clock.zone.id), 0))))
        try { query("""{"module":"ledger","offset":20,"read_serial":$serial}"""); fail("stale page") } catch (expected: IllegalArgumentException) { assertTrue(expected.message!!.contains("翻页")) }
    }
    @Test fun measurementsNotesAndTrashHaveRealContinuationPages() = runBlocking {
        repeat(25) { i ->
            db.dao().put(measurement("m$i", 80000)); db.dao().put(Note(meta("n$i"), "字条$i", "保留全文$i"))
            db.dao().put(Note(meta("trash$i").copy(deletedAt = clock.millis()), "已删$i", "原文"))
        }
        for (module in listOf("measurement", "note")) {
            val page = query("""{"module":"$module","limit":20,"offset":20}""")
            assertEquals(25L, page["matched_count"]!!.jsonPrimitive.long); assertEquals(5, page["data"]!!.jsonArray.size); assertFalse(page["has_more"]!!.jsonPrimitive.boolean)
        }
        val trash = obj(tools.trash(obj("""{"module":"note","limit":20,"offset":20}"""), settings.read()))
        assertEquals(25L, trash["matched_count"]!!.jsonPrimitive.long); assertEquals(5, trash["records"]!!.jsonArray.size)
    }
    @Test fun aConditionalLedgerBatchFreezesEveryMatchingIdAndHonorsExclusions() = runBlocking {
        repeat(25) { i -> db.dao().put(LedgerEntry(meta("match$i"), LedgerType.EXPENSE, 100, "饮水", "测试饮水", "2026-11-10", zoneId = clock.zone.id)) }
        db.dao().put(LedgerEntry(meta("keep"), LedgerType.EXPENSE, 100, "伙食", "测试伙食", "2026-11-10", zoneId = clock.zone.id))
        val turn = task("把昨天饮水记录全删，保留match0", listOf(TaskGoal("water", "ledger", "delete", "昨天饮水记录全删", allMatching = true, excludeIds = listOf("match0"), filter = obj("""{"from":"2026-11-10","until":"2026-11-10","category":"饮水"}"""))))
        val goal = StewardTask.read(json, turn).intent!!.goals.single()
        assertTrue(goal.resolved); assertEquals(24, goal.targetIds.size); assertFalse("keep" in goal.targetIds); assertFalse("match0" in goal.targetIds)
        assertEquals(goal.targetIds.toSet(), goal.targetVersions.keys)
    }
    @Test fun anActualMeasurementReceiptIsCompleteAcrossNumericSpellings() = runBlocking {
        for ((index, expected) in listOf(JsonPrimitive(80), JsonPrimitive("80"), JsonPrimitive("80.0")).withIndex()) {
            var turn = task("记录今天80公斤", listOf(TaskGoal("weight", "measurement", "add", "80公斤", expected = buildJsonObject { put("weight", expected) })))
            turn = commit(turn, Mutation.Put(measurement("weight-$index", 80000).copy(meta = meta("weight-$index").copy(version = 0)), 0), "weight-$index")
            assertTrue(planner.verify(turn).checks.single().satisfied)
        }
    }
    @Test fun realMismatchIsReportedAsSavedButDifferentRatherThanNoWrite() = runBlocking {
        var turn = task("记录80公斤", listOf(TaskGoal("weight", "measurement", "add", "80公斤", expected = obj("""{"weight":"80"}"""))))
        turn = commit(turn, Mutation.Put(measurement("mismatch", 85000).copy(meta = meta("mismatch").copy(version = 0)), 0), "mismatch")
        val verified = planner.verify(turn); assertEquals("value_mismatch", verified.checks.single().status)
        assertEquals(listOf("weight"), verified.checks.single().mismatchedFields); assertTrue(planner.factReply(verified).contains("保存"))
    }
    @Test fun historicalSnapshotsRetainBothWeightsAndReadOnlyQueriesDoNotChangeTheDatabase() = runBlocking {
        val before = measurement("history", 85000)
        db.dao().put(before)
        records.execute(MutationBatch("correction", "capabilities", listOf(Mutation.Put(before.copy(weightGrams = 80000), 1))))
        val serial = db.dao().state().writeSerial
        val page = read("query_changes", """{"module":"measurement","target_id":"history"}""")
        val event = page["records"]!!.jsonArray.single().jsonObject
        assertEquals(85000L, event["before"]!!.jsonObject["snapshot"]!!.jsonObject["record"]!!.jsonObject["weightGrams"]!!.jsonPrimitive.long)
        assertEquals(80000L, event["after"]!!.jsonObject["snapshot"]!!.jsonObject["record"]!!.jsonObject["weightGrams"]!!.jsonPrimitive.long)
        assertEquals(serial, db.dao().state().writeSerial)
    }
    @Test fun healthStatisticsUseAllValidSamplesAndMoneyStatisticsKeepRefundsSeparate() = runBlocking {
        db.dao().put(measurement("a", 80000)); db.dao().put(measurement("b", 80000)); db.dao().put(measurement("c", 83000, "2026-11-11T08:00"))
        db.dao().put(Measurement(meta("fat-only"), "2026-11-11T08:30", clock.zone.id, fatBasisPoints = 2000))
        val stats = read("query_statistics", """{"module":"measurement","from":"2026-11-01","until":"2026-11-11"}""")
        assertEquals(3L, stats["sample_count"]!!.jsonPrimitive.long)
        assertEquals("81.000", stats["records"]!!.jsonArray.single().jsonObject["average"]!!.jsonPrimitive.content)
        assertEquals("3.000", stats["change"]!!.jsonPrimitive.content)
        db.dao().put(LedgerEntry(meta("expense"), LedgerType.EXPENSE, 4500, "伙食", "炸鸡", day.toString(), zoneId = clock.zone.id))
        db.dao().put(LedgerEntry(meta("refund"), LedgerType.REFUND, 1000, "伙食", "退款", day.toString(), zoneId = clock.zone.id))
        val money = read("query_statistics", """{"module":"ledger","from":"2026-11-01","until":"2026-11-11"}""")["records"]!!.jsonArray.single().jsonObject
        assertEquals("45.00", money["expense"]!!.jsonPrimitive.content); assertEquals("10.00", money["refunds"]!!.jsonPrimitive.content)
    }
    @Test fun futureTimedPlansDoNotLowerTodaysCompletionRate() = runBlocking {
        db.dao().put(Plan(meta("past"), "昨天训练", PlanKind.DAY, "2026-11-10", "2026-11-10", "19:30"))
        db.dao().put(PlanProgress("past", "2026-11-10", true, clock.millis(), 1, 1))
        db.dao().put(Plan(meta("later"), "今晚训练", PlanKind.DAY, day.toString(), day.toString(), "19:30"))
        val result = read("query_statistics", """{"module":"plan","from":"2026-11-10","until":"2026-11-11"}""")["records"]!!.jsonArray.single().jsonObject
        assertEquals(1L, result["scheduled_occurrences"]!!.jsonPrimitive.long); assertEquals("100.00", result["completion_rate_percent"]!!.jsonPrimitive.content)
    }
    @Test fun reminderInspectionIsReadOnlyAndCannotBypassModulePermissions() = runBlocking {
        val before = settings.read()
        val result = read("query_reminders", "{}")
        assertFalse(result["system_notifications_allowed"]!!.jsonPrimitive.boolean); assertEquals(before, settings.read())
        val restricted = before.copy(fullAccess = false, allowedModules = setOf("ledger"), memoryEnabled = false)
        try { tools.support.invoke("query_reminders", obj("{}"), restricted); fail("permission") } catch (_: IllegalArgumentException) { }
        try { tools.support.invoke("query_changes", obj("""{"module":"profile"}"""), restricted); fail("permission") } catch (_: IllegalArgumentException) { }
    }
    @Test fun recheckingAnOldFalseFailureRepairsOnlyTheTaskState() = runBlocking {
        var old = task("记录80公斤", listOf(TaskGoal("weight", "measurement", "add", "80公斤", expected = obj("""{"weight":80}"""))))
        old = commit(old, Mutation.Put(measurement("saved", 80000).copy(meta = meta("saved").copy(version = 0)), 0), "saved")
        store.persist(old.copy(state = "error", error = "还有1项未完成"))
        val current = store.create("核对刚才那条")
        val serial = db.dao().state().writeSerial
        val result = obj(TaskRecovery(records, tools, gate, json, clock).inspect(buildJsonObject { put("task_id", old.id); put("recheck", true) }, current, settings.read()))
        assertTrue(result["program_verified_complete"]!!.jsonPrimitive.boolean); assertEquals("done", db.dao().turn(old.id)!!.state)
        assertEquals(serial, db.dao().state().writeSerial); assertEquals(1, db.dao().allMeasurements().size)
    }
    @Test fun theManualLoadsRelevantChaptersAndDoesNotExposeUserControlTools() = runBlocking {
        val prefs = settings.read()
        assertEquals(emptyList<String>(), StewardManual.selected("今天聊聊天", prefs))
        assertEquals(listOf("health"), StewardManual.selected("我42岁", prefs))
        val selected = ContextBudget.estimate(StewardManual.context("我42岁", prefs))
        val whole = listOf("general", "health", "ledger", "plan", "note", "memory", "history").filter { StewardManual.permitted(it, prefs) }.sumOf { ContextBudget.estimate(StewardManual.read(it, prefs)) }
        assertTrue(selected < whole / 2)
        val names = tools.schemasFor(prefs).map { it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content }
        assertTrue(names.containsAll(BusinessTools.readNames)); assertFalse(names.any { Regex("delete_message|clear_conversation|set_api|set_permission|restore_backup").containsMatchIn(it) })
    }
    @Test fun continuingAMixedTaskWritesOnlyTheMissingNoteAndKeepsTheMeasurementOnce() = runBlocking {
        val text = "记录80公斤，另写张买菜字条"
        var old = task(text, listOf(TaskGoal("weight", "measurement", "add", "80公斤", expected = obj("""{"weight":80}""")), TaskGoal("note", "note", "add", "买菜字条", expected = obj("""{"body":"买菜"}"""))))
        val review = buildJsonObject { put("source_quote", text); put("goals", buildJsonArray { for (id in listOf("weight", "note")) add(buildJsonObject { put("goal_id", id); put("count", 1) }) }) }
        store.persist(old.copy(taskJson = json.encodeToString(planner.review(review, old)))); old = db.dao().turn(old.id)!!
        old = commit(old, Mutation.Put(measurement("mixed-weight", 80000).copy(meta = meta("mixed-weight").copy(version = 0)), 0), "mixed-weight")
        store.persist(old.copy(state = "error", error = "字条未完成"))
        var current = task("继续刚才剩下的字条", listOf(TaskGoal("remaining", "note", "add", "继续刚才剩下的字条")))
        val (continued, result) = TaskRecovery(records, tools, gate, json, clock).continued(buildJsonObject { put("task_id", old.id); put("source_quote", "继续刚才剩下的字条") }, current, settings.read())
        assertEquals(1, obj(result)["pending_goals"]!!.jsonPrimitive.int); assertEquals(listOf("note"), continued.intent!!.goals.map { it.module })
        store.persist(current.copy(taskJson = json.encodeToString(continued))); current = db.dao().turn(current.id)!!
        current = commit(current, Mutation.Put(Note(meta("mixed-note").copy(version = 0), "买菜", "买菜"), 0), "mixed-note")
        assertTrue(planner.verify(current).checks.all { it.satisfied }); assertEquals(1, db.dao().allMeasurements().size); assertEquals(1, db.dao().allNotes().size)
        assertTrue(planner.verify(db.dao().turn(old.id)!!).checks.all { it.satisfied })
        TaskRecovery(records, tools, gate, json, clock).finishOrigins(current, settings.read())
        assertTrue(StewardTask.read(json, db.dao().turn(old.id)!!).complete); assertEquals("done", db.dao().turn(old.id)!!.state)
    }
    @Test fun aClearedOriginalMessageStopsAResumedWriteEvenWithoutAGenerationChange() = runBlocking {
        val old = task("写张买菜字条", listOf(TaskGoal("note", "note", "add", "买菜字条")))
        var current = task("继续刚才的字条", listOf(TaskGoal("remaining", "note", "add", "继续刚才的字条")))
        val (continued, _) = TaskRecovery(records, tools, gate, json, clock).continued(buildJsonObject { put("task_id", old.id); put("source_quote", "继续刚才的字条") }, current, settings.read())
        store.persist(current.copy(taskJson = json.encodeToString(continued))); current = db.dao().turn(current.id)!!
        val change = Mutation.Put(Note(meta("blocked").copy(version = 0), "买菜", "买菜"), 0)
        store.persist(current.copy(taskJson = json.encodeToString(planner.bind(current, emptyList(), listOf(change)))))
        val source = db.dao().message(old.userMessageId)!!; db.dao().put(source.copy(archived = true))
        try { records.execute(MutationBatch("blocked", current.epoch, listOf(change), "AI", current.id, generation = current.generation)); fail("source revoked") }
        catch (expected: IllegalStateException) { assertTrue(expected.message!!.contains("接续来源")) }
        assertTrue(db.dao().allNotes().isEmpty())
    }
    @Test fun providerTokenUsageIsReadWhenPresentAndMissingUsageStaysUnknown() {
        val stream = StreamAssembler(json)
        stream.accept("""{"choices":[{"delta":{"content":"收到"},"finish_reason":"stop"}]}""")
        stream.accept("""{"choices":[],"usage":{"prompt_tokens":123,"completion_tokens":7}}""")
        stream.accept("[DONE]")
        assertEquals(123L, stream.result().inputTokens); assertEquals(7L, stream.result().outputTokens)
        val absent = StreamAssembler(json); absent.accept("""{"choices":[{"delta":{"content":"收到"},"finish_reason":"stop"}]}"""); absent.accept("[DONE]")
        assertNull(absent.result().inputTokens)
    }
    @Test fun oldAgeGoalsAreVerifiedOnTheirOriginalDateRatherThanTodaysBirthdayAge() = runBlocking {
        var turn = task("我1984-07-08出生，现在42岁", listOf(TaskGoal("profile", "profile", "add", "现在42岁", expected = obj("""{"age":42}"""))))
        turn = commit(turn, Mutation.Put(Profile(meta("profile").copy(version = 0), null, "1984-07-08"), 0), "birthday")
        val nextYear = Clock.fixed(Instant.parse("2027-11-11T01:45:00Z"), clock.zone)
        assertTrue(TaskPlanner(records, tools, json, nextYear).verify(turn).checks.single().satisfied)
    }
    @Test fun percentAndUnderscoreInAUserKeywordCannotExpandABatchScope() = runBlocking {
        db.dao().put(Note(meta("literal"), "完成100%_测试", "保留"))
        db.dao().put(Note(meta("other"), "完成100个测试", "保留"))
        val found = query("""{"module":"note","text":"100%_"}""")
        assertEquals(1L, found["matched_count"]!!.jsonPrimitive.long)
        assertEquals("literal", found["data"]!!.jsonArray.single().jsonObject["id"]!!.jsonPrimitive.content)
    }
    @Test fun laterNormalEditsDoNotReopenACompletedTaskOrRestoreOldValues() = runBlocking {
        var old = task("记录80公斤", listOf(TaskGoal("weight", "measurement", "add", "80公斤", expected = obj("""{"weight":80}"""))))
        old = commit(old, Mutation.Put(measurement("later-edit", 80000).copy(meta = meta("later-edit").copy(version = 0)), 0), "initial-weight")
        store.persist(old.copy(state = "done", taskJson = json.encodeToString(planner.verify(old).copy(complete = true))))
        val record = db.dao().measurement("later-edit")!!
        records.execute(MutationBatch("manual-later-edit", old.epoch, listOf(Mutation.Put(record.copy(weightGrams = 85000), record.meta.version))))
        val current = task("继续刚才的体重记录", listOf(TaskGoal("remaining", "measurement", "add", "继续刚才的体重记录")))
        val recovery = TaskRecovery(records, tools, gate, json, clock)
        val checked = obj(recovery.inspect(buildJsonObject { put("task_id", old.id); put("recheck", true) }, current, settings.read()))
        assertTrue(checked["historically_complete"]!!.jsonPrimitive.boolean); assertFalse(checked["program_verified_complete"]!!.jsonPrimitive.boolean)
        assertTrue(StewardTask.read(json, db.dao().turn(old.id)!!).complete)
        val (continued, _) = recovery.continued(buildJsonObject { put("task_id", old.id); put("source_quote", "继续刚才的体重记录") }, current, settings.read())
        assertEquals("chat", continued.intent!!.mode); assertFalse(continued.intent.permits("measurement", "add")); assertFalse(continued.intent.permits("measurement", "update"))
        assertEquals(85000L, db.dao().measurement("later-edit")!!.weightGrams); assertEquals(1, db.dao().allMeasurements().size)
    }
    @Test fun missingTimesDoNotManufactureADefiniteSameDayTrend() = runBlocking {
        db.dao().put(measurement("unknown-time", 80000, "2026-11-11T00:00").copy(timeKnown = false))
        db.dao().put(measurement("known-time", 82000, "2026-11-11T08:00"))
        val stats = read("query_statistics", """{"module":"measurement","from":"2026-11-11","until":"2026-11-11"}""")
        assertEquals(JsonNull, stats["change"]); assertFalse(stats["latest_order_known"]!!.jsonPrimitive.boolean)
        assertEquals("81.000", stats["records"]!!.jsonArray.single().jsonObject["average"]!!.jsonPrimitive.content)
    }
}
