package cn.afei.jiji.platform

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.SettingsStore
import cn.afei.jiji.domain.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class) @Config(sdk = [35], application = Application::class)
class PersistenceTest {
    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var settings: SettingsStore
    private lateinit var records: RecordService
    private val gate = WriteGate()
    private val privacy = MemoryPrivacy()
    private val json = Json { encodeDefaults = true; classDiscriminator = "recordType" }
    private val clock = Clock.fixed(Instant.parse("2026-11-01T04:00:00Z"), ZoneId.of("Asia/Shanghai"))
    private val name = "afei-persistence-test.db"
    private fun open(): AppDatabase = Room.databaseBuilder(context, AppDatabase::class.java, name)
        .setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO)
        .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING).build()
    private fun bind() {
        settings = SettingsStore(context, json, db, gate)
        records = RecordService(db, settings, gate, json, clock, privacy)
    }
    @Before fun setup() = runBlocking {
        context = ApplicationProvider.getApplicationContext(); context.deleteDatabase(name)
        db = open(); db.dao().initialize(AppMeta(epoch = "disk-epoch")); gate.ready(); bind()
    }
    @After fun close() { if (::db.isInitialized) db.close(); context.deleteDatabase(name) }
    private suspend fun add(id: String) {
        val record = LedgerEntry(newMeta("disk-epoch", id = id, now = clock.millis()), LedgerType.EXPENSE, 30, "伙食", id, "2026-11-01", zoneId = clock.zone.id)
        records.execute(MutationBatch("add-$id", "disk-epoch", listOf(Mutation.Put(record, 0))))
    }
    @Test fun reopeningTheActualDatabaseKeepsIdentityRecordsDraftsAndReceipts() = runBlocking {
        add("first")
        records.saveDraft(NoteDraft("draft", null, 0, "disk-epoch", "", "尚未收起的字条", true, 0xFFF2EDDC, 3, clock.millis()))
        db.close(); assertTrue(context.getDatabasePath(name).length() > 0)
        db = open(); bind()
        db.dao().initialize(AppMeta(epoch = "must-not-replace"))
        assertEquals("disk-epoch", db.dao().state().epoch)
        assertEquals(30L, db.dao().ledger("first")!!.cents)
        assertEquals(3L, db.dao().draft("draft")!!.revision)
        assertEquals("尚未收起的字条", db.dao().draft("draft")!!.body)
        assertNotNull(db.dao().batch("add-first"))
        assertEquals(1, db.dao().allHistory().size)
    }
    @Test fun consistentWalSnapshotAllowsANewWriteAndExcludesThatLaterWrite() = runBlocking {
        add("first")
        val established = CountDownLatch(1); val release = CountDownLatch(1)
        val backup = BackupService(context, db, settings, gate, json, clock, privacy, RestoreCheckpoints { stage ->
            if (stage == "read_snapshot_established") { established.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
        })
        val capture = async(Dispatchers.IO) { backup.capture() }
        assertTrue(withContext(Dispatchers.IO) { established.await(5, TimeUnit.SECONDS) })
        try { withTimeout(3000) { add("later") } } finally { release.countDown() }
        val snapshot = capture.await()
        assertEquals(listOf("first"), snapshot.ledger.map { it.meta.id })
        assertEquals(listOf("first"), snapshot.history.map { it.targetId })
        assertEquals(2, db.dao().allLedger().size)
        assertEquals(1L, snapshot.sequence)
    }
}
