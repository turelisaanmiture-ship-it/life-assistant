package cn.afei.jiji.domain

import android.app.Application
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.SettingsStore
import kotlinx.coroutines.*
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

@RunWith(RobolectricTestRunner::class) @Config(sdk = [35], application = Application::class)
class BalanceServiceTest {
    private lateinit var db: AppDatabase
    private lateinit var service: RecordService
    private val epoch = "balance-test"
    private val clock = Clock.fixed(Instant.parse("2026-11-13T04:00:00Z"), ZoneId.of("Asia/Shanghai"))
    private val json = Json { encodeDefaults = true; classDiscriminator = "recordType" }
    @Before fun setup() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val gate = WriteGate()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        db.dao().initialize(AppMeta(epoch = epoch)); gate.ready()
        service = RecordService(db, SettingsStore(context, json, db, gate), gate, json, clock)
    }
    @After fun close() { db.close() }
    private suspend fun execute(vararg changes: Mutation, id: String = UUID.randomUUID().toString()) = service.execute(MutationBatch(id, epoch, changes.toList()))
    private suspend fun calibrate(cents: Long): Receipt {
        val old = db.dao().balanceAccount()
        val account = old?.copy(calibratedCents = cents, meta = old.meta.copy(deletedAt = null)) ?: BalanceAccount(newMeta(epoch, id = "balance", now = clock.millis()), cents, 0)
        return execute(Mutation.Put(account, account.meta.version))
    }
    private fun entry(id: String, cents: Long, type: LedgerType = LedgerType.EXPENSE, day: String = "2026-11-13") = LedgerEntry(newMeta(epoch, id = id, now = clock.millis()), type, cents, "伙食", id, day, zoneId = clock.zone.id)
    private suspend fun amount() = db.dao().currentBalance()!!.cents

    @Test fun firstInstallHasNoInventedBalanceAndCalibrationIncludesExistingEntriesOnce() = runBlocking {
        assertNull(amount())
        execute(Mutation.Put(entry("old", 5000), 0))
        assertNull(amount())
        calibrate(10000)
        assertEquals(10000L, amount())
        assertEquals(-5000L, db.dao().balanceAccount()!!.baselineNetCents)
        execute(Mutation.Put(entry("new", 10), 0))
        assertEquals(9990L, amount())
    }
    @Test fun centsRefundsTransfersAndBackdatedEntriesUpdateTheSameCurrentBalance() = runBlocking {
        calibrate(10000)
        execute(Mutation.Put(entry("expense", 10, day = "2020-01-01"), 0), Mutation.Put(entry("income", 10000, LedgerType.INCOME), 0),
            Mutation.Put(entry("refund", 5, LedgerType.REFUND), 0), Mutation.Put(entry("internal", 999999, LedgerType.TRANSFER), 0))
        assertEquals(19995L, amount())
        db.dao().queryTotals("2020-01-01", "2020-01-01", "", "%", "")
        assertEquals(19995L, amount())
    }
    @Test fun editingDeletingRestoringAndUndoingUseTheCurrentLedgerDelta() = runBlocking {
        calibrate(10000)
        val created = execute(Mutation.Put(entry("lunch", 2000), 0))
        val original = db.dao().ledger("lunch")!!
        execute(Mutation.Put(original.copy(cents = 3500), original.meta.version))
        assertEquals(6500L, amount())
        val edited = db.dao().ledger("lunch")!!
        val removed = execute(Mutation.Delete("ledger", "lunch", edited.meta.version))
        assertEquals(10000L, amount())
        service.undo(removed.batch.id, expectedEpoch = epoch)
        assertEquals(6500L, amount())
        assertTrue(runCatching { service.undo(created.batch.id, expectedEpoch = epoch) }.isFailure)
        assertEquals(6500L, amount())
    }
    @Test fun zeroNegativeAndRecalibrationArePersistedWithoutCreatingIncome() = runBlocking {
        calibrate(0)
        execute(Mutation.Put(entry("spend", 100), 0))
        assertEquals(-100L, amount())
        val revision = calibrate(20000)
        execute(Mutation.Put(entry("later", 50), 0))
        assertEquals(19950L, amount())
        service.undo(revision.batch.id, expectedEpoch = epoch)
        assertEquals(-150L, amount())
        assertEquals(0L, db.dao().queryTotals("0001-01-01", "9999-12-31", "", "%", "").income)
    }
    @Test fun undoingFirstCalibrationAllowsAnotherCalibration() = runBlocking {
        val first = calibrate(500)
        service.undo(first.batch.id, expectedEpoch = epoch)
        assertNull(amount())
        calibrate(700)
        assertEquals(700L, amount())
    }
    @Test fun staleCalibrationCannotOverwriteANewerValueAndReplayDoesNotReapplyIt() = runBlocking {
        calibrate(100)
        val old = db.dao().balanceAccount()!!
        val command = MutationBatch("calibration-command", epoch, listOf(Mutation.Put(old.copy(calibratedCents = 200), old.meta.version)))
        service.execute(command)
        execute(Mutation.Put(entry("after", 10), 0))
        service.execute(command)
        assertEquals(190L, amount())
        assertTrue(runCatching { execute(Mutation.Put(old.copy(calibratedCents = 500), old.meta.version)) }.isFailure)
        assertEquals(190L, amount())
    }
    @Test fun moneyFeedbackOccursOnlyForNewCommittedRecordsAndNeverForReplayOrFailure() = runBlocking {
        val observed = mutableListOf<LedgerMoneyEvent>()
        val job = launch(Dispatchers.Unconfined) { service.ledgerMoneyEvents.collect { observed += it } }
        try {
            calibrate(10000)
            val record = entry("new", 5000)
            val batch = MutationBatch("once", epoch, listOf(Mutation.Put(record, 0)))
            service.execute(batch); service.execute(batch)
            assertEquals(listOf(5000L), observed.map { it.cents })
            val current = db.dao().ledger("new")!!
            execute(Mutation.Put(current.copy(cents = 6000), current.meta.version))
            val latest = db.dao().ledger("new")!!
            val removed = execute(Mutation.Delete("ledger", latest.meta.id, latest.meta.version))
            service.undo(removed.batch.id, expectedEpoch = epoch)
            execute(Mutation.Put(entry("transfer", 100, LedgerType.TRANSFER), 0))
            assertTrue(runCatching { execute(Mutation.Put(entry("rolled-back", 100), 0), Mutation.Put(entry("invalid", 0), 0)) }.isFailure)
            assertNull(db.dao().ledger("rolled-back"))
            assertEquals(1, observed.size)
            execute(Mutation.Put(entry("income", 10001, LedgerType.INCOME), 0), Mutation.Put(entry("refund", 20, LedgerType.REFUND), 0))
            assertEquals(listOf(LedgerType.EXPENSE, LedgerType.INCOME, LedgerType.REFUND), observed.map { it.type })
        } finally { job.cancelAndJoin() }
    }
    @Test fun moneyTiersUseEachRecordsAmountAtEveryBoundary() {
        val values = mapOf(1L to 1, 999L to 1, 1000L to 1, 1001L to 2, 4999L to 2, 5000L to 3, 9999L to 3, 10000L to 4, 10001L to 6)
        values.forEach { (amount, count) -> assertEquals(count, BalanceRules.flyingNotes(amount)) }
        assertEquals(0L, BalanceRules.parse("0.00")); assertEquals(-101L, BalanceRules.parse("-1.01"))
        for (bad in listOf("", "1.001", "1e3", "NaN", "9,000", "10000000000")) assertTrue(runCatching { BalanceRules.parse(bad) }.isFailure)
    }
}
