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

@Composable fun MemorySheet(vm: AccountViewModel, close: () -> Unit) {
    val memories by vm.memories.collectAsStateWithLifecycle()
    val today by vm.today.collectAsStateWithLifecycle()
    val evidence by vm.evidence.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    var edit by remember { mutableStateOf<Memory?>(null) }; var editing by remember { mutableStateOf(false) }
    var forget by remember { mutableStateOf<Memory?>(null) }
    AppSheet("它记得的我", close) {
        Text("只根据有效依据了解你。过期和失效印象不会继续用于回复，推测也不会冒充事实。", fontSize = 11.sp, color = Muted, lineHeight = 20.sp)
        Row { TextButton(onClick = { edit = null; editing = true }) { Text("亲自补充", fontSize = 11.sp) }; TextButton(onClick = vm::reorganize, enabled = "reorganize" !in busy) { Text("按现有记录重整", fontSize = 11.sp) } }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 25.dp)) {
            if (memories.isEmpty()) item { EmptyState("还没有印象。你可以亲自补充，也可以在聊天中明确告诉管家。") }
            items(memories, key = { it.meta.id }) { memory -> Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(13.dp)).padding(13.dp)) {
                val valid = memory.valid && (memory.windowEnd == null || memory.windowEnd >= today.toString())
                Text(when (memory.kind) { MemoryKind.FACT -> "用户说过"; MemoryKind.OBSERVATION -> "记录显示 · 行为观察"; MemoryKind.UNCONFIRMED -> "尚未确认的推测" } + if (valid) "" else " · 已失效", fontSize = 10.sp, color = Muted)
                Text(memory.content, fontSize = 12.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = 7.dp))
                Text("更新于 ${timeText(memory.meta.updatedAt, memory.meta.updatedZone)}", fontSize = 9.sp, color = Muted, modifier = Modifier.padding(top = 6.dp))
                memory.windowStart?.let { Text("观察窗口 $it — ${memory.windowEnd}", color = Muted, fontSize = 9.sp, modifier = Modifier.padding(top = 7.dp)) }
                Row { TextButton(onClick = { vm.showEvidence(memory) }) { Text("查看依据", fontSize = 10.sp) }; TextButton(onClick = { edit = memory; editing = true }) { Text("纠正", fontSize = 10.sp) }; TextButton(onClick = { forget = memory }) { Text("忘记", fontSize = 10.sp) } }
            } }
        }
    }
    if (editing) {
        var text by remember(edit?.meta?.id) { mutableStateOf(edit?.content.orEmpty()) }
        var kind by remember(edit?.meta?.id) { mutableStateOf(if (edit?.kind == MemoryKind.UNCONFIRMED) MemoryKind.UNCONFIRMED else MemoryKind.FACT) }
        AlertDialog(onDismissRequest = { if ("memory-edit" !in busy) editing = false }, title = { Text(if (edit == null) "亲自补充印象" else "按你的说明纠正") }, text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Field("你的说明", text, { text = it.take(1000) }, singleLine = false)
            ChoiceRow(listOf(MemoryKind.FACT to "我明确说的", MemoryKind.UNCONFIRMED to "暂未确认"), kind) { kind = it }
            Text("这次主动说明会作为新依据，不会改动原始账目、字条或聊天。", fontSize = 10.sp, color = Muted)
        } }, confirmButton = { TextButton(onClick = { vm.correctMemory(edit, text, kind) { editing = false } }, enabled = text.isNotBlank() && "memory-edit" !in busy) { Text("保存") } }, dismissButton = { TextButton(onClick = { editing = false }) { Text("取消") } })
    }
    forget?.let { memory -> AlertDialog(onDismissRequest = { forget = null }, title = { Text("忘记这条印象？") }, text = { Text("清除这条印象及其引用，不会删除原始记录。不会立刻从相同依据重新生成。", fontSize = 12.sp) }, confirmButton = { TextButton(onClick = { vm.forget(memory); forget = null }) { Text("确认忘记") } }, dismissButton = { TextButton(onClick = { forget = null }) { Text("取消") } }) }
    evidence?.let { (memory, refs) -> AlertDialog(onDismissRequest = { vm.evidence.value = null }, title = { Text("印象依据") }, text = { Column(Modifier.verticalScroll(rememberScrollState())) {
        Text(memory.content, fontSize = 12.sp)
        refs.forEach { ref -> HorizontalDivider(Modifier.padding(vertical = 12.dp)); val r = ref.source
            Text(if (ref.reference.sourceType == "manual") "你在印象页主动提供或纠正" else if (r == null || r.meta.deletedAt != null || r.meta.version != ref.reference.sourceVersion) "原依据已经删除或修改，不再有效" else "有效依据 · ${ref.reference.module}", fontSize = 10.sp, color = Muted)
            if (r != null) Text(recordText(r), fontSize = 11.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 7.dp))
        }
    } }, confirmButton = { TextButton(onClick = { vm.evidence.value = null }) { Text("关闭") } }) }
}
