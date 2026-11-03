package cn.afei.jiji.feature.ledger

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import cn.afei.jiji.app.*
import cn.afei.jiji.data.local.*
import cn.afei.jiji.domain.Money
import java.time.*
import java.time.format.DateTimeFormatter

@Composable fun LedgerScreen(vm: LedgerViewModel, onSearch: (() -> Unit)? = null) {
    val month by vm.month.collectAsStateWithLifecycle()
    val totals by vm.totals.collectAsStateWithLifecycle()
    val quota by vm.quota.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val editor by vm.editor.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val rows = vm.rows.collectAsLazyPagingItems()
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var from by rememberSaveable { mutableStateOf("") }
    var until by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        PageHeader("记账", "把每一笔记清楚", vm::newEntry, onSearch = onSearch)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(9.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { vm.shiftMonth(-1) }) { SketchIcon("back", Modifier.size(17.dp)) }
                Text("${month.year}年${month.monthValue}月", Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = vm::thisMonth) { Text("本月", fontSize = 12.sp) }
                IconButton(onClick = { vm.shiftMonth(1) }) { SketchIcon("next", Modifier.size(17.dp)) }
            } }
            item {
                Column(Modifier.fillMaxWidth().background(Forest, RoundedCornerShape(20.dp)).padding(20.dp)) {
                    Text("本月支出", color = Color(0xFFD8E5C8), fontSize = 12.sp)
                    Text("¥ ${Money.format(totals.expense)}", color = Color.White, fontSize = 29.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp, bottom = 14.dp))
                    Row { Text("收入 ¥${Money.format(totals.income)}", color = Color(0xFFD8E5C8), fontSize = 12.sp, modifier = Modifier.weight(1f)); Text("${totals.count} 笔记录", color = Color(0xFFD8E5C8), fontSize = 12.sp) }
                    if (totals.refunds > 0 || totals.transfers > 0) Text("退款 ¥${Money.format(totals.refunds)} · 转账 ¥${Money.format(totals.transfers)} · 单独列示", color = Color(0xFFD8E5C8), fontSize = 12.sp, modifier = Modifier.padding(top = 7.dp))
                    HorizontalDivider(Modifier.padding(vertical = 13.dp), color = Color.White.copy(alpha = .16f))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            val q = quota
                            Text(q?.quota?.let { when (it.period) { "day" -> "每日配额"; "week" -> "每周配额"; else -> "每月配额" } } ?: "消费配额", color = Color.White, fontSize = 16.sp)
                            Text(if (q == null) "尚未开始" else if (q.quota == null) "未设置" else if (q.over > 0) "超出 ¥${Money.format(q.over)}" else "还可花 ¥${Money.format(q.remaining)}", color = Color(0xFFE6EDC7), fontSize = 14.sp, modifier = Modifier.padding(top = 5.dp))
                        }
                        TextButton(onClick = vm::configureQuota) { Text("配额", color = Color.White, fontSize = 14.sp) }
                    }
                    quota?.takeIf { it.quota != null }?.let { q ->
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(progress = { (q.used.toFloat() / q.quota!!.limitCents).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(5.dp), color = Color(0xFFD4DFA0), trackColor = Color.White.copy(alpha = .16f))
                        Text("已花 ¥${Money.format(q.used)} / ¥${Money.format(q.quota!!.limitCents)} · 截至 ${q.cutoff}", color = Color(0xFFD8E5C8), fontSize = 12.sp, modifier = Modifier.padding(top = 7.dp))
                    }
                }
            }
            item { Row(verticalAlignment = Alignment.CenterVertically) {
                Text("流水", Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = { searchOpen = !searchOpen; query = filter.query; from = filter.from; until = filter.until }) { Text("查找", fontSize = 12.sp) }
            } }
            if (searchOpen) item { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("分类或备注", query, { query = it })
                DateField("开始日期", from, { from = it }, optional = true)
                DateField("截至日期", until, { until = it }, optional = true)
                Row { TextButton(onClick = { vm.search(filter.copy(query = query, from = from, until = until)); searchOpen = false }) { Text("查找") }; TextButton(onClick = { vm.search(LedgerFilter()); searchOpen = false }) { Text("清除筛选") } }
            } }
            item { ChoiceRow(listOf("" to "全部", "EXPENSE" to "支出", "INCOME" to "收入", "REFUND" to "退款", "TRANSFER" to "转账"), filter.type) { vm.search(filter.copy(type = it)) } }
            if (rows.itemCount == 0) item { EmptyState(if (filter.query.isBlank()) "还没有记录，记下第一笔吧。" else "没有找到相关记录。") }
            items(count = rows.itemCount, key = rows.itemKey { it.meta.id }) { index ->
                rows[index]?.let { row ->
                    if (index == 0 || rows.peek(index - 1)?.occurredDate != row.occurredDate) Text(row.occurredDate, color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
                    LedgerRow(row) { vm.edit(row) }
                }
            }
            item { SoftButton("记一笔", onClick = vm::newEntry) }
        }
    }
    RecordEditor(editor, busy, vm::save, vm::delete, vm::closeEditor)
}

@Composable fun LedgerRow(row: LedgerEntry, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(15.dp)).clickable(onClick = onClick).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).background(Soft, CircleShape), contentAlignment = Alignment.Center) { SketchIcon(when (row.category) { "伙食" -> "food"; "饮水" -> "water"; "交通" -> "transport"; "购物" -> "shopping"; else -> "ledger" }, Modifier.size(19.dp)) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(row.note.ifBlank { row.category }, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text(row.category + " · " + row.type.chinese() + if (row.occurredTime != null) " · ${row.occurredTime}" else "", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 5.dp))
            val at = remember(row.meta.createdAt) { Instant.ofEpochMilli(row.meta.createdAt).atZone(ZoneId.of(row.meta.createdZone)).format(DateTimeFormatter.ofPattern("MM-dd HH:mm")) }
            Text("添加于 $at" + if (row.meta.version > 1) " · 已更新" else "", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp))
        }
        Text((when (row.type) { LedgerType.EXPENSE -> "−"; LedgerType.TRANSFER -> ""; else -> "+" }) + Money.format(row.cents), color = if (row.type == LedgerType.INCOME) Forest else Ink, fontSize = 18.sp)
    }
}
