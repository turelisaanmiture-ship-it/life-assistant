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

    @Test fun profileCorrectionsReuseIdentityAndReplaceEvidenceWhileRepeatedFactsDoNotMultiply() = runBlocking {
        val memories = MemoryService(service, json, clock)
        memories.correct(null, "我现在跑外卖", MemoryKind.FACT, "occupation")
        val first = db.dao().memoryBySlot("occupation")!!
        val firstEvidence = db.dao().evidence(first.meta.id).single()
        memories.correct(null, "已经不跑外卖，现在做仓管", MemoryKind.FACT, "occupation")
        val updated = db.dao().memoryBySlot("occupation")!!
        assertEquals(first.meta.id, updated.meta.id); assertEquals(2L, updated.meta.version)
        assertEquals(1, db.dao().allMemories().size)
        assertNotEquals(firstEvidence.sourceId, db.dao().evidence(updated.meta.id).single().sourceId)
        memories.correct(null, "不吃香菜", MemoryKind.FACT)
        memories.correct(null, " 不吃香菜 ", MemoryKind.FACT)
        assertEquals(2, db.dao().allMemories().size)
        assertTrue(db.dao().allHistory().none { it.summary.contains("跑外卖") || it.beforeJson.orEmpty().contains("跑外卖") || it.afterJson.orEmpty().contains("仓管") })
    }
    @Test fun identicalTextInDifferentProfileFieldsDoesNotMergeTheirMeanings() = runBlocking {
        val memories = MemoryService(service, json, clock)
        memories.correct(null, "武汉", MemoryKind.FACT, "name")
        memories.correct(null, "武汉", MemoryKind.FACT, "home_city")
        assertEquals(2, db.dao().allMemories().size)
        assertNotEquals(db.dao().memoryBySlot("name")!!.meta.id, db.dao().memoryBySlot("home_city")!!.meta.id)
    }
    @Test fun staleProfileEditsAndTwoConcurrentSlotCreationsCannotOverwriteAnotherFact() = runBlocking {
        val memories = MemoryService(service, json, clock)
        val a = Memory(newMeta(epoch, id = "slot-a", now = clock.millis()), "叫我阿晟", MemoryKind.FACT, slot = "name")
        val b = a.copy(meta = newMeta(epoch, id = "slot-b", now = clock.millis()), content = "另一个称呼")
        val first = memories.prepare(a, listOf(MemoryEvidence(a.meta.id, "manual", "a", 1, "memory")))
        val second = memories.prepare(b, listOf(MemoryEvidence(b.meta.id, "manual", "b", 1, "memory")))
        service.execute(batch(first))
        assertTrue(runCatching { service.execute(batch(second, id = "stale-create")) }.isFailure)
        assertNull(db.dao().batch("stale-create")); assertEquals(1, db.dao().allMemories().size)
        val old = db.dao().memory(a.meta.id)!!
        memories.correct(old, "现在叫我小晟", MemoryKind.FACT)
        assertTrue(runCatching { memories.correct(old, "过期编辑", MemoryKind.FACT) }.isFailure)
        assertEquals("现在叫我小晟", db.dao().memoryBySlot("name")!!.content)
    }
    @Test fun forgettingAProfileSlotDoesNotPreventANewExplicitFactAndOldEvidenceStaysExcluded() = runBlocking {
        val memories = MemoryService(service, json, clock)
        memories.correct(null, "目前住杭州", MemoryKind.FACT, "home_city")
        val old = db.dao().memoryBySlot("home_city")!!
        val oldEvidence = db.dao().evidence(old.meta.id)
        memories.forget(old)
        assertNull(db.dao().memoryBySlot("home_city"))
        memories.correct(null, "目前住苏州", MemoryKind.FACT, "home_city")
        assertEquals("目前住苏州", db.dao().memoryBySlot("home_city")!!.content)
        assertTrue(runCatching { service.execute(batch(Mutation.Remember(old.copy(meta = newMeta(epoch, id = "replay", now = clock.millis())), oldEvidence, 0))) }.isFailure)
        assertEquals("", db.dao().memory(old.meta.id)!!.content)
    }

    @Test fun receiptPreventsDuplicateWrites() = runBlocking {
        val command = batch(Mutation.Put(expense("a", 200), 0), Mutation.Put(expense("b", 1200), 0), id = "same")
        val first = service.execute(command)
        val repeated = service.execute(command)
        assertEquals(first.batch.id, repeated.batch.id)
        assertEquals(2, db.dao().allLedger().size)
        assertEquals(2, db.dao().allHistory().size)
    }
    @Test fun globalSearchFindsRelatedModulesAndExcludesDeletedRows() = runBlocking {
        val ledger = expense("rent-ledger", 100000).copy(note = "房租支出")
        val plan = Plan(newMeta(epoch, id = "rent-plan"), "交房租计划", PlanKind.DAY, "2026-11-01", "2026-11-01")
        val note = Note(newMeta(epoch, id = "rent-note"), "房租字条", "房东账号", false)
        service.execute(batch(Mutation.Put(ledger, 0), Mutation.Put(plan, 0), Mutation.Put(note, 0)))
        suspend fun hits(): List<SearchHit> {
            val page = db.dao().searchPages("%房租%", "2026-11-01").load(androidx.paging.PagingSource.LoadParams.Refresh<Int>(null, 30, false))
            return (page as androidx.paging.PagingSource.LoadResult.Page<Int, SearchHit>).data
        }
        assertEquals(setOf("ledger", "plan", "note"), hits().map { it.kind }.toSet())
        for (query in listOf("%2026-11-01%", "%1000.00%")) {
            val page = db.dao().searchPages(query, "2026-11-01").load(androidx.paging.PagingSource.LoadParams.Refresh<Int>(null, 30, false)) as androidx.paging.PagingSource.LoadResult.Page<Int, SearchHit>
            assertTrue(page.data.any { it.id == "rent-ledger" })
        }
        service.execute(batch(Mutation.Delete("note", "rent-note", 1)))
        assertEquals(setOf("ledger", "plan"), hits().map { it.kind }.toSet())
    }
    @Test fun temporaryPersonalFactsExpireWithoutDeletingTheUnderlyingMemory() = runBlocking {
        MemoryService(service, json, clock).correct(null, "这周上夜班", MemoryKind.FACT, validUntil = "2026-11-02")
        val tools = cn.afei.jiji.ai.AiTools(service, json, clock)
        assertTrue(tools.relevantMemories(settings.read(), LocalDate.parse("2026-11-01")).any { it.content == "这周上夜班" })
        assertTrue(tools.relevantMemories(settings.read(), LocalDate.parse("2026-11-03")).none { it.content == "这周上夜班" })
        assertEquals("这周上夜班", db.dao().allMemories().single().content)
    }
    @Test fun planAdjustmentsAndTheirRemindersAreAtomicAndUndoRestoresTheSchedule() = runBlocking {
        val plan = Plan(newMeta(epoch, id = "daily", now = clock.millis()), "喝水", PlanKind.DAILY, "2026-11-01", clock = "16:00")
        service.execute(batch(Mutation.Put(plan, 0), id = "daily-create"))
        val original = db.dao().plan("daily")!!
        val paused = service.execute(batch(Mutation.Schedule("daily", "pause", "2026-11-01", "2026-11-07", expectedVersion = 1), id = "daily-pause"))
        assertEquals(2L, db.dao().plan("daily")!!.meta.version)
        assertTrue(db.dao().pendingReminders().filter { it.objectId == "daily" }.all { it.day == "2026-11-08" })
        assertEquals("paused", PlanSchedule(db.dao().plan("daily")!!).timing(LocalDate.parse("2026-11-03")).state)
        service.undo(paused.batch.id, expectedEpoch = epoch)
        assertEquals(original.adjustmentsJson, db.dao().plan("daily")!!.adjustmentsJson)
        assertTrue(db.dao().pendingReminders().filter { it.objectId == "daily" }.all { it.day == "2026-11-01" })
    }
    @Test fun movedDailyOccurrencesRetainSeparateProgressAndStaleScheduleEditsCannotOverwriteThem() = runBlocking {
        val plan = Plan(newMeta(epoch, id = "daily", now = clock.millis()), "喝水", PlanKind.DAILY, "2026-10-31", clock = "16:00")
        service.execute(batch(Mutation.Put(plan, 0)))
        service.execute(batch(Mutation.Schedule("daily", "move", "2026-10-31", targetDay = "2026-11-01", expectedVersion = 1)))
        assertEquals(2, db.dao().pendingReminders().count { it.objectId == "daily" })
        service.execute(batch(Mutation.Progress("daily", "2026-10-31", true, 2)))
        val rows = sortedPlans(listOf(db.dao().plan("daily")!!), db.dao().allProgress(), emptyList(), LocalDate.parse("2026-11-01"))
        assertEquals(2, rows.size); assertEquals(1, rows.count { it.done })
        assertTrue(runCatching { service.execute(batch(Mutation.Schedule("daily", "skip", "2026-11-01", expectedVersion = 2))) }.isFailure)
        assertEquals(1, db.dao().pendingReminders().count { it.objectId == "daily" })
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

    @Test fun newNoteAndItsDraftCompletionShareOneIdempotentTransaction() = runBlocking {
        val draft = NoteDraft("new-note", null, 0, epoch, "", "需要保留的正文", true, 0xFFF2EDDC, 2, clock.millis())
        service.saveDraft(draft)
        val note = Note(newMeta(epoch, id = "stable-note", now = clock.millis()), "需要保留的正文", draft.body)
        val command = MutationBatch("note:new-note:2", epoch, listOf(Mutation.Put(note, 0)), completedDrafts = listOf(DraftCompletion(draft.id, 2, epoch)))
        service.execute(command)
        assertTrue(db.dao().draft(draft.id)!!.dismissed)
        service.execute(command)
        assertEquals(1, db.dao().allNotes().size)
        assertEquals(1, db.dao().allHistory().size)
        assertFalse(service.saveDraft(draft.copy(revision = 3, body = "晚到的旧输入")))
    }

    @Test fun invalidNoteDoesNotConsumeTheDraft() = runBlocking {
        val draft = NoteDraft("new-note", null, 0, epoch, "", "草稿正文", true, 0xFFF2EDDC, 2, clock.millis())
        service.saveDraft(draft)
        val invalid = Note(newMeta(epoch, id = "stable-note", now = clock.millis()), "标题", "")
        val command = MutationBatch("invalid-note", epoch, listOf(Mutation.Put(invalid, 0)), completedDrafts = listOf(DraftCompletion(draft.id, 2, epoch)))
        assertTrue(runCatching { service.execute(command) }.isFailure)
        assertFalse(db.dao().draft(draft.id)!!.dismissed)
        assertTrue(db.dao().allNotes().isEmpty())
    }

    @Test fun anOldSettingsCallbackCannotCrossADataRestore() = runBlocking {
        db.dao().put(db.dao().state().copy(epoch = "restored-epoch"))
        assertTrue(runCatching { settings.update(expectedEpoch = epoch) { it.copy(chatDraft = "恢复前排队的输入") } }.isFailure)
        assertEquals("", settings.read().chatDraft)
    }

    @Test fun exactAmountTextCanBeSearchedWithoutChangingTheStoredCents() = runBlocking {
        service.execute(batch(Mutation.Put(expense("lunch", 2000), 0), Mutation.Put(expense("bus", 200), 0)))
        val page = db.dao().ledgerPages("2026-11-01", "2026-11-30", "", "%20.00%")
        val result = page.load(androidx.paging.PagingSource.LoadParams.Refresh(key = null, loadSize = 50, placeholdersEnabled = false))
        val rows = (result as androidx.paging.PagingSource.LoadResult.Page<Int, LedgerEntry>).data
        assertEquals(listOf("lunch"), rows.map { it.meta.id })
        assertEquals(2000L, rows.single().cents)
    }

    @Test fun deletedRecordIsNotMistakenForAnUntouchedCreationDuringUndo() = runBlocking {
        val added = service.execute(batch(Mutation.Put(expense("a", 200), 0)))
        service.execute(batch(Mutation.Delete("ledger", "a", 1)))
        assertTrue(runCatching { service.undo(added.batch.id, expectedEpoch = epoch) }.exceptionOrNull() is RecordConflict)
    }

    @Test fun planRestorePreservesIdentityAndDailyProgressWithIncreasingParentVersion() = runBlocking {
        val plan = Plan(newMeta(epoch, id = "daily", now = clock.millis()), "散步", PlanKind.DAILY, "2026-11-01", "2026-11-30")
        service.execute(batch(Mutation.Put(plan, 0)))
        service.execute(batch(Mutation.Progress("daily", "2026-11-01", true, 1)))
        service.execute(batch(Mutation.Delete("plan", "daily", 2)))
        service.execute(batch(Mutation.Restore("plan", "daily", 3)))
        assertEquals(4L, db.dao().plan("daily")!!.meta.version)
        assertEquals(plan.meta.createdAt, db.dao().plan("daily")!!.meta.createdAt)
        assertTrue(db.dao().progress("daily", "2026-11-01")!!.done)
    }

    @Test fun refundTransferAndReminderSettingsDoNotDistortQuota() = runBlocking {
        service.execute(batch(Mutation.Put(Quota(newMeta(epoch, id = "quota", now = clock.millis()), "day", 2500, "[]", true), 0)))
        service.execute(batch(Mutation.Put(expense("meal", 2800), 0), Mutation.Put(expense("refund", 1000).copy(type = LedgerType.REFUND), 0), Mutation.Put(expense("transfer", 5000).copy(type = LedgerType.TRANSFER), 0)))
        assertEquals(300L, service.quotaStatus(LocalDate.parse("2026-11-01")).over)
        val quota = db.dao().quota()!!
        service.execute(batch(Mutation.Put(quota.copy(remind = false), quota.meta.version)))
        assertEquals(2800L, service.quotaStatus(LocalDate.parse("2026-11-01")).used)
        assertEquals(300L, service.quotaStatus(LocalDate.parse("2026-11-01")).over)
    }

    @Test fun aQuotaCanBeConfiguredAgainAfterUndoingItsCreation() = runBlocking {
        val created = service.execute(batch(Mutation.Put(Quota(newMeta(epoch, id = "quota", now = clock.millis()), "day", 2500, "[]", false), 0)))
        service.undo(created.batch.id, expectedEpoch = epoch)
        val quota = db.dao().quota()!!
        service.execute(batch(Mutation.Put(quota.copy(meta = quota.meta.copy(deletedAt = null), limitCents = 3000), quota.meta.version)))
        assertNull(db.dao().quota()!!.meta.deletedAt)
        assertEquals(3000L, service.quotaStatus(LocalDate.parse("2026-11-01")).remaining)
    }

    @Test fun observationsInvalidateOnNewEvidenceAndAssistantRepliesCannotProveFacts() = runBlocking {
        service.execute(batch(Mutation.Put(expense("a", 200), 0)))
        val memory = Memory(newMeta(epoch, id = "observation", now = clock.millis()), "这个窗口记了一笔", MemoryKind.OBSERVATION, windowStart = "2026-11-01", windowEnd = "2026-11-01")
        service.execute(batch(Mutation.Remember(memory, listOf(MemoryEvidence("observation", "ledger", "a", 1, "ledger")), 0, db.dao().state().writeSerial)))
        service.execute(batch(Mutation.Put(expense("b", 200), 0)))
        assertFalse(db.dao().memory("observation")!!.valid)
        service.execute(batch(Mutation.Put(Message(newMeta(epoch, id = "assistant", now = clock.millis()), "assistant", "你喜欢跑步", null), 0)))
        val fake = Memory(newMeta(epoch, id = "fake", now = clock.millis()), "喜欢跑步", MemoryKind.FACT)
        assertTrue(runCatching { service.execute(batch(Mutation.Remember(fake, listOf(MemoryEvidence("fake", "message", "assistant", 1, "message")), 0))) }.isFailure)
    }

    @Test fun aNewRecordAfterAQueryPreventsSavingAnAlreadyStaleObservation() = runBlocking {
        service.execute(batch(Mutation.Put(expense("a", 200), 0)))
        val serial = db.dao().state().writeSerial
        service.execute(batch(Mutation.Put(expense("b", 200), 0)))
        val observation = Memory(newMeta(epoch, id = "stale", now = clock.millis()), "今天只有一笔记录", MemoryKind.OBSERVATION, windowStart = "2026-11-01", windowEnd = "2026-11-01")
        val command = Mutation.Remember(observation, listOf(MemoryEvidence("stale", "ledger", "a", 1, "ledger")), 0, serial)
        assertTrue(runCatching { service.execute(batch(command)) }.isFailure)
        assertNull(db.dao().memory("stale"))
    }

    @Test fun disablingMemoryInvalidatesAnInFlightFactAndPreservesExistingBusinessRecords() = runBlocking {
        settings.update { it.copy(memoryEnabled = true) }
        service.execute(batch(Mutation.Put(expense("meal", 2500), 0)))
        val conversations = cn.afei.jiji.ai.ConversationStore(db, gate, clock)
        val turn = conversations.create("我习惯早起")
        val memory = Memory(newMeta(epoch, id = "late-memory"), "我习惯早起", MemoryKind.FACT)
        val change = Mutation.Remember(memory, listOf(MemoryEvidence(memory.meta.id, "message", turn.userMessageId, 1, "message")), 0)
        settings.update { it.copy(memoryEnabled = false) }
        assertTrue(runCatching { service.execute(MutationBatch("late-memory", epoch, listOf(change), "AI", turn.id, generation = turn.generation)) }.isFailure)
        assertNull(db.dao().memory(memory.meta.id)); assertEquals(2500L, db.dao().ledger("meal")!!.cents)
    }
    @Test fun aFreshUserInstructionCanReassertAForgottenFactWithoutDependingOnClockOrder() = runBlocking {
        settings.update { it.copy(memoryEnabled = true) }
        val memory = Memory(newMeta(epoch, id = "old", now = clock.millis()), "习惯早起", MemoryKind.FACT)
        service.execute(batch(Mutation.Remember(memory, listOf(MemoryEvidence("old", "manual", "old-source", 1, "memory")), 0)))
        service.execute(batch(Mutation.Forget("old", 1)))
        val conversations = cn.afei.jiji.ai.ConversationStore(db, gate, clock)
        val turn = conversations.create("请重新记住我习惯早起")
        val renewed = memory.copy(meta = newMeta(epoch, id = "renewed", now = clock.millis()))
        service.execute(MutationBatch("reassert", epoch, listOf(Mutation.Remember(renewed, listOf(MemoryEvidence("renewed", "message", turn.userMessageId, 1, "message")), 0)), "AI", turn.id, generation = turn.generation))
        val saved = db.dao().memory("renewed")!!
        assertEquals("习惯早起", saved.content)
        assertEquals(db.dao().exclusions().map { it.id }, json.decodeFromString<List<String>>(saved.reassertedExclusionIdsJson))
        assertEquals(clock.millis(), saved.meta.updatedAt)
    }

    @Test fun explicitlyDiscardingAStaleDraftWorksWithoutErasingAnImportedNewDraft() = runBlocking {
        val old = NoteDraft("draft", null, 0, epoch, "", "旧输入", true, 0xFFF2EDDC, 2, clock.millis())
        service.saveDraft(old)
        db.dao().put(db.dao().state().copy(epoch = "restored"))
        service.discardDraft(old, "restored")
        assertTrue(db.dao().draft(old.id)!!.dismissed)
        db.dao().put(old.copy(epoch = "restored", body = "恢复后的另一份输入", revision = 1))
        service.discardDraft(old, "restored")
        assertFalse(db.dao().draft(old.id)!!.dismissed)
        assertEquals("恢复后的另一份输入", db.dao().draft(old.id)!!.body)
    }
    @Test fun anotherAiTurnCannotSilentlyAddAnExistingLedgerEntryButExplicitConfirmationCan() = runBlocking {
        val first = expense("original", 500)
        service.execute(batch(Mutation.Put(first, 0), id = "original-batch"))
        val conversations = cn.afei.jiji.ai.ConversationStore(db, gate, clock)
        val turn = conversations.create("又买了一次")
        val repeated = first.copy(meta = newMeta(epoch, "AI", "another-id", clock.millis()))
        val automatic = MutationBatch("auto:${turn.id}", epoch, listOf(Mutation.Put(repeated, 0)), "AI", turn.id, generation = turn.generation)
        assertTrue(runCatching { service.execute(automatic) }.isFailure)
        assertNull(db.dao().batch(automatic.id)); assertEquals(1, db.dao().allLedger().size)
        val confirmed = automatic.copy(id = "confirm:${turn.id}", confirmationId = turn.id)
        val receipt = service.execute(confirmed); assertEquals(receipt.batch.id, service.execute(confirmed).batch.id)
        assertEquals(2, db.dao().allLedger().size); assertEquals(2, db.dao().allHistory().size)
    }

}
