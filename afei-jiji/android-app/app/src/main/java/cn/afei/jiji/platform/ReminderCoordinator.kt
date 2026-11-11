package cn.afei.jiji.platform

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.*
import cn.afei.jiji.R
import cn.afei.jiji.app.MainActivity
import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.SettingsStore
import cn.afei.jiji.domain.*
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.*
import java.time.Clock
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ReminderCoordinator @Inject constructor(@ApplicationContext private val context: Context,
    private val db: AppDatabase, private val settings: SettingsStore, private val records: RecordService,
    private val gate: WriteGate, private val clock: Clock) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val reconcileMutex = Mutex()
    private val dao get() = db.dao()
    private val alarm get() = context.getSystemService(AlarmManager::class.java)
    private val manager get() = context.getSystemService(NotificationManager::class.java)
    private val scheduled = context.getSharedPreferences("scheduled-reminders", Context.MODE_PRIVATE)
    private var started = false

    fun start() {
        if (started) return
        started = true
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "生活记录提醒", NotificationManager.IMPORTANCE_DEFAULT))
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("afei-reminder-reconcile", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<ReminderWorker>(15, TimeUnit.MINUTES).build())
        scope.launch {
            combine(dao.observeState().filterNotNull().map { it.epoch to it.writeSerial }.distinctUntilChanged(), settings.flow,
                gate.restoring) { _, _, restoring -> restoring }
                .collect { restoring -> if (!restoring && gate.ready.value) runCatching { reconcile() } }
        }
    }

    private fun allowed(): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled() &&
        (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
        manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

    private fun pending(id: String): PendingIntent = PendingIntent.getBroadcast(context, 0,
        Intent(context, ReminderReceiver::class.java).setData(android.net.Uri.parse("afei://reminder/${android.net.Uri.encode(id)}")).putExtra("task", id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    suspend fun reconcile() = withContext(Dispatchers.IO) { reconcileMutex.withLock {
        if (!gate.ready.value || gate.restoring.value) return@withLock
        val liveIds = mutableSetOf<String>()
        gate.mutex.withLock {
            gate.checkWritable()
            val preference = settings.read(); val state = dao.state(); val now = clock.millis()
            if (preference.notifications && allowed()) {
                val today = LocalDate.now(clock)
                for (plan in dao.scheduledPlans()) {
                    for (task in records.nextPlanReminders(plan)) {
                        if (dao.reminder(task.id)?.delivered != true) { dao.put(task.copy(pending = false)); liveIds += task.id }
                    }
                }
                dao.undeliveredReminders().filter { it.epoch == state.epoch && it.dueAt <= now && reminderStillTimely(it.dueAt, now) }.forEach { liveIds += it.id }
            }
            val previous = scheduled.getStringSet("ids", emptySet()).orEmpty().toSet()
            (previous - liveIds).forEach { alarm.cancel(pending(it)) }
            for (posted in manager.activeNotifications) {
                val id = posted.tag ?: continue
                val task = dao.reminder(id)
                if (!preference.notifications || !allowed() || task == null || !currentObject(task, state.epoch, today = LocalDate.now(clock).toString())) manager.cancel(id, 0)
            }
            scheduled.edit().putStringSet("ids", liveIds).commit()
            for (id in liveIds) {
                val task = dao.reminder(id) ?: continue
                if (task.dueAt > now) alarm.setWindow(AlarmManager.RTC_WAKEUP, task.dueAt, 10 * 60_000L, pending(id))
            }
        }
        for (id in liveIds) deliver(id)
    } }

    private suspend fun currentObject(task: ReminderTask, epoch: String, today: String): Boolean {
        if (task.epoch != epoch || task.day != today) return false
        return if (task.objectId == "quota") {
            val status = records.quotaStatus(LocalDate.parse(task.day))
            status.quota?.meta?.version == task.recordVersion && status.quota?.remind == true && status.excessSignal > 0
        } else {
            val plan = dao.plan(task.objectId)
            val at = plan?.let { PlanSchedule(it).timing(LocalDate.parse(task.sourceDay ?: task.day)) }
            plan != null && plan.meta.deletedAt == null && plan.meta.version == task.recordVersion && at?.clock != null && at.day.toString() == task.day && at.state == null &&
                dao.progress(task.objectId, task.sourceDay ?: task.day)?.done != true && dao.lastPlanEvent(task.objectId, task.day)?.state !in setOf("achieved", "ended")
        }
    }

    suspend fun deliver(id: String) = withContext(Dispatchers.IO) { gate.mutex.withLock {
        if (!gate.ready.value || gate.restoring.value) return@withLock
        val task = dao.reminder(id) ?: return@withLock
        if (task.delivered || task.dueAt > clock.millis()) return@withLock
        val s = settings.read(); val state = dao.state(); val today = LocalDate.now(clock).toString()
        var valid = task.epoch == state.epoch && reminderStillTimely(task.dueAt, clock.millis()) && s.notifications && allowed()
        var title = "啊飞记记"; var body = ""
        if (task.objectId == "quota") {
            val quota = records.quotaStatus(LocalDate.parse(task.day))
            valid = valid && task.day == today && quota.quota?.meta?.version == task.recordVersion && quota.quota?.remind == true && quota.excessSignal > 0
            title = "配额提醒"; body = quota.categories.filter { it.over > 0 }.takeIf { it.isNotEmpty() }?.joinToString("；") { "${it.category}已超出限额 ¥${Money.format(it.over)}" } ?: "这段时间已超出总配额 ¥${Money.format(quota.over)}，记账里可以查看。"
        } else {
            val plan = dao.plan(task.objectId)
            valid = valid && currentObject(task, state.epoch, today)
            title = "计划时间到了"; body = plan?.title.orEmpty()
        }
        if (s.dndEnabled && inQuietHours(LocalTime.now(clock), LocalTime.parse(s.dndStart), LocalTime.parse(s.dndEnd))) valid = false
        if (valid) {
            val openIntent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP).setData(android.net.Uri.parse("afei://open/${android.net.Uri.encode(id)}"))
                .putExtra("openKind", if (task.objectId == "quota") "quota" else "plan").putExtra("openId", task.objectId)
            val open = PendingIntent.getActivity(context, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val notification = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_app).setContentTitle(title)
                .setContentText(body).setStyle(NotificationCompat.BigTextStyle().bigText(body)).setOnlyAlertOnce(true).setAutoCancel(true).setContentIntent(open).build()
            try { manager.notify(id, 0, notification) } catch (_: SecurityException) { /* Permission may be revoked between checks. */ }
        }
        dao.put(task.copy(pending = false, delivered = true))
        alarm.cancel(pending(id))
    } }

    companion object { const val CHANNEL = "afei-life-v1" }
}

class ReminderWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val entry = dagger.hilt.android.EntryPointAccessors.fromApplication(applicationContext, ReminderEntryPoint::class.java)
        entry.gate().ready.first { it }
        return runCatching { entry.coordinator().reconcile(); Result.success() }.getOrElse { Result.retry() }
    }
}
