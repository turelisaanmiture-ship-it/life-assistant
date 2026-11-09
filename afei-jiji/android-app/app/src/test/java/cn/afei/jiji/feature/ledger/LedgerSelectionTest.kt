package cn.afei.jiji.feature.ledger

import android.app.Application
import android.content.Context
import androidx.paging.PagingSource
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.SettingsStore
import cn.afei.jiji.domain.*
import cn.afei.jiji.app.*
import kotlinx.coroutines.test.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.*

@RunWith(RobolectricTestRunner::class) @Config(sdk = [35], application = Application::class)
class LedgerSelectionTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun midnightDropsStaleDateBoundsButKeepsManualBrowsingInPlace() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler); Dispatchers.setMain(dispatcher)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        val store = androidx.lifecycle.ViewModelStore()
        try {
            var now = Instant.parse("2026-11-09T15:59:00Z")
            val clock = object : Clock() { override fun getZone() = ZoneId.of("Asia/Shanghai"); override fun withZone(zone: ZoneId): Clock = Clock.fixed(now, zone); override fun instant(): Instant = now }
            db.dao().initialize(AppMeta(epoch = "rollover")); val gate = WriteGate().apply { ready() }
            val json = Json { encodeDefaults = true; classDiscriminator = "recordType" }
            val ticker = DateTicker(clock)
            val vm = LedgerViewModel(RecordService(db, SettingsStore(context, json, db, gate), gate, json, clock), NoticeBus(), ticker, clock)
            store.put("ledger", vm); advanceUntilIdle()
            vm.choosePeriod(LedgerUnit.DAY); vm.search(LedgerFilter(type = "EXPENSE", query = "午饭", from = "2026-11-09", until = "2026-11-09")); advanceUntilIdle()
            now = now.plusSeconds(120); ticker.refresh(); advanceUntilIdle()
            assertEquals(LocalDate.parse("2026-11-10"), vm.period.value.anchor)
            assertEquals(LedgerFilter(type = "EXPENSE", query = "午饭"), vm.filter.value)
            vm.shiftPeriod(-1); advanceUntilIdle(); now = now.plusSeconds(86400); ticker.refresh(); advanceUntilIdle()
            assertEquals(LocalDate.parse("2026-11-09"), vm.period.value.anchor)
            vm.choosePeriod(LedgerUnit.YEAR); vm.search(LedgerFilter(from = "2026-01-01", until = "2026-12-31")); advanceUntilIdle()
            now = Instant.parse("2026-12-31T16:01:00Z"); ticker.refresh(); advanceUntilIdle()
            assertEquals(2027, vm.period.value.anchor.year); assertEquals(LedgerFilter(), vm.filter.value)
        } finally { store.clear(); advanceUntilIdle(); db.close(); Dispatchers.resetMain() }
    }
    @Test fun actualDatabasePagesAndTotalsAgreeForAllUnitsAndFiltersWithoutCountingDeletedRows() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        try {
            val dao = db.dao(); dao.initialize(AppMeta(epoch = "period-test"))
            val gate = WriteGate().apply { ready() }; val json = Json { encodeDefaults = true; classDiscriminator = "recordType" }
            val clock = Clock.fixed(Instant.parse("2026-11-09T04:00:00Z"), ZoneId.of("Asia/Shanghai"))
            val service = RecordService(db, SettingsStore(context, json, db, gate), gate, json, clock)
            fun entry(id: String, cents: Long, date: String = "2026-11-09", type: LedgerType = LedgerType.EXPENSE, note: String = id) = LedgerEntry(newMeta("period-test", id = id), type, cents, "伙食", note, date, zoneId = "Asia/Shanghai")
            val entries = listOf(entry("meal", 2000), entry("coffee", 300, note = "咖啡50%折扣"), entry("income", 10000, type = LedgerType.INCOME), entry("refund", 500, type = LedgerType.REFUND), entry("transfer", 2500, type = LedgerType.TRANSFER), entry("yesterday", 1000, "2026-11-08"), entry("first", 5000, "2026-11-01"), entry("old", 250, "2026-01-01"), entry("next-year", 7000, "2027-01-01"))
            service.execute(MutationBatch("fixture", "period-test", entries.map { Mutation.Put(it, 0) }))
            suspend fun check(unit: LedgerUnit, expectedExpense: Long, count: Int, type: String = "", query: String = "%") {
                val period = LedgerPeriod(unit, LocalDate.now(clock))
                val total = dao.observeFilteredTotals(period.start.toString(), period.end.toString(), type, query).first()
                val page = dao.ledgerPages(period.start.toString(), period.end.toString(), type, query).load(PagingSource.LoadParams.Refresh(null, 50, false)) as PagingSource.LoadResult.Page<Int, LedgerEntry>
                assertEquals(expectedExpense, total.expense); assertEquals(count.toLong(), total.count); assertEquals(count, page.data.size)
                assertEquals(page.data.filter { it.type == LedgerType.EXPENSE }.sumOf { it.cents }, total.expense)
                assertEquals(page.data.filter { it.type == LedgerType.INCOME }.sumOf { it.cents }, total.income)
            }
            check(LedgerUnit.DAY, 2300, 5); check(LedgerUnit.MONTH, 8300, 7); check(LedgerUnit.YEAR, 8550, 8)
            check(LedgerUnit.DAY, 0, 1, "INCOME"); check(LedgerUnit.MONTH, 300, 1, query = "%50!%%")
            service.execute(MutationBatch("delete", "period-test", listOf(Mutation.Delete("ledger", "meal", 1))))
            check(LedgerUnit.DAY, 300, 4)
        } finally { db.close() }
    }
}
