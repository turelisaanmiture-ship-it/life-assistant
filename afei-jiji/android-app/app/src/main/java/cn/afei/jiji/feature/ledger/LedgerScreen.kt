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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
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
import cn.afei.jiji.feature.account.AppSheet
import java.time.*
import java.time.format.DateTimeFormatter

@Composable fun LedgerScreen(vm: LedgerViewModel, onSearch: (() -> Unit)? = null) {
    val period by vm.period.collectAsStateWithLifecycle()
    val today by vm.today.collectAsStateWithLifecycle()
    val totals by vm.totals.collectAsStateWithLifecycle()
    val quotaDate by vm.quotaDate.collectAsStateWithLifecycle()
    var periodMenu by remember { mutableStateOf(false) }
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
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { vm.shiftPeriod(-1) }, modifier = Modifier.semantics { contentDescription = period.unit.previous }) { SketchIcon("back", Modifier.size(17.dp)) }
                    Text(period.title, Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Box {
                        TextButton(onClick = { periodMenu = true }, modifier = Modifier.semantics { contentDescription = "选择日期范围" }) { Text("${period.unit.label}⌄", fontSize = 12.sp) }
                        DropdownMenu(expanded = periodMenu, onDismissRequest = { periodMenu = false }, containerColor = Color.White, shape = RoundedCornerShape(16.dp)) {
                            LedgerUnit.entries.forEach { unit -> DropdownMenuItem(text = { Text(unit.label, color = if (unit == period.unit) Forest else Ink) }, onClick = { vm.choosePeriod(unit); periodMenu = false }) }
                        }
                    }
                    IconButton(onClick = { vm.shiftPeriod(1) }, modifier = Modifier.semantics { contentDescription = period.unit.next }) { SketchIcon("next", Modifier.size(17.dp)) }
                }
            }
            item {
                Column(Modifier.fillMaxWidth().background(Forest, RoundedCornerShape(20.dp)).padding(20.dp)) {
                    Text(period.expenseLabel(today), color = Color(0xFFD8E5C8), fontSize = 12.sp)
                    Text("¥ ${Money.format(totals.expense)}", color = Color.White, fontSize = 29.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp, bottom = 14.dp))
                    Row { Text("收入 ¥${Money.format(totals.income)}", color = Color(0xFFD8E5C8), fontSize = 12.sp, modifier = Modifier.weight(1f)); Text("${totals.count} 笔记录", color = Color(0xFFD8E5C8), fontSize = 12.sp) }
                    if (totals.refunds > 0 || totals.transfers > 0) Text("退款 ¥${Money.format(totals.refunds)} · 转账 ¥${Money.format(totals.transfers)} · 单独列示", color = Color(0xFFD8E5C8), fontSize = 12.sp, modifier = Modifier.padding(top = 7.dp))
                    if (filter != LedgerFilter()) Text("汇总与下方筛选结果一致", color = Color(0xFFD8E5C8), fontSize = 12.sp, modifier = Modifier.padding(top = 7.dp))
                    HorizontalDivider(Modifier.padding(vertical = 13.dp), color = Color.White.copy(alpha = .16f))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            val q = quota
                            Text(q?.quota?.let { when (it.period) { "day" -> "每日配额"; "week" -> "每周配额"; else -> "每月配额" } } ?: "消费配额", color = Color.White, fontSize = 16.sp)
                            if (q?.quota == null) Text(if (q == null) "尚未开始" else "未设置", color = Color(0xFFE6EDC7), fontSize = 14.sp, modifier = Modifier.padding(top = 5.dp))
                        }
                        TextButton(onClick = vm::configureQuota) { Text("配额", color = Color.White, fontSize = 14.sp) }
                    }
                    quotaDate?.let { Text("配额截至 $it · 按原配额周期计算", color = Color(0xFFD8E5C8), fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp)) }
                    quota?.takeIf { it.quota != null }?.let { QuotaMeter(it) }
                }
            }
            item { Row(verticalAlignment = Alignment.CenterVertically) {
                Text("流水", Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = { searchOpen = !searchOpen; query = filter.query; from = filter.from; until = filter.until }) { Text("查找", fontSize = 12.sp) }
            } }
            item { LedgerFilters(filter.type, filter.query.isNotBlank() || filter.from.isNotBlank() || filter.until.isNotBlank(), { vm.search(filter.copy(type = it)) }, { query = filter.query; from = filter.from; until = filter.until; searchOpen = true }) }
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
    if (searchOpen) AppSheet("其他筛选", { searchOpen = false }) {
        Column(Modifier.fillMaxWidth().padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Field("分类、备注或金额", query, { query = it })
            DateField("开始日期", from, { from = it }, optional = true)
            DateField("截至日期", until, { until = it }, optional = true)
            Button(onClick = { vm.search(filter.copy(query = query, from = from, until = until)) { searchOpen = false } }, enabled = "filter" !in busy, modifier = Modifier.fillMaxWidth()) { Text("应用筛选") }
            TextButton(onClick = { vm.search(LedgerFilter()) { searchOpen = false } }, modifier = Modifier.fillMaxWidth()) { Text("清除筛选") }
        }
    }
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
