package cn.afei.jiji.domain

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import cn.afei.jiji.ai.*
import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.*

@RunWith(RobolectricTestRunner::class) @Config(sdk = [35], application = Application::class)
class QuotaPersistenceTest {
    private lateinit var db: AppDatabase
    private lateinit var records: RecordService
    private lateinit var settings: SettingsStore
    private val json = Json { encodeDefaults = true; classDiscriminator = "recordType" }
    private val clock = Clock.fixed(Instant.parse("2026-11-11T15:09:00Z"), ZoneId.of("Asia/Shanghai"))
    private val day = LocalDate.now(clock)
    private val gate = WriteGate()
    @Before fun setup() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        db.dao().initialize(AppMeta(epoch = "quota-persistence")); gate.ready()
        settings = SettingsStore(context, json, db, gate); settings.update { AppSettings(fullAccess = true) }
        records = RecordService(db, settings, gate, json, clock)
    }
    @After fun close() { db.close() }
    private fun meta(id: String) = newMeta("quota-persistence", id = id, now = clock.millis())
    private suspend fun quota(remind: Boolean = false) {
        records.execute(MutationBatch("set-quota", "quota-persistence", listOf(Mutation.Put(Quota(meta("quota"), "day", 2500, "[\"餐饮\",\"水\"]", remind, "{\"餐饮\":2000,\"水\":500}"), 0))))
    }
    private suspend fun spend(id: String, amount: Long, category: String, date: String = day.toString(), type: LedgerType = LedgerType.EXPENSE) {
        records.execute(MutationBatch(id, "quota-persistence", listOf(Mutation.Put(LedgerEntry(meta(id), type, amount, category, id, date, zoneId = clock.zone.id), 0))))
    }
    @Test fun legacyAndCanonicalCategoryNamesCountOnceAndRespectTheActualQuotaDay() = runBlocking {
        quota()
        spend("food-new", 800, "伙食"); spend("food-old", 700, "餐饮"); spend("water-new", 200, "饮水"); spend("water-old", 100, "水")
        spend("yesterday", 5000, "伙食", day.minusDays(1).toString()); spend("transport", 500, "交通"); spend("income", 9999, "伙食", type = LedgerType.INCOME)
        val status = records.quotaStatus(day)
        assertEquals(1800L, status.used); assertEquals(700L, status.remaining)
        assertEquals(mapOf("伙食" to 1500L, "饮水" to 300L), status.categories.associate { it.category to it.used })
        assertEquals(listOf("伙食", "饮水"), QuotaRules.categories(db.dao().quota()!!))
    }
    @Test fun aCategoryCanExceedItsLimitBeforeTheTotalAndStillRegistersAnAccurateReminder() = runBlocking {
        quota(remind = true); spend("food-over", 2100, "餐饮")
        val status = records.quotaStatus(day)
        assertEquals(0L, status.over); assertEquals(400L, status.remaining); assertEquals(100L, status.excessSignal)
        assertEquals(100L, status.categories.single { it.category == "伙食" }.over)
        assertEquals(1, db.dao().pendingReminders().count { it.objectId == "quota" })
    }
    @Test fun aScopeWithOnlyOldAliasesWorksWithoutChangingTheHistoricalLedgerOrInventingSplits() = runBlocking {
        records.execute(MutationBatch("old-quota", "quota-persistence", listOf(Mutation.Put(Quota(meta("quota"), "day", 2500, "[\"餐饮\",\"水\"]", false), 0))))
        spend("old-food", 600, "餐饮"); spend("new-water", 200, "饮水")
        val status = records.quotaStatus(day)
        assertEquals(800L, status.used); assertTrue(status.categories.isEmpty()); assertEquals("餐饮", db.dao().ledger("old-food")!!.category)
    }
    @Test fun quotaBackupPayloadsKeepSplitsAndOldPayloadsDefaultToNoSplit() {
        val value = Quota(meta("quota"), "day", 2500, "[]", false, "{\"伙食\":2000,\"饮水\":500}")
        val encoded = json.encodeToJsonElement<BusinessRecord>(value).jsonObject
        assertEquals(QuotaRules.limits(value), QuotaRules.limits(json.decodeFromJsonElement<BusinessRecord>(encoded) as Quota))
        val legacy = json.decodeFromJsonElement<BusinessRecord>(JsonObject(encoded - "categoryLimitsJson")) as Quota
        assertTrue(QuotaRules.limits(legacy).isEmpty()); assertEquals(2500L, legacy.limitCents)
    }
}
