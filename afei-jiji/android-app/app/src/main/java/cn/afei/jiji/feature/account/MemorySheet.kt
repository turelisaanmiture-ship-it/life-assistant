package cn.afei.jiji.feature.account

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.afei.jiji.app.*
import cn.afei.jiji.data.local.*
import cn.afei.jiji.domain.MemorySlot

@OptIn(ExperimentalLayoutApi::class)
@Composable fun MemorySheet(vm: AccountViewModel, close: () -> Unit) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    var filter by remember { mutableStateOf("全部") }
    val memories by vm.memories.collectAsStateWithLifecycle()
    val today by vm.today.collectAsStateWithLifecycle()
    val evidence by vm.evidence.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    var edit by remember { mutableStateOf<Memory?>(null) }; var editing by remember { mutableStateOf(false) }
    var forget by remember { mutableStateOf<Memory?>(null) }
    var text by remember(edit?.meta?.id, editing) { mutableStateOf(edit?.content.orEmpty()) }
    var kind by remember(edit?.meta?.id, editing) { mutableStateOf(if (edit?.kind == MemoryKind.UNCONFIRMED) MemoryKind.UNCONFIRMED else MemoryKind.FACT) }
    var slot by remember(edit?.meta?.id, editing) { mutableStateOf(edit?.slot) }
    var validUntil by remember(edit?.meta?.id, editing) { mutableStateOf(edit?.windowEnd.orEmpty()) }
    var slotMenu by remember(edit?.meta?.id, editing) { mutableStateOf(false) }
    val footer: (@Composable ColumnScope.() -> Unit)? = if (editing) { {
        Button(onClick = { vm.correctMemory(edit, text, kind, slot, validUntil.takeIf { it.isNotBlank() }) { editing = false } }, enabled = text.isNotBlank() && "memory-edit" !in busy, modifier = Modifier.fillMaxWidth()) { Text("保存") }
        TextButton(onClick = { editing = false }, enabled = "memory-edit" !in busy, modifier = Modifier.fillMaxWidth()) { Text("取消") }
    } } else null
    AppSheet(if (editing) if (edit == null) "亲自补充记忆" else "按你的说明纠正" else "记忆", { if (editing) editing = false else close() }, footer = footer) {
        if (editing) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Field("你的说明", text, { text = it.take(1000) }, singleLine = false)
                DateField("有效期至（留空为长期）", validUntil, { validUntil = it }, optional = true)
                Text("临时出差、夜班等可以设置结束日期，到期后不再作为回复背景；原始记录保留。", color = Muted)
                ChoiceRow(listOf(MemoryKind.FACT to "我明确说的", MemoryKind.UNCONFIRMED to "暂未确认"), kind) { kind = it }
                if (kind == MemoryKind.FACT) Box {
                    TextButton(onClick = { slotMenu = true }, enabled = edit?.slot == null) { Text("类别：${MemorySlot.labels[slot] ?: "其他记忆"}", fontSize = 14.sp) }
                    DropdownMenu(expanded = slotMenu, onDismissRequest = { slotMenu = false }) {
                        DropdownMenuItem(text = { Text("其他记忆") }, onClick = { slot = null; slotMenu = false })
                        MemorySlot.labels.forEach { (key, label) -> DropdownMenuItem(text = { Text(label) }, onClick = { slot = key; slotMenu = false }) }
                    }
                }
                if (kind == MemoryKind.FACT && slot != null) Text("同一项个人资料会更新旧值；多个兴趣、忌口或目标请分开保存为其他记忆。", fontSize = 12.sp, color = Muted)
                Text("这次主动说明会作为新依据，不会改动原始账目、字条或聊天。", fontSize = 12.sp, color = Muted)
            }
        } else {
            val visible = memories.filter { m ->
                val active = m.valid && (m.windowEnd == null || m.windowEnd >= today.toString())
                when (filter) { "个人资料" -> active && m.kind == MemoryKind.FACT && m.slot != null; "重要事情与偏好" -> active && m.kind == MemoryKind.FACT && m.slot == null; "行为观察" -> active && m.kind == MemoryKind.OBSERVATION; "待确认" -> active && m.kind == MemoryKind.UNCONFIRMED; "已失效" -> !active; else -> true }
            }.sortedByDescending { it.meta.updatedAt }
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(top = 8.dp, bottom = 25.dp)) {
            item {
            Column(Modifier.fillMaxWidth().background(Soft, RoundedCornerShape(20.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(38.dp).background(Color.White, RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) { ReiconIcon("ai") }
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        Text("让管家慢慢了解你", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Text(if (settings.memoryActive) "记忆已开启" else "记忆已关闭", fontSize = 12.sp, color = Muted)
                    }
                    Switch(checked = settings.memoryActive, enabled = "settings" !in busy,
                        onCheckedChange = { value -> vm.updateSettings { it.copy(memoryEnabled = value, allowedModules = if (value) it.allowedModules + "memory" else it.allowedModules) } },
                        modifier = Modifier.semantics { contentDescription = "启用记忆" })
                }
                Text(if (settings.memoryActive) "只记有依据的重要事情、偏好和习惯。记忆是参考，账目、计划等以 App 内的实际数据为准。" else "关闭后不读取或生成长期个人记忆；当前保留的聊天仍可检索和回读，也能查账、安排计划。已有记忆由你管理。", fontSize = 13.sp, color = Forest, lineHeight = 21.sp)
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("关于你 · ${memories.count { it.valid && (it.windowEnd == null || it.windowEnd >= today.toString()) && it.kind != MemoryKind.UNCONFIRMED }} 条有效记忆", Modifier.weight(1f), color = Muted, fontSize = 12.sp)
                TextButton(onClick = { edit = null; editing = true }) { Text("亲自补充", fontSize = 13.sp) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                listOf("全部", "个人资料", "重要事情与偏好", "行为观察", "待确认", "已失效").forEach { label -> FilterChip(selected = filter == label, onClick = { filter = label }, label = { Text(label, fontSize = 12.sp) }) }
            }
            }
                if (visible.isEmpty()) item {
                    Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(18.dp)).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        ReiconIcon("note", Modifier.size(32.dp), Muted)
                        Text(if (memories.isEmpty()) "重要的事，慢慢记" else "这里暂时没有记忆", fontSize = 17.sp, modifier = Modifier.padding(top = 12.dp))
                        Text(if (memories.isEmpty()) "开启后，管家会在聊天中记下你明确说过的长期偏好、重要事情和回复习惯。你也可以亲自补充。" else "换个分类看看，或补充一件你希望管家记住的事。", fontSize = 13.sp, color = Muted, lineHeight = 22.sp, modifier = Modifier.padding(top = 8.dp))
                    }
                }
                item { TextButton(onClick = vm::reorganize, enabled = "reorganize" !in busy && settings.memoryActive) { Text("按现有记录重整", fontSize = 12.sp) } }
                items(visible, key = { it.meta.id }) { memory -> Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(18.dp)).padding(16.dp)) {
                    val valid = memory.valid && (memory.windowEnd == null || memory.windowEnd >= today.toString())
                    Text(when (memory.kind) { MemoryKind.FACT -> "明确说过 · ${if (memory.slot == "reply_style") "说话与回复偏好" else if (memory.slot != null) "个人资料" else "重要事情与偏好"}"; MemoryKind.OBSERVATION -> "记录显示 · 行为观察"; MemoryKind.UNCONFIRMED -> "待确认 · 不用于自动回复" } + if (valid) "" else " · 已失效", fontSize = 12.sp, color = Muted)
                    Text(memory.content, fontSize = 16.sp, lineHeight = 25.sp, modifier = Modifier.padding(top = 7.dp))
                    memory.slot?.let { Text("个人资料 · ${MemorySlot.labels[it]}", fontSize = 12.sp, color = Muted, modifier = Modifier.padding(top = 6.dp)) }
                    Text("更新于 ${timeText(memory.meta.updatedAt, memory.meta.updatedZone)}", fontSize = 12.sp, color = Muted, modifier = Modifier.padding(top = 6.dp))
                    if (memory.kind == MemoryKind.OBSERVATION) memory.windowStart?.let { Text("观察窗口 $it — ${memory.windowEnd}", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 7.dp)) }
                    else Text(memory.windowEnd?.let { if (it < today.toString()) "已到期：$it" else "有效至 $it" } ?: "长期有效", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 7.dp))
                    FlowRow { TextButton(onClick = { vm.showEvidence(memory) }) { Text("查看依据", fontSize = 12.sp) }; TextButton(onClick = { edit = memory; editing = true }) { Text("纠正", fontSize = 12.sp) }; TextButton(onClick = { forget = memory }) { Text("忘记", fontSize = 12.sp) } }
                } }
            }
        }
    }
    forget?.let { memory -> AlertDialog(onDismissRequest = { forget = null }, title = { Text("忘记这条记忆？") }, text = { Text("清除这条记忆及其引用，不会删除原始记录。不会立刻从相同依据重新生成。", fontSize = 16.sp) }, confirmButton = { TextButton(onClick = { vm.forget(memory); forget = null }) { Text("确认忘记") } }, dismissButton = { TextButton(onClick = { forget = null }) { Text("取消") } }) }
    evidence?.let { (memory, refs) -> AlertDialog(onDismissRequest = { vm.evidence.value = null }, title = { Text("记忆依据") }, text = { Column(Modifier.verticalScroll(rememberScrollState())) {
        Text(memory.content, fontSize = 16.sp)
        refs.forEach { ref -> HorizontalDivider(Modifier.padding(vertical = 12.dp)); val r = ref.source
            Text(if (ref.reference.sourceType == "manual") "你在记忆页主动提供或纠正" else if (r == null || r.meta.deletedAt != null || r.meta.version != ref.reference.sourceVersion) "原依据已经删除或修改，不再有效" else "有效依据 · ${ref.reference.module}", fontSize = 12.sp, color = Muted)
            if (r != null) { Text(recordText(r), fontSize = 14.sp, lineHeight = 24.sp, modifier = Modifier.padding(top = 7.dp)); Text("原记录时间：${timeText(r.meta.createdAt, r.meta.createdZone)}", color = Muted) }
        }
    } }, confirmButton = { TextButton(onClick = { vm.evidence.value = null }) { Text("关闭") } }) }
}
