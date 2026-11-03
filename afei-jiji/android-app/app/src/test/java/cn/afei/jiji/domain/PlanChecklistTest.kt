package cn.afei.jiji.domain

import android.app.Application
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import cn.afei.jiji.ai.AiTools
import cn.afei.jiji.ai.ConversationStore
import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.SettingsStore
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.*

@RunWith(RobolectricTestRunner::class) @Config(sdk = [35], application = Application::class)
class PlanChecklistTest {
    private lateinit var db: AppDatabase
    private lateinit var service: RecordService
    private val gate = WriteGate()
    private val json = Json { encodeDefaults = true; classDiscriminator = "recordType" }
    private val clock = Clock.fixed(Instant.parse("2026-11-03T04:00:00Z"), ZoneId.of("Asia/Shanghai"))
    private val epoch = "checklist-test"
    private val day = "2026-11-03"
    private val steps = listOf(PlanStep("warmup", "热身", "舒适强度"), PlanStep("push", "推举", "按方案完成"))
    @Before fun setup() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        db.dao().initialize(AppMeta(epoch = epoch)); gate.ready()
        service = RecordService(db, SettingsStore(context, json, db, gate), gate, json, clock)
    }
    @After fun close() { db.close() }
    private fun plan(kind: PlanKind = PlanKind.DAY, weekdays: List<Int> = emptyList()) = Plan(newMeta(epoch, id = "training", now = clock.millis()), "推日训练", kind, day,
        if (kind == PlanKind.DAY) day else null, "16:00", stepsJson = json.encodeToString(steps), weekdaysJson = json.encodeToString(weekdays))
    private suspend fun execute(id: String, vararg changes: Mutation) = service.execute(MutationBatch(id, epoch, changes.toList()))
    @Test fun actionsCompleteOneOccurrenceAndUndoRestoresThePartialStateAndReminder() = runBlocking {
        execute("create", Mutation.Put(plan(), 0))
        execute("warm", Mutation.StepProgress("training", day, "warmup", true, 1))
        assertFalse(db.dao().progress("training", day)!!.done)
        assertEquals(setOf("warmup"), PlanContent.checked(db.dao().progress("training", day)))
        assertTrue(db.dao().pendingReminders().any { it.objectId == "training" })
        execute("push", Mutation.StepProgress("training", day, "push", true, 2))
        assertTrue(db.dao().progress("training", day)!!.done)
        assertTrue(db.dao().pendingReminders().none { it.objectId == "training" })
        assertTrue(db.dao().batchEvents("push").single().summary.contains("推举"))
        service.undo("push", commandId = "undo-push", expectedEpoch = epoch)
        assertEquals(4L, db.dao().plan("training")!!.meta.version)
        assertFalse(db.dao().progress("training", day)!!.done)
        assertEquals(setOf("warmup"), PlanContent.checked(db.dao().progress("training", day)))
        assertTrue(db.dao().pendingReminders().any { it.objectId == "training" })
        assertTrue(runCatching { execute("stale", Mutation.StepProgress("training", day, "push", true, 2)) }.isFailure)
        assertEquals(setOf("warmup"), PlanContent.checked(db.dao().progress("training", day)))
    }
    @Test fun changingFutureActionsAndWeekdaysKeepsTheStartedOccurrencesOriginalChecklist() = runBlocking {
        execute("create", Mutation.Put(plan(PlanKind.DAILY), 0))
        execute("warm", Mutation.StepProgress("training", day, "warmup", true, 1))
        val current = db.dao().plan("training")!!
        val future = current.copy(stepsJson = json.encodeToString(listOf(PlanStep("walk", "轻松活动"))), weekdaysJson = "[4]")
        execute("future", Mutation.Put(future, 2))
        val row = sortedPlans(listOf(db.dao().plan("training")!!), db.dao().allProgress(), emptyList(), LocalDate.parse(day)).single()
        assertEquals(listOf("warmup", "push"), PlanContent.steps(row.plan, row.progress).map { it.id })
        assertTrue(row.visible)
        val document = AiTools(service, json, clock).document(db.dao().plan("training")!!, onDate = LocalDate.parse(day))
        assertTrue(document["occurrences"]!!.toString().contains("occurrence_steps"))
        assertTrue(document["occurrences"]!!.toString().contains("warmup"))
        execute("finish-old", Mutation.StepProgress("training", day, "push", true, 3))
        assertTrue(db.dao().progress("training", day)!!.done)
        val later = sortedPlans(listOf(db.dao().plan("training")!!), db.dao().allProgress(), emptyList(), LocalDate.parse("2026-11-05")).single()
        assertFalse(later.done); assertEquals(listOf("walk"), PlanContent.steps(later.plan, later.progress).map { it.id })
        assertEquals("2026-11-05", db.dao().pendingReminders().single { it.objectId == "training" }.day)
    }
    @Test fun oneBatchCanSetSeveralActionsAndAnInvalidActionRollsBackOtherRecords() = runBlocking {
        execute("create", Mutation.Put(plan(), 0))
        execute("both", Mutation.StepProgress("training", day, listOf(StepCheck("warmup", true), StepCheck("push", true)), 1))
        assertTrue(db.dao().progress("training", day)!!.done)
        assertEquals(1, db.dao().batchEvents("both").size)
        assertEquals(2L, db.dao().plan("training")!!.meta.version)
        val note = Note(newMeta(epoch, id = "must-roll-back", now = clock.millis()), "临时记录", "不应保存", false)
        assertTrue(runCatching { execute("invalid", Mutation.Put(note, 0), Mutation.StepProgress("training", day, listOf(StepCheck("warmup", false), StepCheck("unknown", true)), 2)) }.isFailure)
        assertNull(db.dao().note(note.meta.id)); assertNull(db.dao().batch("invalid"))
        assertTrue(db.dao().progress("training", day)!!.done)
        assertEquals(2L, db.dao().plan("training")!!.meta.version)
    }
    @Test fun repeatedTrainingHonorsRestDaysPauseAndSkipWithoutInventingCheckins() = runBlocking {
        execute("create", Mutation.Put(plan(PlanKind.DAILY, listOf(2, 4, 6)), 0))
        assertTrue(sortedPlans(listOf(db.dao().plan("training")!!), emptyList(), emptyList(), LocalDate.parse("2026-11-04")).isEmpty())
        assertTrue(runCatching { execute("rest-day", Mutation.StepProgress("training", "2026-11-04", "warmup", true, 1)) }.isFailure)
        execute("pause", Mutation.Schedule("training", "pause", day, "2026-11-07", expectedVersion = 1))
        assertEquals("2026-11-10", db.dao().pendingReminders().single { it.objectId == "training" }.day)
        execute("skip", Mutation.Schedule("training", "skip", "2026-11-10", expectedVersion = 2))
        assertEquals("2026-11-12", db.dao().pendingReminders().single { it.objectId == "training" }.day)
        assertTrue(db.dao().allProgress().isEmpty())
        service.undo("skip", commandId = "undo-skip", expectedEpoch = epoch)
        assertEquals("2026-11-10", db.dao().pendingReminders().single { it.objectId == "training" }.day)
    }
    @Test fun anAiCannotBypassConfirmationWhenCreatingAStructuredTrainingPlan() = runBlocking {
        val turn = ConversationStore(db, gate, clock).create("我想健身")
        assertTrue(runCatching { service.execute(MutationBatch("unsafe", epoch, listOf(Mutation.Put(plan(), 0)), "AI", turn.id, generation = turn.generation)) }.isFailure)
        assertNull(db.dao().plan("training")); assertNull(db.dao().batch("unsafe")); assertTrue(db.dao().allHistory().isEmpty())
    }
}
