package cn.afei.jiji.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import cn.afei.jiji.domain.WriteGate
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

@EntryPoint @InstallIn(SingletonComponent::class)
interface ReminderEntryPoint { fun coordinator(): ReminderCoordinator; fun gate(): WriteGate }

private fun BroadcastReceiver.dispatch(context: Context, task: String?) {
    val pending = goAsync()
    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
        try {
            val entry = EntryPointAccessors.fromApplication(context.applicationContext, ReminderEntryPoint::class.java)
            withTimeout(8_000) { entry.gate().ready.first { it }; if (task != null) entry.coordinator().deliver(task); entry.coordinator().reconcile() }
        } finally { pending.finish() }
    }
}
class ReminderReceiver : BroadcastReceiver() { override fun onReceive(context: Context, intent: Intent) = dispatch(context, intent.getStringExtra("task")) }
class ReconcileReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED)) dispatch(context, null)
    }
}
