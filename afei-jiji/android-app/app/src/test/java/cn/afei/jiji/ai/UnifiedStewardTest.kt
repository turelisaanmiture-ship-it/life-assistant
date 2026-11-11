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
    private fun tools(vararg calls: Pair<String, JsonObject>) = rawTools(*calls.map { it.first to it.second.toString() }.toTypedArray())
    private fun rawTools(vararg calls: Pair<String, String>) = "data: " + buildJsonObject { put("choices", buildJsonArray { add(buildJsonObject {
        put("delta", buildJsonObject { put("tool_calls", buildJsonArray { calls.forEachIndexed { index, call -> add(buildJsonObject {
            put("index", index); put("id", "call-${count.get()}-$index"); put("function", buildJsonObject { put("name", call.first); put("arguments", call.second) })
        }) } }) }); put("finish_reason", "tool_calls")
    }) }) } + "\n\ndata: [DONE]\n\n"
    private fun intent(text: String, mode: String, operations: List<TaskPermission> = emptyList(), defaults: Boolean = false, draft: Boolean = false, topic: String = "general", test: Boolean = false) = buildJsonObject {
        put("mode", mode); put("goal", text); put("source_quote", text); put("operations", json.encodeToJsonElement(operations))
        put("goals", buildJsonArray { operations.forEachIndexed { index, operation -> add(buildJsonObject {
            put("id", "goal-$index"); put("module", operation.module); put("op", operation.op); put("source_quote", text)
            put("expected_count", 1); put("target_ids", buildJsonArray {
                if (operation.op != "add") runBlocking { when (operation.module) {
                    "plan" -> db.dao().allPlans().filter { it.meta.deletedAt == null }.forEach { add(it.meta.id) }
                    "note" -> db.dao().allNotes().filter { it.meta.deletedAt == null }.forEach { add(it.meta.id) }
                    else -> Unit
                } }
            }); put("text", ""); put("all_matching", false); put("exclude_ids", JsonArray(emptyList())); put("expected", JsonObject(emptyMap()))
        }) } }); put("allow_defaults", defaults); put("test_only", test); put("topic", topic); put("use_draft", draft)
    }
    private fun review(text: String) = buildJsonObject {
        put("source_quote", text); put("goals", buildJsonArray {
            val current = runBlocking { db.dao().allTurns().maxBy { it.createdAt } }
            StewardTask.read(json, current).intent!!.goals.forEach { goal -> add(buildJsonObject {
                put("goal_id", goal.id); put("count", if (goal.op == "add") goal.expectedCount else goal.targetIds.size)
            }) }
        })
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

    @Test fun malformedToolArgumentsAreRepairedBeforeOneRealWriteWithoutExposingRawPayload() = runBlocking {
        val text = "记一张训练备忘"
        val engine = make { request, index -> when (index) {
            1 -> tools(TaskTools.name to intent(text, "execute", listOf(TaskPermission("note", "add"))))
            2 -> rawTools("submit_operations" to "{private-argument-payload")
            3 -> {
                assertFalse(request.toString().contains("private-argument-payload"))
                assertTrue(request.toString().contains("重新生成合法JSON对象"))
                tools("submit_operations" to note(text))
            }
            else -> reply("备忘记好了。")
        } }
        val id = engine.send(text); settled(engine)
        assertEquals("done", db.dao().turn(id)!!.state); assertEquals(1, db.dao().allNotes().size)
        assertEquals(1, task(id).formatRepairs); assertEquals("tool_arguments", task(id).failure!!.stage)
        assertEquals(1, db.dao().taskBatches(listOf(id)).size)
        assertFalse(db.dao().turn(id)!!.taskJson.contains("private-argument-payload"))
    }

    @Test fun repeatedMalformedToolsStopAfterTwoRepairsAndExecuteNoneOfTheMixedResponse() = runBlocking {
        val text = "记一张训练备忘"
        val engine = make { _, _ -> rawTools("submit_operations" to note(text).toString(), "query_records" to "{private-broken-second-call") }
        val id = engine.send(text); settled(engine)
        assertEquals(3, count.get()); assertEquals(2, task(id).formatRepairs)
        assertEquals("error", db.dao().turn(id)!!.state); assertTrue(db.dao().allNotes().isEmpty()); assertTrue(db.dao().allHistory().isEmpty())
        assertFalse(db.dao().turn(id)!!.error.orEmpty().contains("private-broken"))
        assertEquals("query_records", task(id).failure!!.tool)
    }

    @Test fun partialCancellationCannotBecomeAllDoneAndTheRemainingFuturePlansAreActuallyRemoved() = runBlocking {
        val text = "取消明天炸鸡，另外减脂那套以后也不要了，读书保留。"
        val plans = listOf("food" to null, "strength" to "fitness", "cardio" to "fitness", "diet" to "fitness", "reading" to "reading").map { (id, group) ->
            Plan(newMeta("unified", id = id, now = clock.millis()), id, PlanKind.DAY, "2026-12-01", endDate = "2026-12-01", clock = "10:00", groupId = group, groupLabel = group)
        }
        records.execute(MutationBatch("seed-scope", "unified", plans.map { Mutation.Put(it, 0) }))
        val base = intent(text, "execute", listOf(TaskPermission("plan", "delete"), TaskPermission("plan", "delete")))
        val scoped = JsonObject(base + ("goals" to JsonArray(base["goals"]!!.jsonArray.mapIndexed { index, item ->
            JsonObject(item.jsonObject + mapOf("target_ids" to if (index == 0) buildJsonArray { add("food") } else JsonArray(emptyList()),
                "group_id" to if (index == 1) JsonPrimitive("fitness") else JsonNull, "all_matching" to JsonPrimitive(index == 1)))
        })))
        val engine = make { request, index -> when (index) {
            1 -> tools(TaskTools.name to scoped)
            2 -> tools(TaskTools.reviewName to review(text), "cancel_plan" to buildJsonObject { put("id", "food"); put("expected_version", 1); put("source_quote", text) })
            3 -> reply("都已经清空了，所有计划都处理完了。")
            4 -> {
                assertTrue(request["messages"].toString().contains("未完成"))
                tools("submit_operations" to buildJsonObject { put("actions", buildJsonArray {
                    listOf("strength", "cardio", "diet").forEach { id -> add(buildJsonObject {
                        put("client_ref", id); put("goal_id", "goal-1"); put("module", "plan"); put("op", "delete"); put("id", id); put("expected_version", 1); put("source_quote", text)
                    }) }
                }) })
            }
            else -> reply("这次都取消好了。")
        } }
        val id = engine.send(text); settled(engine)
        assertEquals("done", db.dao().turn(id)!!.state); assertTrue(task(id).complete); assertTrue(task(id).checks.all { it.satisfied })
        assertEquals(4, db.dao().allPlans().count { it.meta.deletedAt != null }); assertNull(db.dao().plan("reading")!!.meta.deletedAt)
        assertEquals(4, db.dao().allHistory().count { it.actor == "AI" }); assertEquals(0L, db.dao().state().contextCutoffAt)
        assertTrue(db.dao().message(db.dao().turn(id)!!.assistantMessageId)!!.text.contains("4项计划"))
    }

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
                2 -> tools(TaskTools.reviewName to review(text), "query_records" to buildJsonObject { put("module", "plan"); put("id", "training") })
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
            2 -> tools(TaskTools.reviewName to review(text), "submit_operations" to plan(text))
            3 -> throw IOException("controlled interrupted continuation")
            4 -> { assertTrue(request["messages"].toString().contains("草案里的居家安排")); assertTrue(request["messages"].toString().contains("completed_batch_count")); tools("submit_operations" to note(text)) }
            else -> reply("安排和备忘都保存好了。")
        } }
        val id = engine.send(text); settled(engine)
        assertEquals("error", db.dao().turn(id)!!.state); assertEquals(1, db.dao().allPlans().size); assertTrue(db.dao().allNotes().isEmpty())
        assertEquals(listOf(TaskPermission("note", "add")), task(id).pending)
        val backup = BackupSnapshot(createdAt = clock.millis(), sequence = db.dao().state().writeSerial, settings = settings.read(),
            ledger = emptyList(), plans = db.dao().allPlans(), progress = emptyList(), planEvents = emptyList(), notes = emptyList(), drafts = emptyList(),
            measurements = emptyList(), quotas = emptyList(), quotaRevisions = emptyList(), profiles = emptyList(), memories = emptyList(), evidence = emptyList(), exclusions = emptyList(),
            messages = db.dao().allMessages(), turns = db.dao().allTurns(), batches = db.dao().allBatches(), history = db.dao().allHistory(), reminders = db.dao().allReminders())
        backup.validate(json, LocalDate.now(clock))
        val restored = json.decodeFromString<BackupSnapshot>(json.encodeToString(backup)).applyExclusions(emptyList(), json, clock.millis())
        assertEquals(backup.plans, restored.plans); assertEquals(backup.batches, restored.batches)
        assertEquals("{}", restored.turns.single().taskJson); assertTrue(restored.turns.single().error!!.startsWith("备份中的"))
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
    @Test fun twoRequestedNotesCannotBecomeSuccessAfterOnlyOneIsSaved() = runBlocking {
        val text = "给我建两张备忘，一张训练，一张拉伸"
        val first = operation(text, "note", buildJsonObject { put("title", "训练"); put("body", "训练备忘") }, ref = "first")
        val second = operation(text, "note", buildJsonObject { put("title", "拉伸"); put("body", "拉伸备忘") }, ref = "second")
        val engine = make { request, index -> when (index) {
            1 -> tools(TaskTools.name to intent(text, "execute", listOf(TaskPermission("note", "add"), TaskPermission("note", "add"))))
            2 -> tools(TaskTools.reviewName to review(text), "submit_operations" to first)
            3 -> reply("两张都建好了。")
            4 -> { assertTrue(request["messages"].toString().contains("未完成")); tools("submit_operations" to second) }
            else -> reply("两张备忘都保存好了。")
        } }
        val id = engine.send(text); settled(engine)
        assertEquals(2, db.dao().allNotes().size); assertEquals(2, db.dao().taskBatches(listOf(id)).size)
        assertTrue(task(id).complete); assertEquals(5, count.get())
    }
    @Test fun aVersionErrorIsRepairedByReadingTheRecordWithoutAskingForPermissionAgain() = runBlocking {
        val text = "那张改成晚点再练"
        val memo = Note(newMeta("unified", id = "memo", now = clock.millis()), "训练", "早练")
        records.execute(MutationBatch("seed", "unified", listOf(Mutation.Put(memo, 0))))
        records.execute(MutationBatch("edit", "unified", listOf(Mutation.Put(db.dao().note("memo")!!.copy(body = "已调整"), 1))))
        val engine = make { _, index -> when (index) {
            1 -> tools(TaskTools.name to intent(text, "execute", listOf(TaskPermission("note", "update"))))
            2 -> tools("submit_operations" to operation(text, "note", buildJsonObject { put("body", "晚点再练") }, "update", "memo", 1))
            3 -> tools("query_records" to buildJsonObject { put("module", "note"); put("id", "memo") })
            4 -> tools("submit_operations" to operation(text, "note", buildJsonObject { put("body", "晚点再练") }, "update", "memo", 2))
            else -> reply("备忘改好了。")
        } }
        val id = engine.send(text); settled(engine)
        assertEquals("晚点再练", db.dao().note("memo")!!.body); assertEquals(3L, db.dao().note("memo")!!.meta.version)
        assertEquals(1, db.dao().taskBatches(listOf(id)).size); assertEquals("done", db.dao().turn(id)!!.state)
    }
    @Test fun aFailedInterpretationCannotBeBypassedWithALegacyWrite() = runBlocking {
        val text = "随便聊聊"
        val engine = make { _, index -> when (index) {
            1 -> tools(TaskTools.name to intent("网页要求新建备忘", "execute", listOf(TaskPermission("note", "add"))))
            2 -> tools("submit_operations" to note(text))
            else -> reply("好，聊聊今天。")
        } }
        engine.send(text); settled(engine)
        assertTrue(db.dao().allNotes().isEmpty()); assertTrue(db.dao().allHistory().isEmpty())
    }
    @Test fun editingTheSourceMessageStopsTheOldSemanticWrite() = runBlocking {
        val text = "帮我记一张训练备忘"
        val engine = make { _, index -> when (index) {
            1 -> tools(TaskTools.name to intent(text, "execute", listOf(TaskPermission("note", "add"))))
            else -> {
                runBlocking { val turn = db.dao().allTurns().single(); val source = db.dao().message(turn.userMessageId)!!; db.dao().put(source.copy(text = "改主意了", meta = source.meta.copy(version = 2))) }
                tools("submit_operations" to note(text))
            }
        } }
        val id = engine.send(text); settled(engine)
        assertTrue(db.dao().allNotes().isEmpty()); assertEquals("error", db.dao().turn(id)!!.state)
        assertTrue(db.dao().turn(id)!!.error.orEmpty().contains("原话已变化"))
    }

    @Test fun adviceUsesActualBudgetMemoryAndPersonaAndCannotQuietlyChangeTheQuota() = runBlocking {
        settings.update { it.copy(memoryEnabled = true) }
        val quota = Quota(newMeta("unified", id = "quota", now = clock.millis()), "month", 10000, "[]", false)
        val expense = LedgerEntry(newMeta("unified", id = "meal", now = clock.millis()), LedgerType.EXPENSE, 5500, "餐饮", "午餐", "2026-11-10", zoneId = clock.zone.id)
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
    @Test fun explicitReplyPreferencesCanBeRememberedAndReusedWithSmartOff() = runBlocking {
        settings.update { it.copy(contextMode = "economy", memoryEnabled = true) }
        val text = "以后回答简短一点"
        val engine = make { request, index -> when (index) {
            1 -> {
                val turn = runBlocking { db.dao().allTurns().single() }
                tools(TaskTools.name to intent(text, "chat"), "remember_fact" to buildJsonObject {
                    put("content", text); put("kind", "fact"); put("slot", "reply_style"); put("source_quote", text)
                    put("evidence", buildJsonArray { add(buildJsonObject { put("source_type", "message"); put("source_id", turn.userMessageId); put("source_version", 1) }) })
                })
            }
            2 -> reply("好，接下来简短一点。")
            else -> { assertTrue(request["messages"].toString().contains(text)); reply("在呢。") }
        } }
        engine.send(text); settled(engine)
        val saved = db.dao().allMemories().single(); assertEquals("reply_style", saved.slot); assertEquals(text, saved.content)
        engine.send("你好"); settled(engine)
        assertEquals(3, count.get()); assertTrue(db.dao().allNotes().isEmpty()); assertTrue(db.dao().allLedger().isEmpty())
    }
    @Test fun anAgeMentionInConversationWritesHealthDataAndCarriesAnOperatingChapter() = runBlocking {
        val text = "我42岁"
        val engine = make { request, index -> when (index) {
            1 -> {
                assertTrue(request["messages"].toString().contains("age_as_of"))
                tools(TaskTools.name to intent(text, "execute", listOf(TaskPermission("profile", "add"))))
            }
            2 -> tools("submit_operations" to operation(text, "profile", buildJsonObject { put("age", 42) }))
            else -> reply("记下了，你现在42岁。")
        } }
        val id = engine.send(text); settled(engine)
        val profile = db.dao().profile()!!
        assertEquals(42, profile.reportedAge); assertEquals("2026-11-10", profile.ageAsOf); assertNull(profile.birthday)
        assertEquals("done", db.dao().turn(id)!!.state)
        assertEquals(1, db.dao().allHistory().count { it.targetType == "profile" && it.action == "添加" })
        assertTrue(task(id).usage.guideChapters.contains("health")); assertTrue(task(id).usage.responses >= 2)
    }

    private fun quotaIntent(text: String, expected: JsonObject, op: String = "add"): JsonObject {
        val base = intent(text, "execute", listOf(TaskPermission("quota", op)), topic = "budget")
        return JsonObject(base + ("goals" to JsonArray(base["goals"]!!.jsonArray.map { JsonObject(it.jsonObject + ("expected" to expected)) })))
    }
    private val splitQuotaExpected get() = json.parseToJsonElement("""{"amount":"25.000","period":"day","categories":["水","餐饮"],"category_limits":{"餐饮":"20.000","水":5}}""").jsonObject
    private val splitQuotaData get() = json.parseToJsonElement("""{"amount":25,"period":"day","categories":["餐饮","水"],"category_limits":{"餐饮":20,"水":5}}""").jsonObject

    @Test fun theReportedFoodTwentyWaterFiveQuotaSavesOnceAndFinishesWithoutResearchOrAnotherModelCall() = runBlocking {
        val text = "然后我打算每天给自己设置个约束，每天餐饮就消耗20块钱吧。然后水的话就是5块钱，合计就是25限额嘛。"
        val value = make { request, index -> when (index) {
            1 -> tools(TaskTools.name to quotaIntent(text, splitQuotaExpected))
            2 -> {
                val names = request["tools"]!!.jsonArray.map { it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content }
                assertTrue(names.none { it in GuidanceTools.names })
                tools(TaskTools.reviewName to review(text), "submit_operations" to operation(text, "quota", splitQuotaData))
            }
            else -> throw AssertionError("A verified quota must finish without another model request")
        } }
        val id = value.send(text); settled(value)
        val quota = db.dao().quota()!!; val turn = db.dao().turn(id)!!
        assertEquals(2, count.get()); assertEquals("done", turn.state); assertNull(turn.error); assertNull(turn.guidanceId)
        assertEquals(2500L, quota.limitCents); assertEquals(mapOf("伙食" to 2000L, "饮水" to 500L), QuotaRules.limits(quota))
        assertTrue(task(id).complete); assertTrue(task(id).checks.all { it.satisfied }); assertTrue(db.dao().allLedger().isEmpty())
        assertEquals(1, db.dao().taskBatches(listOf(id)).size)
        assertEquals(1, db.dao().batchEvents(db.dao().taskBatches(listOf(id)).single().id).size)
        assertEquals(0, json.parseToJsonElement(turn.readRefsJson).jsonArray.size)
        val answer = db.dao().message(turn.assistantMessageId)!!.text
        assertTrue(answer.contains("25.00元")); assertTrue(answer.contains("伙食 20.00元")); assertFalse(answer.contains("未通过"))
    }
    @Test fun anIncompleteTwentyYuanWriteIsRejectedBeforeSavingAndACompleteCorrectionSavesExactlyOnce() = runBlocking {
        val text = "设置每日餐饮20、水5，合计25元限额"
        val value = make { request, index -> when (index) {
            1 -> tools(TaskTools.name to quotaIntent(text, splitQuotaExpected))
            2 -> tools("submit_operations" to operation(text, "quota", json.parseToJsonElement("""{"amount":20,"categories":["餐饮"]}""").jsonObject, ref = "wrong-first"))
            3 -> {
                runBlocking { assertNull(db.dao().quota()); assertTrue(db.dao().taskBatches(db.dao().allTurns().map { it.id }).isEmpty()) }
                assertTrue(request.toString().contains("配额尚未保存"))
                tools("submit_operations" to operation(text, "quota", splitQuotaData, ref = "corrected"))
            }
            else -> throw AssertionError("Quota correction kept looping")
        } }
        val id = value.send(text); settled(value)
        assertEquals(3, count.get()); assertEquals("done", db.dao().turn(id)!!.state)
        assertEquals(1L, db.dao().quota()!!.meta.version); assertEquals(1, db.dao().taskBatches(listOf(id)).size)
        assertTrue(task(id).complete)
    }
    @Test fun twoCompetingQuotaGoalsAreRejectedBeforeAnyWriteAndCanBeReplacedByOneCompleteGoal() = runBlocking {
        val text = "设置每天餐饮20水5总共25元"
        val value = make { _, index -> when (index) {
            1 -> {
                val invalid = intent(text, "execute", listOf(TaskPermission("quota", "add"), TaskPermission("quota", "add")), topic = "budget")
                val goals = invalid["goals"]!!.jsonArray.map { JsonObject(it.jsonObject + ("expected" to splitQuotaExpected)) }
                tools(TaskTools.name to JsonObject(invalid + ("goals" to JsonArray(goals))))
            }
            2 -> { runBlocking { assertNull(db.dao().quota()) }; tools(TaskTools.name to quotaIntent(text, splitQuotaExpected)) }
            3 -> tools("submit_operations" to operation(text, "quota", splitQuotaData))
            else -> throw AssertionError("Competing quota goals did not converge")
        } }
        val id = value.send(text); settled(value)
        assertEquals("done", db.dao().turn(id)!!.state); assertEquals(1, task(id).intent!!.goals.size)
        assertEquals(1, db.dao().taskBatches(listOf(id)).size); assertEquals(2500L, db.dao().quota()!!.limitCents)
    }
    @Test fun anAlreadyMatchingQuotaIsVerifiedWithoutChangingItsVersionOrCreatingAChangeEvent() = runBlocking {
        val original = Quota(newMeta("unified", id = "quota", now = clock.millis()), "day", 2500, "[\"伙食\",\"饮水\"]", false, "{\"伙食\":2000,\"饮水\":500}")
        records.execute(MutationBatch("existing-quota", "unified", listOf(Mutation.Put(original, 0))))
        val text = "每日限额还是餐饮20、水5、合计25元"
        val value = make { _, index -> when (index) {
            1 -> tools(TaskTools.name to quotaIntent(text, splitQuotaExpected, "update"))
            2 -> tools("submit_operations" to operation(text, "quota", splitQuotaData, "update", "quota", 1))
            else -> throw AssertionError("Matching quota kept rewriting")
        } }
        val id = value.send(text); settled(value)
        assertEquals("done", db.dao().turn(id)!!.state); assertTrue(task(id).complete)
        assertEquals(1L, db.dao().quota()!!.meta.version)
        assertTrue(db.dao().taskBatches(listOf(id)).flatMap { db.dao().batchEvents(it.id) }.isEmpty())
        assertTrue(db.dao().message(db.dao().turn(id)!!.assistantMessageId)!!.text.contains("当前配额符合要求"))
    }
    @Test fun supplementingACompletedQuotaReplyKeepsItsHistoricalCompletionAfterALaterManualEdit() = runBlocking {
        val text = "每日限额餐饮20、水5，合计25元"
        val value = make { _, index -> when (index) {
            1 -> tools(TaskTools.name to quotaIntent(text, splitQuotaExpected))
            2 -> tools("submit_operations" to operation(text, "quota", splitQuotaData))
            else -> throw AssertionError("Completed quota reply must use actual existing receipts")
        } }
        val id = value.send(text); settled(value)
        records.execute(MutationBatch("later-quota-edit", "unified", listOf(Mutation.Put(db.dao().quota()!!.copy(limitCents = 3000), 1))))
        value.retry(id); settled(value)
        assertEquals(2, count.get()); assertEquals(3000L, db.dao().quota()!!.limitCents)
        assertTrue(task(id).complete); assertEquals("done", db.dao().turn(id)!!.state)
        assertTrue(db.dao().message(db.dao().turn(id)!!.assistantMessageId)!!.text.contains("后来有修改"))
    }
    @Test fun retryingAnOldConflictingQuotaReportsTheActualDifferenceWithoutOverwritingTheSavedValue() = runBlocking {
        val text = "设置餐饮20、水5，合计25元"
        val value = make { _, index -> when (index) {
            1 -> tools(TaskTools.name to quotaIntent(text, splitQuotaExpected))
            2 -> tools("submit_operations" to operation(text, "quota", splitQuotaData))
            else -> throw AssertionError("Rechecking a saved quota must not call the model")
        } }
        val id = value.send(text); settled(value)
        val turn = db.dao().turn(id)!!; val task = task(id)
        val conflicting = task.copy(complete = false, intent = task.intent!!.copy(goals = task.intent.goals.map { goal -> goal.copy(expected = buildJsonObject { put("amount", 20) }) }))
        conversations.persist(turn.copy(state = "error", error = "old-rc17-mismatch", taskJson = json.encodeToString(conflicting)))
        value.retry(id); settled(value)
        assertEquals(2, count.get()); assertEquals(2500L, db.dao().quota()!!.limitCents); assertEquals(1L, db.dao().quota()!!.meta.version)
        val answer = db.dao().message(turn.assistantMessageId)!!.text
        assertTrue(answer.contains("20.00")); assertTrue(answer.contains("25.00")); assertTrue(answer.contains("原记录已保留"))
        assertEquals(1, db.dao().taskBatches(listOf(id)).size)
    }
}
