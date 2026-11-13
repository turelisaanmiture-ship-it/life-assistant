package cn.afei.jiji.platform

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.core.app.ApplicationProvider
import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.SettingsStore
import cn.afei.jiji.domain.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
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
        .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6, AppDatabase.MIGRATION_6_7, AppDatabase.MIGRATION_7_8, AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10, AppDatabase.MIGRATION_10_11, AppDatabase.MIGRATION_11_12, AppDatabase.MIGRATION_12_13)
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
    @Test fun upgradingRc20KeepsItsLedgerAndPersistsTheNewBalanceAfterReopen() = runBlocking {
        db.close(); context.deleteDatabase(name)
        val schema = json.parseToJsonElement(File(System.getProperty("afei.schemas"), "cn.afei.jiji.data.local.AppDatabase/12.json").readText()).jsonObject["database"]!!.jsonObject
        BundledSQLiteDriver().open(context.getDatabasePath(name).absolutePath).use { connection ->
            for (entry in schema["entities"]!!.jsonArray) {
                val table = entry.jsonObject; val tableName = table["tableName"]!!.jsonPrimitive.content
                connection.execSQL(table["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", tableName))
                table["indices"]?.jsonArray?.forEach { connection.execSQL(it.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", tableName)) }
            }
            schema["setupQueries"]!!.jsonArray.forEach { connection.execSQL(it.jsonPrimitive.content) }
            connection.execSQL("INSERT INTO app_meta (id,epoch,writeSerial,generation,contextCutoffAt,contextBoundaryReason) VALUES (1,'disk-epoch',1,0,0,'none')")
            connection.execSQL("INSERT INTO transactions (id,epoch,version,createdAt,updatedAt,source,createdZone,updatedZone,type,cents,category,note,occurredDate,zoneId) VALUES ('rc20-entry','disk-epoch',1,1,1,'用户','Asia/Shanghai','Asia/Shanghai','EXPENSE',5000,'伙食','旧版账目','2026-11-01','Asia/Shanghai')")
            connection.execSQL("PRAGMA user_version=12")
        }
        db = open(); bind()
        assertEquals(5000L, db.dao().ledger("rc20-entry")!!.cents)
        assertNull(db.dao().currentBalance()!!.cents)
        val account = BalanceAccount(newMeta("disk-epoch", id = "balance", now = clock.millis()), 10000, 0)
        records.execute(MutationBatch("calibrate", "disk-epoch", listOf(Mutation.Put(account, 0))))
        add("after-balance")
        db.close(); db = open(); bind()
        assertEquals(9970L, db.dao().currentBalance()!!.cents)
        assertEquals(5000L, db.dao().ledger("rc20-entry")!!.cents)
    }

    @Test fun upgradingRc17KeepsTheOriginalQuotaAndHistoryAndPersistsNewCategoryLimits() = runBlocking {
        db.close(); context.deleteDatabase(name)
        val schema = json.parseToJsonElement(File(System.getProperty("afei.schemas"), "cn.afei.jiji.data.local.AppDatabase/11.json").readText()).jsonObject["database"]!!.jsonObject
        val old = Quota(newMeta("disk-epoch", id = "quota", now = clock.millis()).copy(version = 1), "day", 2500, "[\"餐饮\",\"水\"]", false)
        val originalJson = JsonObject(json.encodeToJsonElement<BusinessRecord>(old).jsonObject - "categoryLimitsJson").toString()
        BundledSQLiteDriver().open(context.getDatabasePath(name).absolutePath).use { connection ->
            for (entry in schema["entities"]!!.jsonArray) {
                val table = entry.jsonObject; val tableName = table["tableName"]!!.jsonPrimitive.content
                connection.execSQL(table["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", tableName))
                table["indices"]?.jsonArray?.forEach { connection.execSQL(it.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", tableName)) }
            }
            schema["setupQueries"]!!.jsonArray.forEach { connection.execSQL(it.jsonPrimitive.content) }
            connection.execSQL("INSERT INTO app_meta (id,epoch,writeSerial,generation,contextCutoffAt,contextBoundaryReason) VALUES (1,'disk-epoch',1,0,0,'none')")
            connection.execSQL("INSERT INTO quota (id,epoch,version,createdAt,updatedAt,source,createdZone,updatedZone,period,limitCents,categoriesJson,remind) VALUES ('quota','disk-epoch',1,1,1,'用户','Asia/Shanghai','Asia/Shanghai','day',2500,'[\"餐饮\",\"水\"]',0)")
            connection.execSQL("INSERT INTO quota_revisions (id,effectiveDate,`order`,quotaJson,at) VALUES ('legacy-quota','2026-10-31',1,'${originalJson.replace("'", "''")}',1)")
            connection.execSQL("PRAGMA user_version=11")
        }
        db = open(); bind()
        assertEquals(2500L, db.dao().quota()!!.limitCents); assertTrue(QuotaRules.limits(db.dao().quota()!!).isEmpty())
        assertTrue(records.quotaStatus(LocalDate.parse("2026-10-31")).categories.isEmpty())
        val updated = db.dao().quota()!!.copy(categoryLimitsJson = "{\"伙食\":2000,\"饮水\":500}")
        records.execute(MutationBatch("add-category-limits", "disk-epoch", listOf(Mutation.Put(updated, 1))))
        db.close(); db = open(); bind()
        assertEquals(mapOf("伙食" to 2000L, "饮水" to 500L), QuotaRules.limits(db.dao().quota()!!))
        assertEquals(2, records.quotaStatus(LocalDate.now(clock)).categories.size)
        assertTrue(records.quotaStatus(LocalDate.parse("2026-10-31")).categories.isEmpty())
        assertEquals(originalJson, db.dao().quotaRevision("2026-10-31")!!.quotaJson)
    }
    @Test fun upgradingRc16PreservesOldPrecisionAndPersistsNewPartialHealthInformation() = runBlocking {
        db.close(); context.deleteDatabase(name)
        val schema = json.parseToJsonElement(File(System.getProperty("afei.schemas"), "cn.afei.jiji.data.local.AppDatabase/10.json").readText()).jsonObject["database"]!!.jsonObject
        BundledSQLiteDriver().open(context.getDatabasePath(name).absolutePath).use { connection ->
            for (entry in schema["entities"]!!.jsonArray) {
                val table = entry.jsonObject; val tableName = table["tableName"]!!.jsonPrimitive.content
                connection.execSQL(table["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", tableName))
                table["indices"]?.jsonArray?.forEach { connection.execSQL(it.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", tableName)) }
            }
            schema["setupQueries"]!!.jsonArray.forEach { connection.execSQL(it.jsonPrimitive.content) }
            connection.execSQL("INSERT INTO app_meta (id,epoch,writeSerial,generation,contextCutoffAt,contextBoundaryReason) VALUES (1,'disk-epoch',3,0,0,'none')")
            connection.execSQL("INSERT INTO profile (id,epoch,version,createdAt,updatedAt,source,createdZone,updatedZone,heightMm,birthday) VALUES ('profile','disk-epoch',1,1,1,'用户','Asia/Shanghai','Asia/Shanghai',1700,'1984-07-08')")
            connection.execSQL("INSERT INTO measurements (id,epoch,version,createdAt,updatedAt,source,createdZone,updatedZone,measuredAt,zoneId,weightGrams) VALUES ('old','disk-epoch',1,1,1,'用户','Asia/Shanghai','Asia/Shanghai','2026-10-31T23:37','Asia/Shanghai',85000)")
            connection.execSQL("PRAGMA user_version=10")
        }
        db = open(); bind()
        assertEquals("1984-07-08", db.dao().profile()!!.birthday); assertNull(db.dao().profile()!!.reportedAge)
        assertTrue(db.dao().measurement("old")!!.timeKnown)
        val profile = db.dao().profile()!!.copy(birthday = null, reportedAge = 42, ageAsOf = "2026-11-01")
        records.execute(MutationBatch("partial-health", "disk-epoch", listOf(Mutation.Put(profile, 1), Mutation.Put(Measurement(newMeta("disk-epoch", id = "date-only", now = clock.millis()), "2026-10-31T00:00", clock.zone.id, 80000, timeKnown = false), 0))))
        db.close(); db = open(); bind()
        assertEquals(42, db.dao().profile()!!.reportedAge); assertNull(db.dao().profile()!!.birthday); assertFalse(db.dao().measurement("date-only")!!.timeKnown)
    }
    @Test fun upgradingRc15RemovesAccidentalCutoffsButKeepsExplicitForgetAndArchivedChat() = runBlocking {
        for (forgetAt in listOf(0L, 500L)) {
            db.close(); context.deleteDatabase(name)
            val schema = json.parseToJsonElement(File(System.getProperty("afei.schemas"), "cn.afei.jiji.data.local.AppDatabase/9.json").readText()).jsonObject["database"]!!.jsonObject
            BundledSQLiteDriver().open(context.getDatabasePath(name).absolutePath).use { connection ->
                for (entry in schema["entities"]!!.jsonArray) {
                    val table = entry.jsonObject; val tableName = table["tableName"]!!.jsonPrimitive.content
                    connection.execSQL(table["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", tableName))
                    table["indices"]?.jsonArray?.forEach { index -> connection.execSQL(index.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", tableName)) }
                }
                schema["setupQueries"]!!.jsonArray.forEach { connection.execSQL(it.jsonPrimitive.content) }
                connection.execSQL("INSERT INTO app_meta (id,epoch,writeSerial,generation,lastRestoreId,contextCutoffAt) VALUES (1,'disk-epoch',7,0,NULL,1000)")
                connection.execSQL("INSERT INTO messages (id,epoch,version,createdAt,updatedAt,deletedAt,source,createdZone,updatedZone,role,text,turnId,archived,imageCount) VALUES ('raw','disk-epoch',1,750,750,NULL,'用户','Asia/Shanghai','Asia/Shanghai','user','删除食物前的完整要求',NULL,0,0)")
                connection.execSQL("INSERT INTO messages (id,epoch,version,createdAt,updatedAt,deletedAt,source,createdZone,updatedZone,role,text,turnId,archived,imageCount) VALUES ('archived','disk-epoch',1,750,750,NULL,'用户','Asia/Shanghai','Asia/Shanghai','user','曾明确清空的旧聊天',NULL,1,0)")
                connection.execSQL("INSERT INTO plans (id,epoch,version,createdAt,updatedAt,deletedAt,source,createdZone,updatedZone,title,kind,startDate) VALUES ('old-plan','disk-epoch',2,600,900,900,'AI','Asia/Shanghai','Asia/Shanghai','旧计划','DAY','2026-11-11')")
                if (forgetAt > 0) connection.execSQL("INSERT INTO memory_exclusions (id,contentHash,evidenceJson,at) VALUES ('forget','hash','[]',$forgetAt)")
                connection.execSQL("PRAGMA user_version=9")
            }
            db = open(); bind()
            assertEquals(forgetAt, db.dao().state().contextCutoffAt)
            assertEquals(if (forgetAt > 0) "forget" else "none", db.dao().state().contextBoundaryReason)
            assertEquals("删除食物前的完整要求", db.dao().message("raw")!!.text)
            assertTrue(db.dao().message("archived")!!.archived)
            assertEquals(900L, db.dao().plan("old-plan")!!.meta.deletedAt)
            assertEquals(7L, db.dao().state().writeSerial)
            assertTrue(db.dao().allConversationNotes().isEmpty())
            val brief = ConversationNote("durable-context", "disk-epoch", "原需求", "带来源的讨论索引", json.encodeToString(listOf(ConversationSource("raw", 1))), 750, 750)
            db.dao().putConversationNote(brief)
            db.close(); db = open(); bind()
            assertEquals(forgetAt, db.dao().state().contextCutoffAt)
            assertEquals(brief, db.dao().allConversationNotes().single())
        }
    }
    @Test fun upgradingRc14KeepsOldTurnsAndReceiptsAndAllowsDurableMultipleSteps() = runBlocking {
        db.close(); context.deleteDatabase(name)
        val schema = json.parseToJsonElement(File(System.getProperty("afei.schemas"), "cn.afei.jiji.data.local.AppDatabase/8.json").readText()).jsonObject["database"]!!.jsonObject
        BundledSQLiteDriver().open(context.getDatabasePath(name).absolutePath).use { connection ->
            for (entry in schema["entities"]!!.jsonArray) {
                val table = entry.jsonObject; val tableName = table["tableName"]!!.jsonPrimitive.content
                connection.execSQL(table["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", tableName))
                table["indices"]?.jsonArray?.forEach { index -> connection.execSQL(index.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", tableName)) }
            }
            schema["setupQueries"]!!.jsonArray.forEach { connection.execSQL(it.jsonPrimitive.content) }
            connection.execSQL("INSERT INTO app_meta (id,epoch,writeSerial,generation,lastRestoreId,contextCutoffAt) VALUES (1,'disk-epoch',7,0,NULL,0)")
            connection.execSQL("INSERT INTO messages (id,epoch,version,createdAt,updatedAt,deletedAt,source,createdZone,updatedZone,role,text,turnId,archived,imageCount) VALUES ('old-user','disk-epoch',1,1,1,NULL,'用户','Asia/Shanghai','Asia/Shanghai','user','保留原话','old-turn',0,0)")
            connection.execSQL("INSERT INTO ai_turns (id,userMessageId,assistantMessageId,epoch,generation,localDate,zoneId,createdAt,state) VALUES ('old-turn','old-user','old-assistant','disk-epoch',0,'2026-11-01','Asia/Shanghai',1,'done')")
            connection.execSQL("INSERT INTO change_batches (id,fingerprint,turnId,confirmationId,actor,epoch,at,eventIdsJson) VALUES ('first-step','first','old-turn',NULL,'AI','disk-epoch',1,'[]')")
            connection.execSQL("PRAGMA user_version=8")
        }
        db = open(); bind()
        assertEquals("保留原话", db.dao().message("old-user")!!.text)
        assertEquals("{}", db.dao().turn("old-turn")!!.taskJson)
        val state = StewardTask(TaskIntent("execute", "接着处理", "old-user", 1, 0, "保留原话", listOf(TaskPermission("note", "add"))))
        db.dao().put(db.dao().turn("old-turn")!!.copy(taskJson = json.encodeToString(state)))
        db.dao().put(ChangeBatch("second-step", "second", "old-turn", null, "AI", "disk-epoch", 2, "[]"))
        assertEquals(2, db.dao().taskBatches(listOf("old-turn")).size)
        assertEquals(7L, db.dao().state().writeSerial)
        db.close(); db = open(); bind()
        assertEquals(state, StewardTask.read(json, db.dao().turn("old-turn")!!))
        assertEquals(listOf("first-step", "second-step"), db.dao().taskBatches(listOf("old-turn")).map { it.id })
    }
    @Test fun upgradingRc9BuildsAResumableRecallIndexWithoutChangingOriginalHistory() = runBlocking {
        db.close(); context.deleteDatabase(name)
        val schema = json.parseToJsonElement(File(System.getProperty("afei.schemas"), "cn.afei.jiji.data.local.AppDatabase/6.json").readText()).jsonObject["database"]!!.jsonObject
        BundledSQLiteDriver().open(context.getDatabasePath(name).absolutePath).use { connection ->
            for (entry in schema["entities"]!!.jsonArray) {
                val table = entry.jsonObject; val tableName = table["tableName"]!!.jsonPrimitive.content
                connection.execSQL(table["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", tableName))
                table["indices"]?.jsonArray?.forEach { index -> connection.execSQL(index.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", tableName)) }
            }
            schema["setupQueries"]!!.jsonArray.forEach { connection.execSQL(it.jsonPrimitive.content) }
            connection.execSQL("INSERT INTO app_meta (id,epoch,writeSerial,generation,lastRestoreId,contextCutoffAt) VALUES (1,'disk-epoch',7,0,NULL,0)")
            connection.execSQL("INSERT INTO memories (id,epoch,version,createdAt,updatedAt,deletedAt,source,createdZone,updatedZone,content,kind,valid,windowStart,windowEnd,reassertedExclusionIdsJson,slot) VALUES ('old','disk-epoch',3,1,2,NULL,'用户','Asia/Shanghai','Asia/Shanghai','点菜不吃香菜','FACT',1,NULL,NULL,'[]',NULL)")
            connection.execSQL("INSERT INTO messages (id,epoch,version,createdAt,updatedAt,deletedAt,source,createdZone,updatedZone,role,text,turnId) VALUES ('user','disk-epoch',2,1,2,NULL,'用户','Asia/Shanghai','Asia/Shanghai','user','在青石镇修自行车',NULL)")
            connection.execSQL("PRAGMA user_version=6")
        }
        db = open(); bind()
        val memory = db.dao().memory("old"); val message = db.dao().message("user")
        RecallIndex.backfill(db); RecallIndex.backfill(db)
        assertEquals(memory, db.dao().memory("old")); assertEquals(message, db.dao().message("user"))
        assertEquals(7L, db.dao().state().writeSerial)
        assertEquals("old", db.dao().recall(RecallIndex.query("香菜"), "memory", "disk-epoch", Long.MIN_VALUE, Long.MAX_VALUE).single().sourceId)
        assertEquals("user", db.dao().recall(RecallIndex.query("自行车"), "message", "disk-epoch", Long.MIN_VALUE, Long.MAX_VALUE).single().sourceId)
        db.close(); db = open(); bind(); RecallIndex.backfill(db)
        assertEquals(1, db.dao().recall(RecallIndex.query("自行车"), "message", "disk-epoch", Long.MIN_VALUE, Long.MAX_VALUE).size)
    }
    @Test fun upgradingSchemaSevenPreservesOldMessagesAndAddsDurableImageStorage() = runBlocking {
        db.close(); context.deleteDatabase(name)
        val schema = json.parseToJsonElement(File(System.getProperty("afei.schemas"), "cn.afei.jiji.data.local.AppDatabase/7.json").readText()).jsonObject["database"]!!.jsonObject
        BundledSQLiteDriver().open(context.getDatabasePath(name).absolutePath).use { connection ->
            for (entry in schema["entities"]!!.jsonArray) {
                val table = entry.jsonObject; val tableName = table["tableName"]!!.jsonPrimitive.content
                connection.execSQL(table["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", tableName))
                table["indices"]?.jsonArray?.forEach { index -> connection.execSQL(index.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", tableName)) }
            }
            schema["setupQueries"]!!.jsonArray.forEach { connection.execSQL(it.jsonPrimitive.content) }
            connection.execSQL("INSERT INTO app_meta (id,epoch,writeSerial,generation,lastRestoreId,contextCutoffAt) VALUES (1,'disk-epoch',7,0,NULL,0)")
            connection.execSQL("INSERT INTO messages (id,epoch,version,createdAt,updatedAt,deletedAt,source,createdZone,updatedZone,role,text,turnId) VALUES ('user','disk-epoch',2,1,2,NULL,'用户','Asia/Shanghai','Asia/Shanghai','user','旧聊天原话',NULL)")
            connection.execSQL("PRAGMA user_version=7")
        }
        db = open(); bind()
        val old = db.dao().message("user")!!
        assertEquals("旧聊天原话", old.text); assertEquals(2L, old.meta.version)
        assertFalse(old.archived); assertEquals(0, old.imageCount); assertTrue(db.dao().allImages().isEmpty())
        val image = cn.afei.jiji.ai.testChatImage().copy(messageId = "user")
        db.dao().put(old.copy(imageCount = 1)); db.dao().putImage(image)
        db.close(); db = open(); bind()
        assertEquals(image, db.dao().messageImages("user").single()); assertEquals(1, db.dao().message("user")!!.imageCount)
        assertEquals(7L, db.dao().state().writeSerial)
    }
    @Test fun upgradingRc8AddsAnEmptyBriefAndPreservesTheExistingDiscussion() = runBlocking {
        db.close(); context.deleteDatabase(name)
        val schema = json.parseToJsonElement(File(System.getProperty("afei.schemas"), "cn.afei.jiji.data.local.AppDatabase/5.json").readText()).jsonObject["database"]!!.jsonObject
        BundledSQLiteDriver().open(context.getDatabasePath(name).absolutePath).use { connection ->
            for (entry in schema["entities"]!!.jsonArray) {
                val table = entry.jsonObject; val tableName = table["tableName"]!!.jsonPrimitive.content
                connection.execSQL(table["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", tableName))
                table["indices"]?.jsonArray?.forEach { index -> connection.execSQL(index.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", tableName)) }
            }
            connection.execSQL("INSERT INTO guidance_sessions VALUES ('discussion','disk-epoch',0,'fitness','original',1,2,'advice',3,'已有四天安排条件','[]','[]',NULL,4)")
            connection.execSQL("PRAGMA user_version=5")
        }
        db = open(); bind()
        val previous = db.dao().guidance("discussion")!!
        assertEquals("已有四天安排条件", previous.summary); assertEquals(3, previous.clarificationRounds)
        assertEquals("{}", previous.briefJson)
        val updated = previous.copy(briefJson = "{\"known\":[],\"asked\":[]}")
        db.dao().put(updated); db.close(); db = open(); bind()
        assertEquals(updated, db.dao().guidance("discussion"))
    }
    @Test fun upgradingRc7KeepsScheduleHistoryAndAddsEmptyChecklistsAndGuidance() = runBlocking {
        db.close(); context.deleteDatabase(name)
        val schema = json.parseToJsonElement(File(System.getProperty("afei.schemas"), "cn.afei.jiji.data.local.AppDatabase/4.json").readText()).jsonObject["database"]!!.jsonObject
        BundledSQLiteDriver().open(context.getDatabasePath(name).absolutePath).use { connection ->
            for (entry in schema["entities"]!!.jsonArray) {
                val table = entry.jsonObject; val tableName = table["tableName"]!!.jsonPrimitive.content
                connection.execSQL(table["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", tableName))
                table["indices"]?.jsonArray?.forEach { index -> connection.execSQL(index.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", tableName)) }
            }
            connection.execSQL("INSERT INTO plans (id,epoch,version,createdAt,updatedAt,deletedAt,source,createdZone,updatedZone,title,kind,startDate,endDate,clock,timeHint,adjustmentsJson) VALUES ('water','disk-epoch',2,1,1,NULL,'AI','Asia/Shanghai','Asia/Shanghai','每天喝水','DAILY','2026-11-01',NULL,'10:00',NULL,'[{\"op\":\"skip\",\"day\":\"2026-11-02\"}]')")
            connection.execSQL("INSERT INTO plan_progress (planId,day,done,completedAt,`order`,version) VALUES ('water','2026-11-01',1,1,1,1)")
            connection.execSQL("INSERT INTO ai_turns (id,userMessageId,assistantMessageId,epoch,generation,localDate,zoneId,createdAt,state) VALUES ('pending','user','assistant','disk-epoch',0,'2026-11-01','Asia/Shanghai',1,'queued')")
            connection.execSQL("PRAGMA user_version=4")
        }
        db = open(); bind()
        val plan = db.dao().plan("water")!!
        assertEquals(2L, plan.meta.version); assertTrue(plan.adjustmentsJson.contains("skip"))
        assertEquals("[]", plan.stepsJson); assertEquals("[]", plan.weekdaysJson)
        val progress = db.dao().progress("water", "2026-11-01")!!
        assertTrue(progress.done); assertEquals("[]", progress.completedStepsJson); assertNull(progress.stepsSnapshotJson)
        assertNull(db.dao().turn("pending")!!.guidanceId)
        val guidance = GuidanceSession("new-guidance", "disk-epoch", 0, "fitness", "user", 1, 1)
        db.dao().put(guidance); assertEquals(guidance, db.dao().guidance(guidance.id))
        db.close(); db = open(); bind()
        assertEquals(guidance, db.dao().guidance(guidance.id)); assertTrue(db.dao().progress("water", "2026-11-01")!!.done)
    }
    @Test fun upgradingRc6PreservesPlansTurnsAndRemindersWithSafeDefaults() = runBlocking {
        db.close(); context.deleteDatabase(name)
        val schema = json.parseToJsonElement(File(System.getProperty("afei.schemas"), "cn.afei.jiji.data.local.AppDatabase/3.json").readText()).jsonObject["database"]!!.jsonObject
        BundledSQLiteDriver().open(context.getDatabasePath(name).absolutePath).use { connection ->
            for (entry in schema["entities"]!!.jsonArray) {
                val table = entry.jsonObject; val tableName = table["tableName"]!!.jsonPrimitive.content
                connection.execSQL(table["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", tableName))
                table["indices"]?.jsonArray?.forEach { index -> connection.execSQL(index.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", tableName)) }
            }
            schema["setupQueries"]!!.jsonArray.forEach { connection.execSQL(it.jsonPrimitive.content) }
            connection.execSQL("INSERT INTO app_meta (id,epoch,writeSerial,generation,lastRestoreId,contextCutoffAt) VALUES (1,'disk-epoch',2,0,NULL,0)")
            connection.execSQL("INSERT INTO plans (id,epoch,version,createdAt,updatedAt,deletedAt,source,createdZone,updatedZone,title,kind,startDate,endDate,clock,timeHint) VALUES ('water','disk-epoch',2,1,1,NULL,'AI','Asia/Shanghai','Asia/Shanghai','每天喝水','DAILY','2026-11-01',NULL,'10:00',NULL)")
            connection.execSQL("INSERT INTO ai_turns (id,userMessageId,assistantMessageId,epoch,generation,localDate,zoneId,createdAt,state,frozenActions,batchId,error,confirmationOf) VALUES ('pending','user','assistant','disk-epoch',0,'2026-11-01','Asia/Shanghai',1,'queued',NULL,NULL,NULL,NULL)")
            connection.execSQL("INSERT INTO reminder_outbox (id,objectId,day,epoch,recordVersion,dueAt,pending,delivered) VALUES ('reminder','water','2026-11-01','disk-epoch',2,100,1,0)")
            connection.execSQL("PRAGMA user_version=3")
        }
        db = open(); bind()
        assertEquals("[]", db.dao().plan("water")!!.adjustmentsJson)
        assertEquals("[]", db.dao().turn("pending")!!.readRefsJson)
        assertNull(db.dao().reminder("reminder")!!.sourceDay)
        assertEquals(2L, db.dao().plan("water")!!.meta.version)
    }
    @Test fun upgradingTheRealRc5SchemaKeepsPendingConfirmationsAndAddsANullLink() = runBlocking {
        db.close(); context.deleteDatabase(name)
        val schema = json.parseToJsonElement(File(System.getProperty("afei.schemas"), "cn.afei.jiji.data.local.AppDatabase/2.json").readText()).jsonObject["database"]!!.jsonObject
        BundledSQLiteDriver().open(context.getDatabasePath(name).absolutePath).use { connection ->
            for (entry in schema["entities"]!!.jsonArray) {
                val table = entry.jsonObject; val tableName = table["tableName"]!!.jsonPrimitive.content
                connection.execSQL(table["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", tableName))
                table["indices"]?.jsonArray?.forEach { index -> connection.execSQL(index.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", tableName)) }
            }
            schema["setupQueries"]!!.jsonArray.forEach { connection.execSQL(it.jsonPrimitive.content) }
            connection.execSQL("INSERT INTO app_meta (id,epoch,writeSerial,generation,lastRestoreId,contextCutoffAt) VALUES (1,'disk-epoch',2,0,NULL,0)")
            connection.execSQL("INSERT INTO ai_turns (id,userMessageId,assistantMessageId,epoch,generation,localDate,zoneId,createdAt,state,frozenActions,batchId,error) VALUES ('pending','user','assistant','disk-epoch',0,'2026-11-01','Asia/Shanghai',1,'awaiting_confirmation','[]',NULL,NULL)")
            connection.execSQL("INSERT INTO plans (id,epoch,version,createdAt,updatedAt,deletedAt,source,createdZone,updatedZone,title,kind,startDate,endDate,clock,timeHint) VALUES ('water','disk-epoch',2,1,1,NULL,'AI','Asia/Shanghai','Asia/Shanghai','每天十点喝水','DAILY','2026-11-01',NULL,'10:00',NULL)")
            connection.execSQL("PRAGMA user_version=2")
        }
        db = open(); bind()
        val pending = db.dao().turn("pending")!!
        assertNull(pending.confirmationOf); assertEquals("awaiting_confirmation", pending.state); assertEquals("[]", pending.frozenActions)
        assertEquals(2L, db.dao().plan("water")!!.meta.version)
        assertEquals("10:00", db.dao().plan("water")!!.clock)
        db.dao().put(pending.copy(id = "answer", state = "ready", confirmationOf = "pending"))
        db.close(); db = open(); bind()
        assertEquals("pending", db.dao().turn("answer")!!.confirmationOf)
    }
    @Test fun upgradingTheRealRc4SchemaPreservesRecordsEvidenceAndIdentity() = runBlocking {
        db.close(); context.deleteDatabase(name)
        val schema = json.parseToJsonElement(File(System.getProperty("afei.schemas"), "cn.afei.jiji.data.local.AppDatabase/1.json").readText()).jsonObject["database"]!!.jsonObject
        val driver = BundledSQLiteDriver()
        driver.open(context.getDatabasePath(name).absolutePath).use { connection ->
            for (entry in schema["entities"]!!.jsonArray) {
                val table = entry.jsonObject; val tableName = table["tableName"]!!.jsonPrimitive.content
                connection.execSQL(table["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", tableName))
                table["indices"]?.jsonArray?.forEach { index -> connection.execSQL(index.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", tableName)) }
            }
            schema["setupQueries"]!!.jsonArray.forEach { connection.execSQL(it.jsonPrimitive.content) }
            connection.execSQL("INSERT INTO app_meta (id,epoch,writeSerial,generation,lastRestoreId,contextCutoffAt) VALUES (1,'disk-epoch',2,0,NULL,0)")
            connection.execSQL("INSERT INTO memories (id,epoch,version,createdAt,updatedAt,deletedAt,source,createdZone,updatedZone,content,kind,valid,windowStart,windowEnd,reassertedExclusionIdsJson) VALUES ('old-memory','disk-epoch',1,1,1,NULL,'用户','Asia/Shanghai','Asia/Shanghai','不吃香菜','FACT',1,NULL,NULL,'[]')")
            connection.execSQL("INSERT INTO memory_evidence VALUES ('old-memory','manual','manual-source',1,'memory')")
            connection.execSQL("INSERT INTO transactions (id,epoch,version,createdAt,updatedAt,deletedAt,source,createdZone,updatedZone,type,cents,category,note,occurredDate,occurredTime,zoneId) VALUES ('rc4-ledger','disk-epoch',1,1,1,NULL,'用户','Asia/Shanghai','Asia/Shanghai','EXPENSE',2500,'餐饮','吃饭','2026-11-01',NULL,'Asia/Shanghai')")
            connection.execSQL("PRAGMA user_version=1")
        }
        db = open(); bind()
        assertEquals("disk-epoch", db.dao().state().epoch)
        assertEquals(2500L, db.dao().ledger("rc4-ledger")!!.cents)
        val memory = db.dao().memory("old-memory")!!
        assertEquals("不吃香菜", memory.content); assertNull(memory.slot)
        assertEquals("manual-source", db.dao().evidence(memory.meta.id).single().sourceId)
        MemoryService(records, json, clock).correct(null, "现在做配送", MemoryKind.FACT, "occupation")
        assertEquals("现在做配送", db.dao().memoryBySlot("occupation")!!.content)
        db.close(); db = open(); bind()
        assertEquals(2, db.dao().allMemories().size)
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
