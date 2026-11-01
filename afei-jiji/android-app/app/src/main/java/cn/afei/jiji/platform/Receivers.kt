package cn.afei.jiji.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

// Dispatch is connected to the reminder coordinator after storage validation.
class ReminderReceiver : BroadcastReceiver() { override fun onReceive(context: Context, intent: Intent) = Unit }
class ReconcileReceiver : BroadcastReceiver() { override fun onReceive(context: Context, intent: Intent) = Unit }
