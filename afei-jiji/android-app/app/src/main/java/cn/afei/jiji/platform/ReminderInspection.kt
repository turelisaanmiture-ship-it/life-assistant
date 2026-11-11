package cn.afei.jiji.platform

import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationManagerCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

data class ReminderEnvironment(val notificationsAllowed: Boolean?, val channelEnabled: Boolean?, val scheduledIds: Set<String>?)
fun interface ReminderInspection { fun snapshot(): ReminderEnvironment }
object UnavailableReminderInspection : ReminderInspection {
    override fun snapshot() = ReminderEnvironment(null, null, null)
}

/** Read-only. This interface cannot request permissions or change user settings. */
class AndroidReminderInspection @Inject constructor(@ApplicationContext private val context: Context) : ReminderInspection {
    override fun snapshot(): ReminderEnvironment {
        val manager = context.getSystemService(NotificationManager::class.java)
        return ReminderEnvironment(NotificationManagerCompat.from(context).areNotificationsEnabled(),
            manager.getNotificationChannel(ReminderCoordinator.CHANNEL)?.let { it.importance != NotificationManager.IMPORTANCE_NONE },
            context.getSharedPreferences("scheduled-reminders", Context.MODE_PRIVATE).getStringSet("ids", emptySet())?.toSet())
    }
}
