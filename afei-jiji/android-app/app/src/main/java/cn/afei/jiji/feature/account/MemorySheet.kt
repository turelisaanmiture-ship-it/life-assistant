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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.afei.jiji.app.*
import cn.afei.jiji.data.local.*
import cn.afei.jiji.domain.MemorySlot

@Composable fun MemorySheet(vm: AccountViewModel, close: () -> Unit) {
    val memories by vm.memories.collectAsStateWithLifecycle()
    val today by vm.today.collectAsStateWithLifecycle()
    val evidence by vm.evidence.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    var edit by remember { mutableStateOf<Memory?>(null) }; var editing by remember { mutableStateOf(false) }
    var forget by remember { mutableStateOf<Memory?>(null) }
    AppSheet(if (editing) if (edit == null) "亲自补充印象" else "按你的说明纠正" else "它记得的我", { if (editing) editing = false else close() }) {
        if (editing) {
            var text by remember(edit?.meta?.id) { mutableStateOf(edit?.content.orEmpty()) }
            var kind by remember(edit?.meta?.id) { mutableStateOf(if (edit?.kind == MemoryKind.UNCONFIRMED) MemoryKind.UNCONFIRMED else MemoryKind.FACT) }
            var slot by remember(edit?.meta?.id) { mutableStateOf(edit?.slot) }
            var validUntil by remember(edit?.meta?.id) { mutableStateOf(edit?.windowEnd.orEmpty()) }
            var slotMenu by remember { mutableStateOf(false) }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Field("你的说明", text, { text = it.take(1000) }, singleLine = false)
                DateField("有效期至（留空为长期）", validUntil, { validUntil = it }, optional = true)
                Text("临时出差、夜班等可以设置结束日期，到期后不再作为回复背景；原始记录保留。", color = Muted)
                ChoiceRow(listOf(MemoryKind.FACT to "我明确说的", MemoryKind.UNCONFIRMED to "暂未确认"), kind) { kind = it }
                if (kind == MemoryKind.FACT) Box {
                    TextButton(onClick = { slotMenu = true }, enabled = edit?.slot == null) { Text("类别：${MemorySlot.labels[slot] ?: "其他印象"}", fontSize = 14.sp) }
                    DropdownMenu(expanded = slotMenu, onDismissRequest = { slotMenu = false }) {
                        DropdownMenuItem(text = { Text("其他印象") }, onClick = { slot = null; slotMenu = false })
                        MemorySlot.labels.forEach { (key, label) -> DropdownMenuItem(text = { Text(label) }, onClick = { slot = key; slotMenu = false }) }
                    }
                }
                if (kind == MemoryKind.FACT && slot != null) Text("同一项个人资料会更新旧值；多个兴趣、忌口或目标请分开保存为其他印象。", fontSize = 12.sp, color = Muted)
                Text("这次主动说明会作为新依据，不会改动原始账目、字条或聊天。", fontSize = 12.sp, color = Muted)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { vm.correctMemory(edit, text, kind, slot, validUntil.takeIf { it.isNotBlank() }) { editing = false } }, enabled = text.isNotBlank() && "memory-edit" !in busy) { Text("保存") }
                    TextButton(onClick = { editing = false }, enabled = "memory-edit" !in busy) { Text("取消") }
                }
            }
        } else {
            Text("只根据有效依据了解你。过期和失效印象不会继续用于回复，推测也不会冒充事实。", fontSize = 14.sp, color = Muted, lineHeight = 25.sp)
            Row { TextButton(onClick = { edit = null; editing = true }) { Text("亲自补充", fontSize = 14.sp) }; TextButton(onClick = vm::reorganize, enabled = "reorganize" !in busy) { Text("按现有记录重整", fontSize = 14.sp) } }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 25.dp)) {
                if (memories.isEmpty()) item { EmptyState("还没有印象。你可以亲自补充，也可以在聊天中明确告诉管家。") }
                items(memories, key = { it.meta.id }) { memory -> Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(13.dp)).padding(13.dp)) {
                    val valid = memory.valid && (memory.windowEnd == null || memory.windowEnd >= today.toString())
                    Text(when (memory.kind) { MemoryKind.FACT -> "用户说过"; MemoryKind.OBSERVATION -> "记录显示 · 行为观察"; MemoryKind.UNCONFIRMED -> "尚未确认的推测" } + if (valid) "" else " · 已失效", fontSize = 12.sp, color = Muted)
                    Text(memory.content, fontSize = 16.sp, lineHeight = 25.sp, modifier = Modifier.padding(top = 7.dp))
                    memory.slot?.let { Text("个人资料 · ${MemorySlot.labels[it]}", fontSize = 12.sp, color = Muted, modifier = Modifier.padding(top = 6.dp)) }
                    Text("更新于 ${timeText(memory.meta.updatedAt, memory.meta.updatedZone)}", fontSize = 12.sp, color = Muted, modifier = Modifier.padding(top = 6.dp))
                    if (memory.kind == MemoryKind.OBSERVATION) memory.windowStart?.let { Text("观察窗口 $it — ${memory.windowEnd}", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 7.dp)) }
                    else Text(memory.windowEnd?.let { if (it < today.toString()) "已到期：$it" else "有效至 $it" } ?: "长期有效", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 7.dp))
                    Row { TextButton(onClick = { vm.showEvidence(memory) }) { Text("查看依据", fontSize = 12.sp) }; TextButton(onClick = { edit = memory; editing = true }) { Text("纠正", fontSize = 12.sp) }; TextButton(onClick = { forget = memory }) { Text("忘记", fontSize = 12.sp) } }
                } }
            }
        }
    }
    forget?.let { memory -> AlertDialog(onDismissRequest = { forget = null }, title = { Text("忘记这条印象？") }, text = { Text("清除这条印象及其引用，不会删除原始记录。不会立刻从相同依据重新生成。", fontSize = 16.sp) }, confirmButton = { TextButton(onClick = { vm.forget(memory); forget = null }) { Text("确认忘记") } }, dismissButton = { TextButton(onClick = { forget = null }) { Text("取消") } }) }
    evidence?.let { (memory, refs) -> AlertDialog(onDismissRequest = { vm.evidence.value = null }, title = { Text("印象依据") }, text = { Column(Modifier.verticalScroll(rememberScrollState())) {
        Text(memory.content, fontSize = 16.sp)
        refs.forEach { ref -> HorizontalDivider(Modifier.padding(vertical = 12.dp)); val r = ref.source
            Text(if (ref.reference.sourceType == "manual") "你在印象页主动提供或纠正" else if (r == null || r.meta.deletedAt != null || r.meta.version != ref.reference.sourceVersion) "原依据已经删除或修改，不再有效" else "有效依据 · ${ref.reference.module}", fontSize = 12.sp, color = Muted)
            if (r != null) { Text(recordText(r), fontSize = 14.sp, lineHeight = 24.sp, modifier = Modifier.padding(top = 7.dp)); Text("原记录时间：${timeText(r.meta.createdAt, r.meta.createdZone)}", color = Muted) }
        }
    } }, confirmButton = { TextButton(onClick = { vm.evidence.value = null }) { Text("关闭") } }) }
}
