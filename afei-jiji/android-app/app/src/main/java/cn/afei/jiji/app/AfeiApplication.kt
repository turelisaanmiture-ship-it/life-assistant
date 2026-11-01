package cn.afei.jiji.app

import android.app.Application
import cn.afei.jiji.data.local.AppDatabase
import cn.afei.jiji.data.local.AppMeta
import cn.afei.jiji.data.local.writeTransaction
import cn.afei.jiji.data.settings.SettingsStore
import cn.afei.jiji.domain.WriteGate
import cn.afei.jiji.domain.MemoryPrivacy
import cn.afei.jiji.platform.BackupService
import cn.afei.jiji.platform.ReminderCoordinator
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

@HiltAndroidApp
class AfeiApplication : Application() {
    @Inject lateinit var database: AppDatabase
    @Inject lateinit var settings: SettingsStore
    @Inject lateinit var gate: WriteGate
    @Inject lateinit var backup: BackupService
    @Inject lateinit var reminders: ReminderCoordinator
    @Inject lateinit var privacy: MemoryPrivacy
    override fun onCreate() {
        super.onCreate()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching {
                val dao = database.dao()
                dao.initialize(AppMeta(epoch = UUID.randomUUID().toString()))
                backup.recoverBeforeOpening()
                privacy.erase(dao.exclusions())
                settings.read()
                database.writeTransaction {
                    val state = dao.state()
                    dao.put(state.copy(generation = state.generation + 1))
                    dao.unfinishedTurns().forEach { dao.put(it.copy(state = "interrupted", error = "上次操作已中断，等待你主动继续；已提交内容保留原回执")) }
                }
                gate.ready()
                reminders.start()
            }.onFailure { gate.fail("本地数据准备失败，请重试。已有记录不会被清除。") }
        }
    }
}
