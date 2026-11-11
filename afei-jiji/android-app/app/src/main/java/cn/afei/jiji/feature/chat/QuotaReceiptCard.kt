package cn.afei.jiji.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.afei.jiji.app.*
import cn.afei.jiji.data.local.*
import cn.afei.jiji.domain.*
import kotlinx.serialization.json.Json

private fun snapshot(json: Json, raw: String?): Quota? = raw?.let { runCatching { json.decodeFromString<RecordSnapshot>(it).record as? Quota }.getOrNull() }

@Composable fun QuotaReceiptCard(events: List<ChangeEvent>, current: Quota?, json: Json, busy: Boolean,
    history: () -> Unit, edit: () -> Unit, undo: (ChangeEvent) -> Unit) {
    val last = events.maxBy { it.afterVersion }
    val recorded = snapshot(json, last.afterJson) ?: snapshot(json, last.beforeJson)
    Column(Modifier.fillMaxWidth().padding(top = 10.dp).background(Color.White, RoundedCornerShape(14.dp)).border(1.dp, Soft, RoundedCornerShape(14.dp)).padding(14.dp)) {
        Text(when { events.all { it.undone } -> "本次配额设置已撤销"; recorded?.meta?.deletedAt != null -> "本次配额已关闭"; else -> "本次配额设置" }, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text(recorded?.let(::recordText) ?: last.summary, fontSize = 14.sp, lineHeight = 24.sp, modifier = Modifier.padding(top = 8.dp))
        if (current != null && current.meta.version != last.afterVersion && !last.undone)
            Text("配额后来有更新，这里保留本次设置结果。", fontSize = 12.sp, color = Muted, modifier = Modifier.padding(top = 5.dp))
        Row(Modifier.fillMaxWidth()) {
            TextButton(onClick = history) { Text("查看修改经过", fontSize = 12.sp) }
            if (current != null && current.meta.deletedAt == null) TextButton(onClick = edit, enabled = !busy) { Text("修改当前配额", fontSize = 12.sp) }
        }
        TextButton(onClick = { undo(last) }, enabled = !busy && !last.undone && current?.meta?.version == last.afterVersion) {
            Text(if (events.size > 1) "撤销最后一次修改" else "撤销本次设置", fontSize = 12.sp)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun QuotaHistorySheet(events: List<ChangeEvent>, json: Json, close: () -> Unit) {
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Paper) {
        Text("配额修改经过", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp))
        LazyColumn(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            items(events.sortedBy { it.afterVersion }, key = { it.id }) { event ->
                Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(12.dp)).padding(14.dp)) {
                    Text("${event.action} · ${timeText(event.at, event.zoneId)}${if (event.undone) " · 已撤销" else ""}", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    val before = snapshot(json, event.beforeJson)
                    val after = snapshot(json, event.afterJson)
                    Text("修改前：\n${before?.let(::recordText) ?: "尚未设置"}", fontSize = 14.sp, lineHeight = 23.sp, modifier = Modifier.padding(top = 8.dp))
                    Text("修改后：\n${after?.let(::recordText) ?: "已移除"}", fontSize = 14.sp, lineHeight = 23.sp, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
    }
}
