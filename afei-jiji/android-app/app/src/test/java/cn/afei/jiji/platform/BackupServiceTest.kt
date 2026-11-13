package cn.afei.jiji.platform

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.*
import cn.afei.jiji.domain.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.*
import java.util.Base64
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class) @Config(sdk = [35], application = Application::class)
class BackupServiceTest {
    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var settings: SettingsStore
    private lateinit var records: RecordService
    private val gate = WriteGate()
    private val privacy = MemoryPrivacy()
    private val json = Json { encodeDefaults = true; classDiscriminator = "recordType" }
    private val clock = Clock.fixed(Instant.parse("2026-11-01T04:00:00Z"), ZoneId.of("Asia/Shanghai"))
    private val epoch = "test-epoch"
    private fun backup(g: WriteGate = gate, checkpoints: RestoreCheckpoints = RestoreCheckpoints { }): BackupService = BackupService(context, db, settings, g, json, clock, privacy, checkpoints)
    @Before fun setup() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        File(context.noBackupFilesDir, "restore").deleteRecursively()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        db.dao().initialize(AppMeta(epoch = epoch)); gate.ready()
        settings = SettingsStore(context, json, db, gate)
        records = RecordService(db, settings, gate, json, clock, privacy)
    }
    @After fun close() { db.close() }
    private fun file(name: String) = File(context.cacheDir, name)
    private suspend fun add(id: String, cents: Long) { val entry = LedgerEntry(newMeta(db.dao().state().epoch, id = id, now = clock.millis()), LedgerType.EXPENSE, cents, "伙食", id, "2026-11-01", zoneId = clock.zone.id); records.execute(MutationBatch("add-$id", entry.meta.epoch, listOf(Mutation.Put(entry, 0)))) }
    private suspend fun source(): Uri {
        add("original", 1200)
        val uri = Uri.fromFile(file("source.zip")); backup().export(uri)
        add("later", 200)
        return uri
    }

    @Test fun balanceCalibrationAndLedgerRestoreTogetherWithoutReplayingFeedback() = runBlocking {
        add("before-calibration", 5000)
        val account = BalanceAccount(newMeta(epoch, id = "balance", now = clock.millis()), 10000, 0)
        records.execute(MutationBatch("calibrate", epoch, listOf(Mutation.Put(account, 0))))
        add("after-calibration", 2000)
        assertEquals(8000L, db.dao().currentBalance()!!.cents)
        val uri = Uri.fromFile(file("balance.zip")); backup().export(uri)
        add("not-in-backup", 1000)
        val service = backup(); val preview = service.preview(uri); service.restore(preview.id, includeMemories = true)
        assertEquals(8000L, db.dao().currentBalance()!!.cents)
        assertEquals(db.dao().state().epoch, db.dao().balanceAccount()!!.meta.epoch)
        assertEquals(2, db.dao().allLedger().size)
    }

    @Test fun invalidAndTruncatedBackupNeverChangesTheDatabase() = runBlocking {
        val source = source()
        val original = File(source.path!!).readBytes()
        file("broken.zip").writeBytes(original.copyOf(original.size / 2))
        assertTrue(runCatching { backup().preview(Uri.fromFile(file("broken.zip"))) }.isFailure)
        assertEquals(2, db.dao().allLedger().size)
        assertEquals(epoch, db.dao().state().epoch)
    }
    @Test fun snapshotWithoutDurableMarkerLeavesOriginalDataOnFailure() = runBlocking {
        val uri = source()
        val service = backup(checkpoints = RestoreCheckpoints { if (it == "snapshots_written") error("injected interruption") })
        val preview = service.preview(uri)
        assertTrue(runCatching { service.restore(preview.id, false) }.isFailure)
        backup().recoverBeforeOpening()
        assertEquals(2, db.dao().allLedger().size)
        assertEquals(epoch, db.dao().state().epoch)
    }
    private suspend fun interruptAndRecover(stage: String) {
        val uri = source()
        val service = backup(checkpoints = RestoreCheckpoints { if (it == stage) error("injected interruption") })
        val preview = service.preview(uri)
        assertTrue(runCatching { service.restore(preview.id, false) }.isFailure)
        assertFalse(gate.ready.value)
        val freshGate = WriteGate()
        backup(freshGate).recoverBeforeOpening()
        freshGate.ready()
        assertEquals(listOf("original"), db.dao().allLedger().map { it.meta.id })
        assertNotEquals(epoch, db.dao().state().epoch)
        assertEquals(1, db.dao().allHistory().count { it.targetType == "backup" })
        backup(freshGate).recoverBeforeOpening()
        assertEquals(1, db.dao().allHistory().count { it.targetType == "backup" })
    }
    @Test fun restartCompletesAfterMarkerBeforeDatabase() = runBlocking { interruptAndRecover("marker_written") }
    @Test fun restartCompletesAfterDatabaseBeforeSettings() = runBlocking { interruptAndRecover("database_replaced") }
    @Test fun restartCompletesAfterSettingsBeforePoint() = runBlocking { interruptAndRecover("settings_replaced") }
    @Test fun restartCompletesAfterPointBeforeMarkerRemoval() = runBlocking { interruptAndRecover("point_written") }

    @Test fun restoreCanBeUndoneOnlyBeforeSubsequentWritesOrSettingsChanges() = runBlocking {
        val uri = source(); val service = backup(); val preview = service.preview(uri)
        service.restore(preview.id, false)
        assertEquals(1, db.dao().allLedger().size)
        service.undoRestore()
        assertEquals(2, db.dao().allLedger().size)
        val again = service.preview(uri); service.restore(again.id, false)
        settings.update { it.copy(defaultPage = "plan") }
        assertTrue(runCatching { service.undoRestore() }.isFailure)
        assertEquals(1, db.dao().allLedger().size)
    }

    @Test fun forgetCleansPrivateRestoreCopiesAndOldBackupCannotBringMemoryBack() = runBlocking {
        val memory = Memory(newMeta(epoch, id = "memory", now = clock.millis()), "喜欢早晨散步", MemoryKind.FACT)
        records.execute(MutationBatch("remember", epoch, listOf(Mutation.Remember(memory, listOf(MemoryEvidence("memory", "manual", "attestation", 1, "memory")), 0))))
        val service = backup(); val uri = Uri.fromFile(file("before-forget.zip")); service.export(uri)
        val preview = service.preview(uri); service.restore(preview.id, true)
        val current = db.dao().memory("memory")!!
        records.execute(MutationBatch("forget", current.meta.epoch, listOf(Mutation.Forget(current.meta.id, current.meta.version))))
        File(context.noBackupFilesDir, "restore").listFiles().orEmpty().filter { it.name.startsWith("before-") }.forEach { assertFalse(it.readText().contains("喜欢早晨散步")) }
        val old = service.preview(uri); service.restore(old.id, true)
        assertTrue(db.dao().allMemories().all { it.content.isBlank() })
        assertTrue(db.dao().exclusions().isNotEmpty())
    }

    @Test fun aLegitimateArchiveOverTwentyMegabytesRoundTrips() = runBlocking {
        val random = Random(20261101)
        repeat(400) { index ->
            val text = Base64.getEncoder().encodeToString(random.nextBytes(60_000))
            db.dao().put(Message(newMeta(epoch, id = "m$index", now = clock.millis() + index).copy(version = 1), "assistant", text, null))
        }
        val service = backup(); val target = file("large-valid.zip")
        service.export(Uri.fromFile(target))
        assertTrue("archive must really exceed 20 MiB", target.length() > 20 * 1024 * 1024)
        val preview = service.preview(Uri.fromFile(target))
        assertEquals(400, preview.counts["聊天"])
        service.restore(preview.id, false)
        assertEquals(400, db.dao().allMessages().size)
        assertEquals(80_000, db.dao().allMessages().first().text.length)
    }
}
