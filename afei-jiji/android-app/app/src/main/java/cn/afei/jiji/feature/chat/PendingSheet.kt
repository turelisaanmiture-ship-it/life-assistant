package cn.afei.jiji.feature.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.afei.jiji.app.*
import cn.afei.jiji.feature.account.AppSheet

@OptIn(ExperimentalLayoutApi::class)
@Composable fun PendingSheet(vm: ChatViewModel, close: () -> Unit) {
    val rows by vm.pending.collectAsStateWithLifecycle()
    val live by vm.live.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    AppSheet("待处理", close) {
        Text("原话会保留。联网后由你主动继续，处理前会重新核对当前记录。", color = Muted)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (rows.isEmpty()) item { EmptyState("没有待处理的内容。") }
            items(rows, key = { it.turn.id }) { item -> Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) { Column(Modifier.padding(14.dp)) {
                Text(when { item.committed -> "操作已完成，仅回复未完成"; item.turn.state == "awaiting_confirmation" -> if (item.confirmationCurrent) "等待确认，尚未修改" else "记录有变化，需要重新核对"; live?.turnId == item.turn.id -> "正在处理"; else -> "原话已保留，尚未入账" }, color = Forest)
                Text(timeText(item.turn.createdAt, item.turn.zoneId), color = Muted, style = MaterialTheme.typography.labelMedium)
                Text(item.text, modifier = Modifier.padding(vertical = 12.dp))
                item.previews.forEach { Text(it, color = Muted, modifier = Modifier.padding(bottom = 8.dp)) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (live?.turnId == item.turn.id) TextButton(onClick = { vm.engine.stop() }) { Text("停止") }
                    else {
                        if (item.turn.state == "awaiting_confirmation" && !item.committed) Button(onClick = { vm.confirm(item.turn.id) }, enabled = item.confirmationCurrent && live == null && "chat-confirm" !in busy) { Text("确认执行") }
                        TextButton(onClick = { if (item.committed) vm.retry(item.turn.id) else vm.continuePending(item.turn.id) }, enabled = live == null && "chat-retry" !in busy) { Text(if (item.committed) "只补回复" else if (item.turn.state == "awaiting_confirmation") "重新核对" else "继续处理") }
                        TextButton(onClick = { vm.cancel(item.turn.id) }, enabled = live == null && "chat-confirm" !in busy) { Text(if (item.committed) "忽略回复失败" else "取消这次操作") }
                    }
                }
            } } }
        }
    }
}
