package cn.afei.jiji.platform

import android.Manifest
import android.app.*
import android.content.Context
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.*

private class AdvancingClock(var instantValue: Instant, private val zone: ZoneId) : Clock() {
    override fun getZone() = zone
    override fun withZone(zone: ZoneId): Clock = AdvancingClock(instantValue, zone)
    override fun instant() = instantValue
}

@RunWith(RobolectricTestRunner::class) @Config(sdk = [35], application = Application::class)
class ReminderCoordinatorTest {
    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var settings: SettingsStore
    private lateinit var records: RecordService
    private lateinit var coordinator: ReminderCoordinator
    private lateinit var manager: NotificationManager
    private val gate = WriteGate()
    private val clock = AdvancingClock(Instant.parse("2026-11-01T04:00:00Z"), ZoneId.of("Asia/Shanghai"))
    @Before fun setup() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(ReminderCoordinator.CHANNEL, "test", NotificationManager.IMPORTANCE_DEFAULT))
        val json = Json { encodeDefaults = true; classDiscriminator = "recordType" }
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        db.dao().initialize(AppMeta(epoch = "epoch")); gate.ready()
        settings = SettingsStore(context, json, db, gate); records = RecordService(db, settings, gate, json, clock)
        // The preference delegate survives methods in a Robolectric sandbox; each case starts fresh.
        settings.update { AppSettings() }
        coordinator = ReminderCoordinator(context, db, settings, records, gate, clock)
    }
    @After fun close() { db.close() }
    private suspend fun plan(): ReminderTask {
        records.execute(MutationBatch("add", "epoch", listOf(Mutation.Put(Plan(newMeta("epoch", id = "plan", now = clock.millis()), "出门散步", PlanKind.DAY, "2026-11-01", "2026-11-01", "13:00"), 0))))
        return db.dao().allReminders().single()
    }
    private fun due() { clock.instantValue = Instant.parse("2026-11-01T05:01:00Z") }
    @Test fun notificationsAreOffOnFirstInstall() = runBlocking {
        assertFalse(settings.read().notifications)
        val task = plan(); due(); coordinator.deliver(task.id)
        assertTrue(manager.activeNotifications.isEmpty())
    }
    @Test fun oneDueValidPlanNotifiesOnceAndCarriesItsRealRecordTarget() = runBlocking {
        settings.update { it.copy(notifications = true) }
        val task = plan(); due(); coordinator.deliver(task.id); coordinator.deliver(task.id)
        assertEquals(1, manager.activeNotifications.size)
        val open = shadowOf(manager.activeNotifications.single().notification.contentIntent).savedIntent
        assertEquals("plan", open.getStringExtra("openKind")); assertEquals("plan", open.getStringExtra("openId"))
        assertTrue(db.dao().reminder(task.id)!!.delivered)
    }
    @Test fun completionInvalidatesTheOldScheduledTaskBeforeDelivery() = runBlocking {
        settings.update { it.copy(notifications = true) }; val task = plan()
        records.execute(MutationBatch("complete", "epoch", listOf(Mutation.Progress("plan", "2026-11-01", true, 1))))
        due(); coordinator.deliver(task.id)
        assertTrue(manager.activeNotifications.isEmpty())
    }
    @Test fun permissionDenialAndQuietHoursEachSuppressSending() = runBlocking {
        settings.update { it.copy(notifications = true, dndStart = "12:00", dndEnd = "14:00") }
        val task = plan(); due(); coordinator.deliver(task.id)
        assertTrue(manager.activeNotifications.isEmpty())
        db.dao().put(task.copy(delivered = false))
        settings.update { it.copy(dndEnabled = false) }
        shadowOf(context as Application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        coordinator.deliver(task.id)
        assertTrue(manager.activeNotifications.isEmpty())
    }
    @Test fun rebuildingAfterADataRestoreSchedulesOnlyFutureOccurrences() = runBlocking {
        settings.update { it.copy(notifications = true) }; val task = plan(); due()
        db.dao().clearReminders()
        db.dao().put(db.dao().state().copy(epoch = "new-epoch"))
        val plan = db.dao().plan("plan")!!; db.dao().put(plan.copy(meta = plan.meta.copy(epoch = "new-epoch")))
        coordinator.reconcile(); coordinator.deliver(task.id)
        assertTrue(manager.activeNotifications.isEmpty())
        assertTrue(db.dao().allReminders().all { it.dueAt > clock.millis() })
    }
}
