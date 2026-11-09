package cn.afei.jiji.platform

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import cn.afei.jiji.ai.AiTools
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
import java.io.File
import java.time.*

/** Synthetic program stress test; not a real-model or handset benchmark. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [35], application = Application::class)
class LongTermStressTest {
    @Test(timeout = 900_000) fun fiveYearsOfRecordsRemainSearchableExactIdempotentAndRestorable() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "afei-long-term-stress.db"
        context.deleteDatabase(name); File(context.noBackupFilesDir, "restore").deleteRecursively()
        val db = Room.databaseBuilder(context, AppDatabase::class.java, name).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        val archive = File(context.cacheDir, "five-year-stress.zip")
        val clock = Clock.fixed(Instant.parse("2026-11-01T04:00:00Z"), ZoneId.of("Asia/Shanghai"))
        val json = Json { encodeDefaults = true; classDiscriminator = "recordType" }
        val epoch = "stress"
        val gate = WriteGate(); val privacy = MemoryPrivacy()
        try {
            val dao = db.dao(); dao.initialize(AppMeta(epoch = epoch)); gate.ready()
            val settings = SettingsStore(context, json, db, gate)
            settings.update { AppSettings(contextMode = "balanced", memoryEnabled = true) }; dao.put(dao.state().copy(contextCutoffAt = 0))
            val records = RecordService(db, settings, gate, json, clock, privacy)
            val tools = AiTools(records, json, clock)
            val backup = BackupService(context, db, settings, gate, json, clock, privacy, RestoreCheckpoints { })
            val first = clock.millis() - 5L * 365 * 86_400_000
            val firstDay = Instant.ofEpochMilli(first).atZone(clock.zone).toLocalDate().toString()
            val until = "2026-11-01"
            fun meta(id: String, at: Long) = newMeta(epoch, id = id, now = at).copy(version = 1, createdZone = clock.zone.id, updatedZone = clock.zone.id)
            var started = System.nanoTime()
            db.writeTransaction {
                dao.upsertMessage(Message(meta("old-user", first), "user", "我在青石镇修过自行车，点菜不吃香菜", null))
                dao.upsertMemory(Memory(meta("old-diet", first), "点菜不吃香菜", MemoryKind.FACT))
                dao.put(MemoryEvidence("old-diet", "message", "old-user", 1, "memory"))
                repeat(100_000) { i ->
                    val at = first + (clock.millis() - first) * (i + 1) / 100_001
                    val day = Instant.ofEpochMilli(at).atZone(clock.zone).toLocalDate().toString()
                    val row = LedgerEntry(meta("ledger-$i", at), LedgerType.EXPENSE, 12_345, "生活", "日常支出$i", day, zoneId = clock.zone.id)
                    dao.put(row)
                    dao.upsertMessage(Message(meta("chat-$i", at), "user", "普通生活记录 historyitem$i", null))
                    dao.put(ChangeEvent("event-$i", "historical-$i", "用户", "ledger", "ledger", row.meta.id, "新增", "记录日常支出", null,
                        json.encodeToString(RecordSnapshot(row)), null, 1, at))
                    if (i < 20_000) {
                        val id = "memory-$i"
                        dao.upsertMemory(Memory(meta(id, at), "生活偏好 memoryitem$i", MemoryKind.FACT))
                        dao.put(MemoryEvidence(id, "manual", "manual-$i", 1, "memory"))
                    }
                }
            }
            val seedMs = (System.nanoTime() - started) / 1_000_000
            started = System.nanoTime(); RecallIndex.backfill(db); RecallIndex.backfill(db)
            val indexMs = (System.nanoTime() - started) / 1_000_000
            val turn = AiTurn("current", "current-user", "current-assistant", epoch, 0, until, clock.zone.id, clock.millis(), "querying")
            started = System.nanoTime()
            repeat(10) {
                assertTrue(tools.relevantMemories(settings.read(), LocalDate.parse(until), recallQuery = "香菜点菜怎么选").any { it.meta.id == "old-diet" })
                val found = json.parseToJsonElement(tools.userHistory(buildJsonObject { put("text", "青石镇自行车") }, settings.read(), turn)).jsonObject["records"]!!.jsonArray
                assertEquals("old-user", found.single().jsonObject["source_message_id"]!!.jsonPrimitive.content)
                assertEquals(1_234_500_000L, dao.queryTotals(firstDay, until, "", "%").expense)
            }
            val queriesMs = (System.nanoTime() - started) / 1_000_000
            val income = LedgerEntry(meta("new-income", clock.millis()), LedgerType.INCOME, 10_000, "兼职收入", "跑外卖", until, zoneId = clock.zone.id)
            val command = MutationBatch("repeat-safe", epoch, listOf(Mutation.Put(income, 0)))
            records.execute(command); records.execute(command)
            assertEquals(1, dao.allLedger().count { it.meta.id == "new-income" })
            assertEquals(10_000L, dao.queryTotals(firstDay, until, "", "%").income)
            records.undo("repeat-safe", expectedEpoch = epoch)
            assertEquals(0L, dao.queryTotals(firstDay, until, "", "%").income)
            val snapshot = backup.capture()
            assertEquals(100_001, snapshot.ledger.size); assertEquals(20_001, snapshot.memories.size); assertEquals(100_001, snapshot.messages.size)
            started = System.nanoTime(); backup.export(Uri.fromFile(archive))
            val exportMs = (System.nanoTime() - started) / 1_000_000
            val preview = backup.preview(Uri.fromFile(archive))
            dao.put(Memory(meta("stale-index", clock.millis()), "松果幽灵资料", MemoryKind.FACT))
            started = System.nanoTime(); backup.restore(preview.id, true)
            val restoreMs = (System.nanoTime() - started) / 1_000_000
            val restoredEpoch = dao.state().epoch
            assertNotEquals(epoch, restoredEpoch)
            val total = dao.queryTotals(firstDay, until, "", "%")
            assertEquals(1_234_500_000L, total.expense); assertEquals(100_000L, total.count)
            assertTrue(dao.recall(RecallIndex.query("松果幽灵资料"), "memory", restoredEpoch, Long.MIN_VALUE, Long.MAX_VALUE).isEmpty())
            assertEquals("old-diet", dao.recall(RecallIndex.query("香菜"), "memory", restoredEpoch, Long.MIN_VALUE, Long.MAX_VALUE).single().sourceId)
            val report = buildJsonObject {
                put("synthetic", true); put("ledger_rows", 100_000); put("memory_rows", 20_001); put("user_messages", 100_001); put("initial_history_rows", 100_000)
                put("history_from", firstDay); put("history_until", until)
                put("seed_ms", seedMs); put("index_backfill_ms", indexMs); put("ten_queries_ms", queriesMs)
                put("backup_export_ms", exportMs); put("backup_restore_ms", restoreMs); put("backup_bytes", archive.length())
                put("exact_ledger_totals", true); put("duplicate_submission_saved_once", true); put("stale_index_removed_after_restore", true)
            }
            val captures = File(requireNotNull(System.getProperty("afei.ui.captureDirectory")))
            val reports = captures.parentFile ?: error("Missing report directory")
            File(reports, "stress/long-term.json").apply { parentFile.mkdirs(); writeText(report.toString()) }
        } finally { db.close(); context.deleteDatabase(name); archive.delete() }
    }
}
