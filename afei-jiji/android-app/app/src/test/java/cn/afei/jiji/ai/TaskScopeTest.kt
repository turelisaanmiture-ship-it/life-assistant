package cn.afei.jiji.ai

import android.app.Application
import android.content.Context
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
class TaskScopeTest {
    private lateinit var db: AppDatabase
    private lateinit var settings: SettingsStore
    private lateinit var records: RecordService
    private lateinit var store: ConversationStore
    private lateinit var planner: TaskPlanner
    private lateinit var tools: AiTools
    private val gate = WriteGate()
    private val json = Json { encodeDefaults = true; classDiscriminator = "recordType" }
    private val clock = Clock.fixed(Instant.parse("2026-11-10T15:46:00Z"), ZoneId.of("Asia/Shanghai"))
    private val epoch = "scope"
    private val text = "把明天炸鸡计划取消，另外减脂那套以后也不要了，读书计划保留。"
    @Before fun setup() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        db.dao().initialize(AppMeta(epoch = epoch)); gate.ready()
        settings = SettingsStore(context, json, db, gate); settings.update { AppSettings(fullAccess = true) }
        records = RecordService(db, settings, gate, json, clock); store = ConversationStore(db, gate, clock, json)
        tools = AiTools(records, json, clock); planner = TaskPlanner(records, tools, json, clock)
        val plans = listOf(plan("food", "明天炸鸡", null), plan("strength", "力量训练", "fitness"), plan("cardio", "有氧", "fitness"), plan("diet", "饮食记录", "fitness"), plan("reading", "读书", "reading"))
        records.execute(MutationBatch("seed", epoch, plans.map { Mutation.Put(it, 0) }))
        Unit
    }
    @After fun close() { db.close() }
    private fun plan(id: String, title: String, group: String?) = Plan(newMeta(epoch, id = id, now = clock.millis()), title, PlanKind.DAY, "2026-12-01", endDate = "2026-12-01", clock = "19:30", groupId = group, groupLabel = group)
    private suspend fun task(): AiTurn {
        val turn = store.create(text)
        val intent = TaskIntent("execute", "取消食物和减脂整组，保留读书", turn.userMessageId, 1, turn.generation, text,
            listOf(TaskPermission("plan", "delete"), TaskPermission("plan", "delete")), goals = listOf(
                TaskGoal("food", "plan", "delete", "把明天炸鸡计划取消", targetIds = listOf("food")),
                TaskGoal("fitness", "plan", "delete", "减脂那套以后也不要了", groupId = "fitness", allMatching = true, excludeIds = listOf("reading"))))
        store.persist(turn.copy(taskJson = json.encodeToString(StewardTask(planner.resolve(intent)))))
        return db.dao().turn(turn.id)!!
    }
    private suspend fun reviewed(turn: AiTurn): AiTurn {
        val args = buildJsonObject { put("source_quote", text); put("goals", buildJsonArray {
            add(buildJsonObject { put("goal_id", "food"); put("count", 1) }); add(buildJsonObject { put("goal_id", "fitness"); put("count", 3) })
        }) }
        store.persist(turn.copy(taskJson = json.encodeToString(planner.review(args, turn))))
        return db.dao().turn(turn.id)!!
    }
    private suspend fun commit(turn: AiTurn, id: String, batch: String): AiTurn {
        val change = Mutation.Delete("plan", id, db.dao().plan(id)!!.meta.version)
        val bound = planner.bind(turn, emptyList(), listOf(change))
        store.persist(turn.copy(taskJson = json.encodeToString(bound)))
        records.execute(MutationBatch(batch, epoch, listOf(change), "AI", turn.id, generation = turn.generation))
        return db.dao().turn(turn.id)!!
    }

    @Test fun aSingleReceiptDoesNotCompleteTheOtherThreeFutureObjects() = runBlocking {
        var turn = reviewed(task()); turn = commit(turn, "food", "cancel-food")
        val partial = planner.verify(turn)
        assertEquals(1, partial.checks.count { it.satisfied }); assertEquals(3, partial.checks.single { it.goalId == "fitness" }.remainingIds.size)
        assertEquals(3, partial.pending.size); assertFalse(partial.complete)
        assertTrue(planner.factReply(partial).contains("未完成")); assertFalse(planner.factReply(partial).contains("全部完成"))
        assertEquals(0L, db.dao().state().contextCutoffAt)
        for (id in listOf("strength", "cardio", "diet")) turn = commit(turn, id, "cancel-$id")
        val verified = planner.verify(turn)
        assertTrue(verified.checks.all { it.satisfied }); assertTrue(verified.pending.isEmpty())
        assertEquals(4, db.dao().allHistory().count { it.actor == "AI" }); assertNull(db.dao().plan("reading")!!.meta.deletedAt)
        assertTrue(db.dao().allReminders().none { it.objectId != "reading" && it.pending })
        assertEquals(text, db.dao().message(turn.userMessageId)!!.text)
    }

    @Test fun multiGoalWritesRequireInternalScopeReviewAndNeverAUserConfirmation() = runBlocking {
        val turn = task()
        val failure = runCatching { planner.bind(turn, emptyList(), listOf(Mutation.Delete("plan", "food", 1))) }.exceptionOrNull()!!
        assertTrue(failure.message!!.contains("review_task")); assertTrue(db.dao().allPlans().none { it.meta.deletedAt != null })
        val ready = reviewed(turn)
        commit(ready, "food", "allowed")
        assertEquals(1, db.dao().taskBatches(listOf(turn.id)).size); assertFalse(db.dao().allTurns().any { it.state == "awaiting_confirmation" })
    }

    @Test fun frozenGroupCannotExpandToUnrelatedOrNewlyAddedObjects() = runBlocking {
        val turn = reviewed(task())
        records.execute(MutationBatch("new", epoch, listOf(Mutation.Put(plan("late", "后来加入的计划", "fitness"), 0))))
        for (id in listOf("reading", "late")) {
            assertTrue(runCatching { planner.bind(turn, emptyList(), listOf(Mutation.Delete("plan", id, 1))) }.isFailure)
            assertNull(db.dao().plan(id)!!.meta.deletedAt)
        }
        assertEquals(setOf("strength", "cardio", "diet"), StewardTask.read(json, turn).intent!!.goals.single { it.id == "fitness" }.targetIds.toSet())
    }

    @Test fun ambiguousTextCannotSilentlySelectTheFirstMatchingPlan() = runBlocking {
        records.execute(MutationBatch("more", epoch, listOf(Mutation.Put(plan("strength-2", "力量训练另外一套", null), 0))))
        val turn = store.create("取消力量训练")
        val intent = TaskIntent("execute", "取消力量训练", turn.userMessageId, 1, turn.generation, "取消力量训练", listOf(TaskPermission("plan", "delete")), goals = listOf(TaskGoal("one", "plan", "delete", "取消力量训练", text = "力量训练")))
        assertTrue(runCatching { planner.resolve(intent) }.isFailure)
    }

    @Test fun reviewMustUseTheWholeUtteranceAndTheRealObjectCount() = runBlocking {
        val turn = task()
        fun args(quote: String, count: Int) = buildJsonObject {
            put("source_quote", quote); put("goals", buildJsonArray {
                add(buildJsonObject { put("goal_id", "food"); put("count", 1) }); add(buildJsonObject { put("goal_id", "fitness"); put("count", count) })
            })
        }
        assertTrue(runCatching { planner.review(args("把明天炸鸡计划取消", 3), turn) }.isFailure)
        assertTrue(runCatching { planner.review(args(text, 1), turn) }.isFailure)
        assertTrue(planner.review(args(text, 3), turn).coverageReviewed)
    }

    @Test fun postconditionReReadDetectsAnUndoAfterAReceipt() = runBlocking {
        var turn = reviewed(task()); turn = commit(turn, "food", "food-receipt")
        records.undo("food-receipt", null, "undo", epoch)
        val checked = planner.verify(db.dao().turn(turn.id)!!)
        assertFalse(checked.checks.single { it.goalId == "food" }.satisfied)
    }

    @Test fun plansCreatedInOneMessageKeepSeparateGoalGroupsAndSharedFitnessComponents() = runBlocking {
        val quote = "明早吃炸鸡，另外做减脂两项计划"
        val created = store.create(quote)
        val intent = TaskIntent("execute", "分别创建吃饭与训练安排", created.userMessageId, 1, created.generation, quote,
            listOf(TaskPermission("plan", "add"), TaskPermission("plan", "add")), goals = listOf(
                TaskGoal("meal-new", "plan", "add", "明早吃炸鸡"),
                TaskGoal("fitness-new", "plan", "add", "做减脂两项计划", expectedCount = 2, groupId = "减脂新方案")))
        store.persist(created.copy(taskJson = json.encodeToString(StewardTask(intent))))
        val review = buildJsonObject { put("source_quote", quote); put("goals", buildJsonArray {
            add(buildJsonObject { put("goal_id", "meal-new"); put("count", 1) }); add(buildJsonObject { put("goal_id", "fitness-new"); put("count", 2) })
        }) }
        store.persist(created.copy(taskJson = json.encodeToString(planner.review(review, created))))
        var turn = db.dao().turn(created.id)!!
        val args = buildJsonObject { put("actions", buildJsonArray {
            listOf("炸鸡" to "meal-new", "力量" to "fitness-new", "有氧" to "fitness-new").forEachIndexed { index, (title, goal) -> add(buildJsonObject {
                put("client_ref", "new-$index"); put("goal_id", goal); put("module", "plan"); put("op", "add"); put("source_quote", quote)
                put("data", buildJsonObject { put("title", title); put("kind", "day"); put("start_date", "2026-11-11") })
            }) }
        }) }
        val calls = listOf(RawToolCall("create", "submit_operations", args.toString()))
        val changes = tools.mutations(calls, turn, quote, intent)
        val plans = changes.filterIsInstance<Mutation.Put>().map { it.record as Plan }
        assertNotEquals(plans[0].groupId, plans[1].groupId); assertEquals(plans[1].groupId, plans[2].groupId)
        assertEquals("炸鸡", plans[0].groupLabel); assertEquals("减脂", plans[1].groupLabel)
        store.persist(turn.copy(taskJson = json.encodeToString(planner.bind(turn, calls, changes))))
        records.execute(MutationBatch("mixed-goal-create", epoch, changes, "AI", turn.id, generation = turn.generation))
        turn = db.dao().turn(turn.id)!!
        assertTrue(planner.verify(turn).checks.all { it.satisfied })
        assertEquals(2, db.dao().planTargets(groupId = plans[1].groupId!!).size)
    }

    @Test fun schedulingPostconditionsCheckEffectiveTimeInsteadOfTheOldBaseClock() = runBlocking {
        val created = store.create("食物计划从十二月一号起改为晚上九点")
        val expected = buildJsonObject { put("on_date", "2026-12-01"); put("clock", "21:00") }
        val intent = TaskIntent("execute", "调整实际执行时刻", created.userMessageId, 1, created.generation, "食物计划从十二月一号起改为晚上九点", listOf(TaskPermission("plan", "schedule")),
            goals = listOf(TaskGoal("time", "plan", "schedule", "改为晚上九点", targetIds = listOf("food"), expected = expected)))
        store.persist(created.copy(taskJson = json.encodeToString(StewardTask(planner.resolve(intent)))))
        var turn = db.dao().turn(created.id)!!
        val change = Mutation.Schedule("food", "future_time", "2026-12-01", clock = "21:00", expectedVersion = 1)
        store.persist(turn.copy(taskJson = json.encodeToString(planner.bind(turn, emptyList(), listOf(change)))))
        records.execute(MutationBatch("time-change", epoch, listOf(change), "AI", turn.id, generation = turn.generation))
        turn = db.dao().turn(turn.id)!!
        assertEquals("19:30", db.dao().plan("food")!!.clock)
        assertTrue(planner.verify(turn).checks.single().satisfied)
        val task = StewardTask.read(json, turn)
        store.persist(turn.copy(taskJson = json.encodeToString(task.copy(intent = task.intent!!.copy(goals = task.intent.goals.map { it.copy(expected = JsonObject(expected + ("clock" to JsonPrimitive("22:00")))) }), revision = task.revision + 1))))
        assertFalse(planner.verify(db.dao().turn(turn.id)!!).checks.single().satisfied)
    }

    @Test fun scopedUndoResolvesReceiptObjectsAndCannotUndoOtherTargetsInTheSameBatch() = runBlocking {
        records.execute(MutationBatch("cancel-pair", epoch, listOf(Mutation.Delete("plan", "food", 1), Mutation.Delete("plan", "strength", 1))))
        val created = store.create("只撤销食物的取消，其他保持")
        val intent = TaskIntent("execute", "只撤销食物", created.userMessageId, 1, created.generation, "只撤销食物的取消，其他保持", listOf(TaskPermission("plan", "undo")),
            goals = listOf(TaskGoal("food-undo", "plan", "undo", "只撤销食物的取消", targetIds = listOf("food"))))
        store.persist(created.copy(taskJson = json.encodeToString(StewardTask(planner.resolve(intent)))))
        var turn = db.dao().turn(created.id)!!
        assertTrue(runCatching { planner.bind(turn, emptyList(), listOf(Mutation.Revert("cancel-pair"))) }.isFailure)
        assertTrue(runCatching { records.undo("cancel-pair", null, "outside-scope", epoch, "AI", turn.id, turn.generation) }.isFailure)
        assertNotNull(db.dao().plan("food")!!.meta.deletedAt); assertNotNull(db.dao().plan("strength")!!.meta.deletedAt)
        val event = db.dao().batchEvents("cancel-pair").single { it.targetId == "food" }
        val change = Mutation.Revert("cancel-pair", event.id)
        val bound = planner.bind(turn, emptyList(), listOf(change)); store.persist(turn.copy(taskJson = json.encodeToString(bound)))
        records.execute(MutationBatch("undo-food", epoch, listOf(change), "AI", turn.id, generation = turn.generation))
        turn = db.dao().turn(turn.id)!!
        assertTrue(planner.verify(turn).checks.single().satisfied)
        assertNull(db.dao().plan("food")!!.meta.deletedAt); assertNotNull(db.dao().plan("strength")!!.meta.deletedAt)
    }

    @Test fun retryIdentityIgnoresAnInventedNewClientReferenceButKeepsDifferentGoals() {
        val turn = AiTurn("turn", "u", "a", epoch, 0, "2026-11-10", clock.zone.id, clock.millis(), "querying")
        fun call(ref: String, goal: String) = listOf(RawToolCall("call-$ref", "submit_operations", """{"actions":[{"module":"note","op":"add","client_ref":"$ref","source_quote":"本轮原话","goal_id":"$goal","data":{"title":"相同内容","body":"备忘"}}]}"""))
        assertEquals(TaskTools.batchId(json, turn, call("first", "goal-1")), TaskTools.batchId(json, turn, call("changed", "goal-1")))
        assertNotEquals(TaskTools.batchId(json, turn, call("first", "goal-1")), TaskTools.batchId(json, turn, call("first", "goal-2")))
    }
}
