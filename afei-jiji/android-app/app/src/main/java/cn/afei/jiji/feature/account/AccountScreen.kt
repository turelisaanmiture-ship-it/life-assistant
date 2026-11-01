package cn.afei.jiji.feature.account

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.afei.jiji.app.*
import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.AppSettings
import cn.afei.jiji.platform.BackupPreview
import cn.afei.jiji.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

@Composable fun SettingRow(icon: String, title: String, value: String = "", onClick: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 57.dp).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        SketchIcon(icon, Modifier.size(18.dp)); Text(title, fontSize = 12.sp, modifier = Modifier.weight(1f).padding(start = 12.dp))
        if (trailing != null) trailing() else { Text(value, fontSize = 10.sp, color = Muted); SketchIcon("next", Modifier.padding(start = 7.dp).size(16.dp), Muted) }
    }
}
@Composable private fun SettingGroup(content: @Composable ColumnScope.() -> Unit) { Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(16.dp)), content = content) }

@Composable fun AccountScreen(vm: AccountViewModel, onOpen: (String) -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val key by vm.hasKey.collectAsStateWithLifecycle()
    var permissionEpoch by rememberSaveable { mutableStateOf<String?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> permissionEpoch?.let { epoch -> vm.updateSettings(epoch) { it.copy(notifications = granted) } }; permissionEpoch = null }
    fun toggleNotifications() { if (s.notifications) vm.updateSettings { it.copy(notifications = false) } else if (Build.VERSION.SDK_INT >= 33) { permissionEpoch = vm.currentEpoch(); if (permissionEpoch != null) permission.launch(Manifest.permission.POST_NOTIFICATIONS) } else vm.updateSettings { it.copy(notifications = true) } }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        PageHeader("我的", "让这里用起来，更像你自己的")
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 22.dp)) {
            Row(Modifier.padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(54.dp).background(Soft, RoundedCornerShape(20.dp)), contentAlignment = Alignment.Center) { SketchIcon("me", Modifier.size(28.dp)) }
                Column(Modifier.padding(start = 13.dp)) { Text("我的日常", fontSize = 17.sp, fontWeight = FontWeight.SemiBold); Text("记录在这里，习惯由你决定。", fontSize = 10.sp, color = Muted, modifier = Modifier.padding(top = 5.dp)) }
            }
            SmallSection("管家与 AI")
            SettingGroup {
                SettingRow("key", "AI 服务接入", if (key && s.externalAiAcknowledged) s.model.ifBlank { "尚未选模型" } else "未接入", { onOpen("api") })
                SettingRow("ai", "管家的性格", "熟人式 · 可自定义", { onOpen("persona") })
                SettingRow("health", "它记得的我", "查看、纠正和遗忘", { onOpen("memory") })
            }
            SmallSection("使用习惯")
            SettingGroup {
                SettingRow("bell", "后台通知", onClick = ::toggleNotifications, trailing = { Switch(s.notifications, onCheckedChange = { toggleNotifications() }, modifier = Modifier.height(33.dp)) })
                SettingRow("plan", "免打扰时段", if (s.dndEnabled) "${s.dndStart} — ${s.dndEnd}" else "未启用", { onOpen("quiet") })
                SettingRow("more", "默认打开的页面", MainTab.entries.firstOrNull { it.name.lowercase() == s.defaultPage }?.label ?: "AI 管家", { onOpen("default") })
            }
            SmallSection("记录与追溯")
            SettingGroup {
                SettingRow("plan", "历史操控账本", "添加、修改、删除", { onOpen("history") })
                SettingRow("backup", "回收站", "找回误删记录", { onOpen("trash") })
            }
            SmallSection("数据与备份")
            SettingGroup {
                SettingRow("backup", "导出本地备份", "记录、聊天和印象", { onOpen("export") })
                SettingRow("backup", "恢复备份", "先查看，再恢复", { onOpen("import") })
                SettingRow("backup", "恢复前的副本", "保存副本或撤回恢复", { onOpen("restore-point") })
                Row(Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically) { SketchIcon("plan", Modifier.size(17.dp)); Column(Modifier.padding(start = 13.dp)) { Text("日期显示到分钟", fontSize = 11.sp); Text("记录发生时间和实际操作时间分别保留", fontSize = 9.sp, color = Muted, modifier = Modifier.padding(top = 5.dp)) } }
            }
            Text("个人使用 · 本地记录", color = Muted, fontSize = 10.sp, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 24.dp))
            TextButton(onClick = { onOpen("licenses") }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("版本 ${BuildConfig.VERSION_NAME} · 开源许可", color = Muted, fontSize = 9.sp) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun AppSheet(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Paper, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.93f).padding(horizontal = 20.dp).imePadding()) {
            Row(verticalAlignment = Alignment.CenterVertically) { Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f)); IconButton(onClick = onDismiss) { SketchIcon("close", Modifier.size(18.dp)) } }
            Spacer(Modifier.height(12.dp)); content()
        }
    }
}

@Composable fun AccountOverlays(vm: AccountViewModel, page: String?, close: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val stage by vm.backup.stage.collectAsStateWithLifecycle()
    val preview by vm.restorePreview.collectAsStateWithLifecycle()
    var exportOld by remember { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri -> if (uri != null) vm.export(uri, exportOld); close() }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.preview(uri); close() }
    LaunchedEffect(page) { when (page) {
        "export" -> { exportOld = false; export.launch("啊飞记记-${LocalDate.now()}.zip") }
        "import" -> restore.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed"))
    } }
    when (page) {
        "api" -> ApiSheet(vm, s, close)
        "memory" -> MemorySheet(vm, close)
        "history" -> HistorySheet(vm, close)
        "trash" -> TrashSheet(vm, close)
        "licenses" -> {
            val context = LocalContext.current
            val text by produceState<String?>(null) { value = withContext(Dispatchers.IO) { runCatching { context.assets.open("open-source-notices.txt").bufferedReader().use { it.readText() } }.getOrDefault("许可文件未能读取，请重新打开。") } }
            AppSheet("版本与开源许可", close) {
                Text("啊飞记记 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", fontSize = 13.sp)
                Text(text ?: "正在读取许可…", fontSize = 10.sp, lineHeight = 17.sp, modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 15.dp))
            }
        }
        "persona" -> {
            var value by rememberSaveable { mutableStateOf(s.personality) }
            AppSheet("管家的性格", close) { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("像你熟悉的朋友，可以直率、开玩笑，也懂得收住。性格影响之后的真实回复。", fontSize = 12.sp, color = Muted)
                Field("希望它怎样和你说话", value, { value = it.take(2000) }, singleLine = false)
                Button(onClick = { vm.updateSettings { it.copy(personality = value.trim()) }; close() }, enabled = value.isNotBlank()) { Text("保存性格") }
            } }
        }
        "default" -> AppSheet("默认打开的页面", close) { MainTab.entries.forEach { tab -> Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).clickable { vm.updateSettings { it.copy(defaultPage = tab.name.lowercase()) }; close() }, verticalAlignment = Alignment.CenterVertically) {
            RadioButton(s.defaultPage == tab.name.lowercase(), onClick = { vm.updateSettings { it.copy(defaultPage = tab.name.lowercase()) }; close() }); Text(tab.label, fontSize = 12.sp)
        } } }
        "quiet" -> {
            var enabled by rememberSaveable { mutableStateOf(s.dndEnabled) }; var from by rememberSaveable { mutableStateOf(s.dndStart) }; var until by rememberSaveable { mutableStateOf(s.dndEnd) }; var error by remember { mutableStateOf<String?>(null) }
            AppSheet("免打扰时段", close) { Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) { Text("启用免打扰", Modifier.weight(1f)); Switch(enabled, { enabled = it }) }
                TimeField("从", from, { from = it }); TimeField("到", until, { until = it })
                Text("支持跨午夜。时段内不发送主动提醒；相同开始和结束表示不限制时段。", fontSize = 11.sp, color = Muted)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button(onClick = { runCatching { java.time.LocalTime.parse(from); java.time.LocalTime.parse(until) }.onSuccess { vm.updateSettings { it.copy(dndEnabled = enabled, dndStart = from, dndEnd = until) }; close() }.onFailure { error = "请填写有效时分" } }) { Text("保存") }
            } }
        }
        "restore-point" -> AppSheet("恢复前的副本", close) {
            Text("每次替换前会保留一份本机副本。恢复后没有新增记录或修改设置时，可以直接撤回；也可以先保存副本，再按普通备份校验恢复。", fontSize = 12.sp, lineHeight = 22.sp, color = Muted)
            Spacer(Modifier.height(18.dp)); Button(onClick = { exportOld = true; export.launch("啊飞记记-恢复前副本-${LocalDate.now()}.zip") }) { Text("保存副本") }
            TextButton(onClick = { vm.undoRestore(); close() }, enabled = "backup-restore" !in busy) { Text("撤回上次恢复") }
        }
    }
    if (preview != null) BackupConfirmation(preview!!, "backup-restore" in busy, { vm.restoreBackup(it) }, vm::cancelPreview)
    if (stage != null) AlertDialog(onDismissRequest = { if (stage!!.contains("可取消")) vm.cancelBackupWork() }, title = { Text("数据与备份") }, text = { Column { Text(stage!!, fontSize = 12.sp); LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 15.dp)) } },
        confirmButton = { if (stage!!.contains("可取消")) TextButton(onClick = vm::cancelBackupWork) { Text("取消") } })
}

@Composable private fun BackupConfirmation(preview: BackupPreview, busy: Boolean, confirm: (Boolean) -> Unit, cancel: () -> Unit) {
    var memories by rememberSaveable(preview.id) { mutableStateOf(false) }
    AlertDialog(onDismissRequest = { if (!busy) cancel() }, title = { Text("已验证这份备份") }, text = { Column(Modifier.verticalScroll(rememberScrollState())) {
        Text("创建于 ${timeText(preview.createdAt)}\n确认后替换业务数据和设置，并保留恢复前副本。API 密钥需要本机重新配置或核对。", fontSize = 12.sp, lineHeight = 20.sp)
        preview.counts.forEach { (name, count) -> if (count > 0) Text("$name：$count", fontSize = 11.sp, modifier = Modifier.padding(top = 5.dp)) }
        Row(Modifier.fillMaxWidth().clickable { memories = !memories }, verticalAlignment = Alignment.CenterVertically) { Checkbox(memories, { memories = it }); Text("同时恢复备份中的印象", fontSize = 11.sp) }
        Text("已遗忘内容不会从旧备份回来。未勾选时保留当前印象，再按恢复后的依据重新核对有效性。", fontSize = 10.sp, color = Muted)
    } }, confirmButton = { Button(onClick = { confirm(memories) }, enabled = !busy) { Text("确认替换") } }, dismissButton = { TextButton(onClick = cancel, enabled = !busy) { Text("取消") } })
}
