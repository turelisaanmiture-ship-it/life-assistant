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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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

@Composable fun SettingRow(icon: String, title: String, value: String = "", onClick: () -> Unit, trailing: (@Composable () -> Unit)? = null, number: Int? = null, hint: String = "") {
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).bouncyClickable(pressedScale = .985f, onClick = onClick).padding(horizontal = 4.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        // Settings read like the reference's contents page: a number, the entry, and its current value on the right.
        if (number != null) Text("%02d".format(number), fontFamily = Display, fontSize = 16.sp, color = Ink.copy(alpha = .75f), modifier = Modifier.width(34.dp))
        else ReiconIcon(icon, Modifier.size(20.dp))
        Column(Modifier.weight(1f).padding(start = if (number != null) 2.dp else 12.dp, end = 10.dp)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            if (hint.isNotBlank()) Text(hint, fontSize = 12.sp, color = Muted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
        }
        if (value.isNotBlank()) Text(value, fontSize = 14.sp, color = Ink.copy(alpha = .78f), maxLines = 2, overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(1f, fill = false).widthIn(max = 180.dp).padding(end = 8.dp))
        if (trailing != null) trailing() else Text("→", fontSize = 16.sp, color = Ink.copy(alpha = .7f))
    }
}
// Like the reference, the contents list sits straight on the page between hairlines, with no card around it.
@Composable private fun SettingGroup(content: @Composable ColumnScope.() -> Unit) { Column(Modifier.fillMaxWidth(), content = content) }
@Composable private fun ColumnScope.Rule() { Box(Modifier.fillMaxWidth().height(1.dp).background(Line)) }
@Composable private fun paperSwitchColors() = SwitchDefaults.colors(checkedThumbColor = CardPaper, checkedTrackColor = Rust, uncheckedThumbColor = Kraft, uncheckedTrackColor = Soft, uncheckedBorderColor = Line)

@Composable fun AccountScreen(vm: AccountViewModel, onSearch: (() -> Unit)? = null, onOpen: (String) -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val key by vm.hasKey.collectAsStateWithLifecycle()
    val streak by vm.streak.collectAsStateWithLifecycle()
    var permissionEpoch by rememberSaveable { mutableStateOf<String?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> permissionEpoch?.let { epoch -> vm.updateSettings(epoch) { it.copy(notifications = granted) } }; permissionEpoch = null }
    fun toggleNotifications() { if (s.notifications) vm.updateSettings { it.copy(notifications = false) } else if (Build.VERSION.SDK_INT >= 33) { permissionEpoch = vm.currentEpoch(); if (permissionEpoch != null) permission.launch(Manifest.permission.POST_NOTIFICATIONS) } else vm.updateSettings { it.copy(notifications = true) } }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        PageHeader("我的", "让这里用起来，更像你自己的", onSearch = onSearch)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 40.dp)) {
            // Profile card: a torn sheet taped down, a round peach avatar, and the real run of days with records.
            Row(Modifier.padding(top = 16.dp, bottom = 10.dp).fillMaxWidth().washiTape(TapeRust, at = .2f, angle = -7f).paperCard(StickyColors[3].copy(alpha = .45f).compositeOver(CardPaper), seed = 21).padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(64.dp).background(Peach, androidx.compose.foundation.shape.CircleShape).border(2.dp, CardPaper, androidx.compose.foundation.shape.CircleShape), contentAlignment = Alignment.Center) { DrawnAvatar(Modifier.size(60.dp)) }
                Column(Modifier.padding(start = 14.dp).weight(1f)) {
                    Text("我的日常", style = SectionTitleStyle.copy(fontSize = 21.sp, lineHeight = 26.sp))
                    Text("记录在这里，习惯由你决定。", style = NoteHandStyle, modifier = Modifier.padding(top = 4.dp))
                    if (streak > 0) Row(Modifier.padding(top = 8.dp).border(1.dp, Rust.copy(alpha = .35f), ChipShape).background(Peach.copy(alpha = .35f), ChipShape).padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("连续记录", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Ink)
                        Box(Modifier.padding(horizontal = 8.dp).width(1.dp).height(12.dp).background(Rust.copy(alpha = .35f)))
                        Text("$streak 天", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Rust)
                    }
                }
            }
            SettingGroup {
                SettingRow("key", "AI 服务接入", if (key && s.externalAiAcknowledged) s.model.ifBlank { "尚未选模型" } else "未接入", { onOpen("api") }, number = 1)
                Rule(); SettingRow("ai", "管家的性格", onClick = { onOpen("persona") }, number = 2)
                Rule(); SettingRow("health", "记忆", if (s.memoryActive) "已开启" else "已关闭", { onOpen("memory") }, number = 3)
                Rule(); SettingRow("bell", "后台通知", onClick = ::toggleNotifications, trailing = { Switch(s.notifications, onCheckedChange = { toggleNotifications() }, modifier = Modifier.height(33.dp), colors = paperSwitchColors()) }, number = 4)
                Rule(); SettingRow("plan", "免打扰时段", if (s.dndEnabled) "${s.dndStart}-${s.dndEnd}" else "未启用", { onOpen("quiet") }, number = 5)
                Rule(); SettingRow("more", "默认打开的页面", MainTab.entries.firstOrNull { it.name.lowercase() == s.defaultPage }?.label ?: "AI 管家", { onOpen("default") }, number = 6)
                Rule()
            }
            SmallSection("记录与追溯")
            SettingGroup {
                SettingRow("plan", "历史操控账本", hint = "添加、修改、删除", onClick = { onOpen("history") }, number = 7)
                Rule(); SettingRow("backup", "回收站", hint = "找回误删记录", onClick = { onOpen("trash") }, number = 8)
            }
            SmallSection("数据与备份")
            SettingGroup {
                SettingRow("backup", "导出本地备份", hint = "记录、聊天和印象", onClick = { onOpen("export") }, number = 9)
                Rule(); SettingRow("backup", "恢复备份", hint = "先查看，再恢复", onClick = { onOpen("import") }, number = 10)
                Rule(); SettingRow("backup", "恢复前的副本", hint = "保存副本或撤回恢复", onClick = { onOpen("restore-point") }, number = 11)
                Rule()
                Row(Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically) { ReiconIcon("plan", Modifier.size(17.dp), Kraft); Column(Modifier.padding(start = 13.dp)) { Text("日期显示到分钟", fontSize = 14.sp); Text("记录发生时间和实际操作时间分别保留", fontSize = 12.sp, color = Muted, modifier = Modifier.padding(top = 5.dp)) } }
            }
            Text("— 个人使用 · 本地记录 —", style = KickerStyle, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 24.dp))
            TextButton(onClick = { onOpen("licenses") }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("版本 ${BuildConfig.VERSION_NAME} · 开源许可", color = Muted, fontSize = 12.sp) }
        }
    }
}

@Composable fun AppSheet(title: String, onDismiss: () -> Unit, footer: (@Composable ColumnScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    SheetFrame(title, onDismiss, footer = footer, content = content)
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
                Text("啊飞记记 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", fontSize = 18.sp)
                Text(text ?: "正在读取许可…", fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 15.dp))
            }
        }
        "persona" -> PersonaSheet(vm, s, close)
        "default" -> AppSheet("默认打开的页面", close) { Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { MainTab.entries.forEach { tab -> Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).clickable { vm.updateSettings { it.copy(defaultPage = tab.name.lowercase()) }; close() }, verticalAlignment = Alignment.CenterVertically) {
            RadioButton(s.defaultPage == tab.name.lowercase(), onClick = { vm.updateSettings { it.copy(defaultPage = tab.name.lowercase()) }; close() }); Text(tab.label, fontSize = 16.sp)
        } } } }
        "quiet" -> {
            var enabled by rememberSaveable { mutableStateOf(s.dndEnabled) }; var from by rememberSaveable { mutableStateOf(s.dndStart) }; var until by rememberSaveable { mutableStateOf(s.dndEnd) }; var error by remember { mutableStateOf<String?>(null) }
            AppSheet("免打扰时段", close, footer = {
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button(onClick = { runCatching { java.time.LocalTime.parse(from); java.time.LocalTime.parse(until) }.onSuccess { vm.updateSettings { it.copy(dndEnabled = enabled, dndStart = from, dndEnd = until) }; close() }.onFailure { error = "请填写有效时分" } }, modifier = Modifier.fillMaxWidth()) { Text("保存") }
            }) { Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) { Text("启用免打扰", Modifier.weight(1f)); Switch(enabled, { enabled = it }) }
                TimeField("从", from, { from = it }); TimeField("到", until, { until = it })
                Text("支持跨午夜。时段内不发送主动提醒；相同开始和结束表示不限制时段。", fontSize = 14.sp, color = Muted)
            } }
        }
        "restore-point" -> AppSheet("恢复前的副本", close) { Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Text("每次替换前会保留一份本机副本。恢复后没有新增记录或修改设置时，可以直接撤回；也可以先保存副本，再按普通备份校验恢复。", fontSize = 16.sp, lineHeight = 22.sp, color = Muted)
            Spacer(Modifier.height(18.dp)); Button(onClick = { exportOld = true; export.launch("啊飞记记-恢复前副本-${LocalDate.now()}.zip") }) { Text("保存副本") }
            TextButton(onClick = { vm.undoRestore(); close() }, enabled = "backup-restore" !in busy) { Text("撤回上次恢复") }
        } }
    }
    if (preview != null) BackupConfirmation(preview!!, "backup-restore" in busy, { vm.restoreBackup(it) }, vm::cancelPreview)
    if (stage != null) AlertDialog(onDismissRequest = { if (stage!!.contains("可取消")) vm.cancelBackupWork() }, title = { Text("数据与备份") }, text = { Column { Text(stage!!, fontSize = 16.sp); LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 15.dp)) } },
        confirmButton = { if (stage!!.contains("可取消")) TextButton(onClick = vm::cancelBackupWork) { Text("取消") } })
}

@Composable private fun BackupConfirmation(preview: BackupPreview, busy: Boolean, confirm: (Boolean) -> Unit, cancel: () -> Unit) {
    var memories by rememberSaveable(preview.id) { mutableStateOf(false) }
    AlertDialog(onDismissRequest = { if (!busy) cancel() }, title = { Text("已验证这份备份") }, text = { Column(Modifier.verticalScroll(rememberScrollState())) {
        Text("创建于 ${timeText(preview.createdAt)}\n确认后替换业务数据和设置，并保留恢复前副本。API 密钥需要本机重新配置或核对。", fontSize = 16.sp, lineHeight = 25.sp)
        preview.counts.forEach { (name, count) -> if (count > 0) Text("$name：$count", fontSize = 14.sp, modifier = Modifier.padding(top = 5.dp)) }
        Row(Modifier.fillMaxWidth().clickable { memories = !memories }, verticalAlignment = Alignment.CenterVertically) { Checkbox(memories, { memories = it }); Text("同时恢复备份中的印象", fontSize = 14.sp) }
        Text("已遗忘内容不会从旧备份回来。未勾选时保留当前印象，再按恢复后的依据重新核对有效性。", fontSize = 12.sp, color = Muted)
    } }, confirmButton = { Button(onClick = { confirm(memories) }, enabled = !busy) { Text("确认替换") } }, dismissButton = { TextButton(onClick = cancel, enabled = !busy) { Text("取消") } })
}

/** A small hand-drawn portrait for the profile card, in the page's warm inks; it stands for the user and shows no data. */
@Composable private fun DrawnAvatar(modifier: Modifier = Modifier) {
    androidx.compose.foundation.Canvas(modifier.clip(androidx.compose.foundation.shape.CircleShape).clearAndSetSemantics { }) {
        val w = size.width; val h = size.height
        val skin = Color(0xFFF6D3B3); val hair = Color(0xFF5A3424); val shirt = Color(0xFFE9884E); val line = Color(0xFF4B2A1C)
        drawRect(Color(0xFFF9E3CF))
        // Shoulders and collar.
        drawOval(shirt, topLeft = androidx.compose.ui.geometry.Offset(w * .12f, h * .74f), size = androidx.compose.ui.geometry.Size(w * .76f, h * .5f))
        drawRect(skin, topLeft = androidx.compose.ui.geometry.Offset(w * .43f, h * .62f), size = androidx.compose.ui.geometry.Size(w * .14f, h * .14f))
        // Hair behind, face, then a fringe.
        drawOval(hair, topLeft = androidx.compose.ui.geometry.Offset(w * .22f, h * .12f), size = androidx.compose.ui.geometry.Size(w * .56f, h * .56f))
        drawOval(skin, topLeft = androidx.compose.ui.geometry.Offset(w * .27f, h * .22f), size = androidx.compose.ui.geometry.Size(w * .46f, h * .48f))
        drawArc(hair, 180f, 180f, true, topLeft = androidx.compose.ui.geometry.Offset(w * .25f, h * .14f), size = androidx.compose.ui.geometry.Size(w * .5f, h * .3f))
        // Eyes, cheeks and a smile.
        drawCircle(line, w * .028f, androidx.compose.ui.geometry.Offset(w * .41f, h * .44f))
        drawCircle(line, w * .028f, androidx.compose.ui.geometry.Offset(w * .59f, h * .44f))
        drawCircle(Color(0xFFF0A08A).copy(alpha = .7f), w * .04f, androidx.compose.ui.geometry.Offset(w * .36f, h * .52f))
        drawCircle(Color(0xFFF0A08A).copy(alpha = .7f), w * .04f, androidx.compose.ui.geometry.Offset(w * .64f, h * .52f))
        drawArc(line, 20f, 140f, false, topLeft = androidx.compose.ui.geometry.Offset(w * .43f, h * .47f), size = androidx.compose.ui.geometry.Size(w * .14f, h * .1f),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = w * .025f, cap = androidx.compose.ui.graphics.StrokeCap.Round))
    }
}
