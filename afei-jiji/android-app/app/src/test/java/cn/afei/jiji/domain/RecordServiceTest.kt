package cn.afei.jiji.domain

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.*
import java.util.UUID

@RunWith(RobolectricTestRunner::class) @Config(sdk = [35], application = android.app.Application::class)
class RecordServiceTest {
    private lateinit var db: AppDatabase
    private lateinit var service: RecordService
    private lateinit var settings: SettingsStore
    private val gate = WriteGate()
    private val json = Json { encodeDefaults = true; classDiscriminator = "recordType" }
    private val epoch = "epoch-1"
    private val clock = Clock.fixed(Instant.parse("2026-11-01T04:00:00Z"), ZoneId.of("Asia/Shanghai"))
    @Before fun setUp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        db.dao().initialize(AppMeta(epoch = epoch))
        gate.ready()
        settings = SettingsStore(context, json, db, gate)
        service = RecordService(db, settings, gate, json, clock)
    }
    @After fun tearDown() { db.close() }
    private fun expense(id: String, cents: Long, day: String = "2026-11-01") = LedgerEntry(newMeta(epoch, id = id, now = clock.millis()), LedgerType.EXPENSE, cents, "伙食", id, day, zoneId = "Asia/Shanghai")
    private fun batch(vararg mutations: Mutation, id: String = UUID.randomUUID().toString()) = MutationBatch(id, epoch, mutations.toList())

    @Test fun receiptPreventsDuplicateWrites() = runBlocking {
        val command = batch(Mutation.Put(expense("a", 200), 0), Mutation.Put(expense("b", 1200), 0), id = "same")
        val first = service.execute(command)
        val repeated = service.execute(command)
        assertEquals(first.batch.id, repeated.batch.id)
        assertEquals(2, db.dao().allLedger().size)
        assertEquals(2, db.dao().allHistory().size)
    }

    @Test fun invalidSecondOperationRollsBackWholeBatchAndReceipt() = runBlocking {
        assertTrue(runCatching { service.execute(batch(Mutation.Put(expense("a", 200), 0), Mutation.Put(expense("b", -1), 0), id = "bad")) }.isFailure)
        assertTrue(db.dao().allLedger().isEmpty())
        assertTrue(db.dao().allHistory().isEmpty())
        assertNull(db.dao().batch("bad"))
    }

    @Test fun singleThenGroupUndoOnlyHandlesRemainingItems() = runBlocking {
        val receipt = service.execute(batch(Mutation.Put(expense("a", 200), 0), Mutation.Put(expense("b", 1200), 0)))
        val aEvent = receipt.events.single { it.targetId == "a" }
        service.undo(receipt.batch.id, aEvent.id, expectedEpoch = epoch)
        val deletedA = db.dao().ledger("a")!!
        service.execute(batch(Mutation.Restore("ledger", "a", deletedA.meta.version)))
        service.undo(receipt.batch.id, expectedEpoch = epoch)
        assertNull(db.dao().ledger("a")!!.meta.deletedAt)
        assertNotNull(db.dao().ledger("b")!!.meta.deletedAt)
        val before = db.dao().allHistory().size
        service.undo(receipt.batch.id, expectedEpoch = epoch)
        assertEquals(before, db.dao().allHistory().size)
    }

    @Test fun laterModificationBlocksOldUndoAndLeavesWholeGroupIntact() = runBlocking {
        val receipt = service.execute(batch(Mutation.Put(expense("a", 200), 0), Mutation.Put(expense("b", 1200), 0)))
        val current = db.dao().ledger("a")!!
        service.execute(batch(Mutation.Put(current.copy(cents = 500), current.meta.version)))
        assertTrue(runCatching { service.undo(receipt.batch.id, expectedEpoch = epoch) }.exceptionOrNull() is RecordConflict)
        assertEquals(500L, db.dao().ledger("a")!!.cents)
        assertNull(db.dao().ledger("b")!!.meta.deletedAt)
    }

    @Test fun parentVersionChangesWithDailyProgress() = runBlocking {
        val plan = Plan(newMeta(epoch, id = "plan", now = clock.millis()), "跑7公里", PlanKind.WEEK, "2026-11-01", "2026-11-07")
        val original = service.execute(batch(Mutation.Put(plan, 0)))
        service.execute(batch(Mutation.Progress("plan", "2026-11-01", true, 1)))
        assertEquals(2L, db.dao().plan("plan")!!.meta.version)
        assertTrue(runCatching { service.undo(original.batch.id, expectedEpoch = epoch) }.isFailure)
        val noOp = service.execute(batch(Mutation.Progress("plan", "2026-11-01", true, 2)))
        assertTrue(noOp.events.isEmpty())
        assertEquals(2L, db.dao().plan("plan")!!.meta.version)
    }

    @Test fun historicalQuotaKeepsItsOwnRuleWhenLateExpenseArrives() = runBlocking {
        val yesterday = RecordService(db, settings, gate, json, Clock.fixed(Instant.parse("2026-10-31T04:00:00Z"), clock.zone))
        val quota = Quota(newMeta(epoch, id = "quota", now = clock.millis()), "day", 2500, "[\"伙食\"]", false)
        yesterday.execute(batch(Mutation.Put(quota, 0)))
        val current = db.dao().quota()!!
        service.execute(batch(Mutation.Put(current.copy(limitCents = 3000), current.meta.version)))
        service.execute(batch(Mutation.Put(expense("late", 2800, "2026-10-31"), 0)))
        assertEquals(300L, service.quotaStatus(LocalDate.parse("2026-10-31")).over)
        assertEquals(3000L, service.quotaStatus(LocalDate.parse("2026-11-01")).remaining)
        assertEquals(2, db.dao().allQuotaRevisions().size)
    }

    @Test fun oldDraftRevisionCannotReappearAfterDismissal() = runBlocking {
        val draft = NoteDraft("draft", null, 0, epoch, "", "正文", true, 0xFFF2EDDC, 2, clock.millis())
        assertTrue(service.saveDraft(draft))
        assertFalse(service.saveDraft(draft.copy(revision = 1, body = "旧正文")))
        service.dismissDraft(draft.id, 2)
        assertFalse(service.saveDraft(draft.copy(revision = 3, body = "晚到的正文")))
        assertTrue(db.dao().draft(draft.id)!!.dismissed)
    }

    @Test fun forgottenMemoryIsErasedAndCannotRegenerateFromSameEvidence() = runBlocking {
        val message = Message(newMeta(epoch, id = "message", now = clock.millis()), "user", "我习惯早起", null)
        service.execute(batch(Mutation.Put(message, 0)))
        val memory = Memory(newMeta(epoch, id = "memory", now = clock.millis()), "习惯早起", MemoryKind.FACT)
        val evidence = listOf(MemoryEvidence("memory", "message", "message", 1, "message"))
        service.execute(batch(Mutation.Remember(memory, evidence, 0)))
        assertTrue(db.dao().allHistory().none { (it.beforeJson.orEmpty() + it.afterJson.orEmpty()).contains("习惯早起") })
        service.execute(batch(Mutation.Forget("memory", 1)))
        assertEquals("", db.dao().memory("memory")!!.content)
        val paraphrase = memory.copy(meta = memory.meta.copy(id = "new-memory"), content = "每天起得很早")
        assertTrue(runCatching { service.execute(batch(Mutation.Remember(paraphrase, evidence, 0))) }.isFailure)
    }

    @Test fun restoredEpochRejectsOldEditorEvenIfVersionWouldMatch() = runBlocking {
        service.execute(batch(Mutation.Put(expense("a", 200), 0)))
        val current = db.dao().ledger("a")!!
        db.dao().put(db.dao().state().copy(epoch = "new-epoch"))
        val stale = MutationBatch("stale", "new-epoch", listOf(Mutation.Put(current.copy(cents = 900), 1)))
        assertTrue(runCatching { service.execute(stale) }.isFailure)
        assertEquals(200L, db.dao().ledger("a")!!.cents)
    }
}
