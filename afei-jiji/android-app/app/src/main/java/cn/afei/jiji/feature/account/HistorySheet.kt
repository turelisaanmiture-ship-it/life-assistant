package cn.afei.jiji.feature.account

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import cn.afei.jiji.app.*
import cn.afei.jiji.data.local.*
import cn.afei.jiji.domain.RecordSnapshot

@Composable fun HistorySheet(vm: AccountViewModel, close: () -> Unit) {
    val rows = vm.history.collectAsLazyPagingItems()
    val filter by vm.historyFilter.collectAsStateWithLifecycle()
    val detail by vm.detail.collectAsStateWithLifecycle()
    val current by vm.current.collectAsStateWithLifecycle()
    var search by remember { mutableStateOf(false) }; var draft by remember(filter) { mutableStateOf(filter) }
    AppSheet("历史操控账本", close) {
        Row(verticalAlignment = Alignment.CenterVertically) { Text("真实变化，按实际操作时间排列", fontSize = 12.sp, color = Muted, modifier = Modifier.weight(1f)); TextButton(onClick = { search = !search }) { Text("查找", fontSize = 14.sp) } }
        if (search) Column(Modifier.heightIn(max = 330.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("查找内容", draft.query, { draft = draft.copy(query = it) })
            Row(Modifier.horizontalScroll(rememberScrollState())) { listOf("" to "全部", "ledger" to "记账", "balance" to "余额", "plan" to "计划", "note" to "字条", "measurement" to "健康", "memory" to "印象", "message" to "聊天", "quota" to "配额", "backup" to "备份").forEach { (v, label) -> FilterChip(draft.module == v, { draft = draft.copy(module = v) }, label = { Text(label, fontSize = 12.sp) }, modifier = Modifier.padding(end = 5.dp)) } }
            ChoiceRow(listOf("" to "所有操作者", "用户" to "我", "AI" to "AI"), draft.actor) { draft = draft.copy(actor = it) }
            DateField("开始日期（可空）", draft.from, { draft = draft.copy(from = it) }, optional = true); DateField("结束日期（可空）", draft.until, { draft = draft.copy(until = it) }, optional = true)
            Row { TextButton(onClick = { draft = HistoryFilter(); vm.searchHistory(draft) }) { Text("清除") }; TextButton(onClick = { vm.searchHistory(draft); search = false }) { Text("应用") } }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(9.dp), contentPadding = PaddingValues(bottom = 25.dp)) {
            if (rows.itemCount == 0 && rows.loadState.refresh is LoadState.NotLoading) item { EmptyState("还没有符合条件的操作。查看、切页和聊天回复不会伪造业务历史。") }
            items(rows.itemCount, key = rows.itemKey { it.id }) { i -> rows[i]?.let { event -> Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(13.dp)).clickable { vm.detail.value = event }.padding(13.dp)) {
                Row { Text("${event.actor} · ${event.action}${if (event.undone) " · 已撤销" else ""}", color = Forest, fontSize = 14.sp, modifier = Modifier.weight(1f)); Text(timeText(event.at, event.zoneId), color = Muted, fontSize = 12.sp) }
                Text(event.summary, fontSize = 16.sp, modifier = Modifier.padding(top = 7.dp), maxLines = 2)
            } } }
            if (rows.loadState.append is LoadState.Loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (rows.loadState.refresh is LoadState.Error || rows.loadState.append is LoadState.Error) item { TextButton(onClick = { rows.retry() }) { Text("重新读取") } }
        }
    }
    detail?.let { event -> AlertDialog(onDismissRequest = { vm.detail.value = null }, title = { Text("${event.actor} · ${event.action}") }, text = { Column(Modifier.verticalScroll(rememberScrollState())) {
        Text("实际操作 ${timeText(event.at, event.zoneId)}\n${event.zoneId}", fontSize = 12.sp, color = Muted)
        listOf("之前" to event.beforeJson, "之后" to event.afterJson).forEach { (label, raw) ->
            Text(label, fontSize = 16.sp, color = Forest, modifier = Modifier.padding(top = 16.dp, bottom = 7.dp))
            val snapshot = raw?.let { runCatching { vm.json.decodeFromString<RecordSnapshot>(it) }.getOrNull() }
            Text(snapshot?.record?.let(::recordText) ?: if (raw == null) "无" else "快照不可读", fontSize = 14.sp, lineHeight = 25.sp)
            snapshot?.progress?.let { Text("${it.day} ${if (it.done) "已完成" else "未完成"}", fontSize = 14.sp) }
            snapshot?.goalState?.let { Text("整体状态：$it", fontSize = 14.sp) }
        }
        if (event.targetType != "backup") TextButton(onClick = { vm.inspectCurrent(event) }) { Text("查看当前记录", fontSize = 14.sp) }
    } }, confirmButton = { if (!event.undone && event.afterJson != null && event.targetType !in setOf("memory", "backup")) TextButton(onClick = { vm.undoEvent(event) }) { Text("撤销这一项") } }, dismissButton = { TextButton(onClick = { vm.detail.value = null }) { Text("关闭") } }) }
    current?.let { record -> AlertDialog(onDismissRequest = { vm.current.value = null }, title = { Text("当前记录${if (record.meta.deletedAt != null) " · 已删除" else ""}") }, text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(recordText(record), fontSize = 16.sp); Text("版本 ${record.meta.version}\n实际更新 ${timeText(record.meta.updatedAt, record.meta.updatedZone)}", fontSize = 12.sp, color = Muted, modifier = Modifier.padding(top = 13.dp)) } }, confirmButton = { TextButton(onClick = { vm.current.value = null }) { Text("关闭") } }) }
}

@Composable fun TrashSheet(vm: AccountViewModel, close: () -> Unit) {
    val rows = vm.trash.collectAsLazyPagingItems()
    val query by vm.trashQuery.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    AppSheet("回收站", close) {
        Field("查找已删除内容", query, { vm.trashQuery.value = it })
        LazyColumn(Modifier.weight(1f).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(9.dp), contentPadding = PaddingValues(bottom = 25.dp)) {
            if (rows.itemCount == 0 && rows.loadState.refresh is LoadState.NotLoading) item { EmptyState("没有符合条件的已删除记录。") }
            items(rows.itemCount, key = rows.itemKey { it.kind + it.id }) { i -> rows[i]?.let { item -> Row(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(13.dp)).padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(item.title.ifBlank { "一条记录" }, fontSize = 16.sp, maxLines = 2); Text("${item.kind} · 删除于 ${timeText(item.deletedAt)}", fontSize = 12.sp, color = Muted, modifier = Modifier.padding(top = 6.dp)) }
                TextButton(onClick = { vm.restore(item) }, enabled = item.id !in busy) { Text("恢复", fontSize = 14.sp) }
            } } }
            if (rows.loadState.refresh is LoadState.Error || rows.loadState.append is LoadState.Error) item { TextButton(onClick = { rows.retry() }) { Text("重新读取") } }
        }
    }
}
