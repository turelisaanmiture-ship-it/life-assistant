package cn.afei.jiji.feature.ledger

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalDensity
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
    val summary by vm.summary.collectAsStateWithLifecycle()
    val quotaDate by vm.quotaDate.collectAsStateWithLifecycle()
    var periodMenu by remember { mutableStateOf(false) }
    val quota by vm.quota.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val totals = summary.takeIf { it.period == period && it.filter == filter }?.totals
    val editor by vm.editor.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val rows = vm.rows.collectAsLazyPagingItems()
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var filterError by remember { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var from by rememberSaveable { mutableStateOf("") }
    var until by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        PageHeader("记账", "把每一笔记清楚", onSearch = onSearch, actions = listOf(PageAction("记一笔", "plus", vm::newEntry), PageAction("配额", "ledger", vm::configureQuota)))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(9.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                DateHeader(period.title, null, period.unit.previous, period.unit.next, { vm.shiftPeriod(-1) }, { vm.shiftPeriod(1) }, currentContent = {
                    Box {
                        TextButton(onClick = { periodMenu = true }, modifier = Modifier.semantics { contentDescription = "选择日期范围" }) { Text(period.expenseLabel(today).removeSuffix("支出"), fontSize = 12.sp); Spacer(Modifier.width(3.dp)); ReiconIcon("down", Modifier.size(12.dp)) }
                        DropdownMenu(expanded = periodMenu, onDismissRequest = { periodMenu = false }, containerColor = Color.White, shape = RoundedCornerShape(16.dp)) {
                            LedgerUnit.entries.forEach { unit -> DropdownMenuItem(text = { Text(unit.label, color = if (unit == period.unit) Forest else Ink) }, onClick = { vm.choosePeriod(unit); periodMenu = false }) }
                        }
                    }
                })
            }
            item {
                TiltPanel(Modifier.padding(horizontal = 3.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(period.expenseLabel(today), color = Color.White.copy(alpha = .78f), fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(end = 10.dp))
                        Text(totals?.let { "¥ ${Money.format(it.expense)}" } ?: "—", Modifier.weight(1f), color = Color.White, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Text(totals?.let { "收入：¥${Money.format(it.income)}" } ?: "正在读取…", color = Color.White.copy(alpha = .82f), fontSize = 14.sp, lineHeight = 20.sp)
                    if (totals != null && (totals.refunds > 0 || totals.transfers > 0)) Text("退款 ¥${Money.format(totals.refunds)} · 转账 ¥${Money.format(totals.transfers)} · 单独列示", color = Color.White.copy(alpha = .72f), fontSize = 11.sp)
                    if (filter != LedgerFilter()) Text("汇总与下方筛选结果一致", color = Color.White.copy(alpha = .7f), fontSize = 11.sp)
                    HorizontalDivider(Modifier.padding(vertical = 6.dp), thickness = .5.dp, color = Color.White.copy(alpha = .18f))
                    val q = quota
                    Text(q?.quota?.let { (when (it.period) { "day" -> "每日配额"; "week" -> "每周配额"; else -> "每月配额" }) + " ¥${Money.format(it.limitCents)}" } ?: "消费配额", color = Color.White, fontSize = 13.sp, lineHeight = 18.sp)
                    if (q?.quota == null) Text(if (q == null) "尚未开始" else "未设置", color = Color.White.copy(alpha = .74f), fontSize = 12.sp, lineHeight = 18.sp)
                    else QuotaMeter(q)
                    quotaDate?.let { Text(if (quota?.quota?.period == "day") "每日配额只统计 $it 当天" else "配额截至 $it · 按原配额周期计算", color = Color.White.copy(alpha = .62f), fontSize = 10.sp, lineHeight = 14.sp) }
                }
            }
            item { Row(verticalAlignment = Alignment.CenterVertically) {
                Text("流水", fontSize = 18.sp, fontWeight = FontWeight.SemiBold); Text(totals?.let { " · ${it.count} 笔" }.orEmpty(), Modifier.weight(1f), color = Muted, fontSize = 12.sp)
                TextButton(onClick = { searchOpen = !searchOpen; filterError = null; query = filter.query; from = filter.from; until = filter.until }) { Text("查找", fontSize = 12.sp) }
            } }
            item { LedgerFilters(filter.type, filter.query.isNotBlank() || filter.from.isNotBlank() || filter.until.isNotBlank(), { vm.search(filter.copy(type = it)) }, { query = filter.query; from = filter.from; until = filter.until; searchOpen = true; filterError = null }) }
            if (rows.loadState.refresh is androidx.paging.LoadState.Loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (rows.itemCount == 0 && rows.loadState.refresh is androidx.paging.LoadState.NotLoading) item { EmptyState(if (filter.query.isBlank()) "还没有记录，记下第一笔吧。" else "没有找到相关记录。") }
            items(count = rows.itemCount, key = rows.itemKey { it.meta.id }) { index ->
                rows[index]?.takeIf { row -> row.occurredDate >= period.start.toString() && row.occurredDate <= period.end.toString() &&
                    (filter.from.isBlank() || row.occurredDate >= filter.from) && (filter.until.isBlank() || row.occurredDate <= filter.until) && (filter.type.isBlank() || row.type.name == filter.type) && (filter.query.isBlank() || row.note.contains(filter.query, true) || row.category.contains(filter.query, true) || Money.format(row.cents).contains(filter.query)) }?.let { row ->
                    if (index == 0 || rows.peek(index - 1)?.occurredDate != row.occurredDate) Text(row.occurredDate, color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
                    LedgerRow(row) { vm.edit(row) }
                }
            }
        }
    }
    RecordEditor(editor, busy, vm::save, vm::delete, vm::closeEditor)
    if (searchOpen) AppSheet("其他筛选", { searchOpen = false }, footer = {
        filterError?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
        Button(onClick = { filterError = runCatching { period.validateRange(from, until) }.exceptionOrNull()?.message; if (filterError == null) vm.search(filter.copy(query = query, from = from, until = until)) { searchOpen = false } }, enabled = "filter" !in busy, modifier = Modifier.fillMaxWidth()) { Text("应用筛选") }
        TextButton(onClick = { vm.search(LedgerFilter()) { searchOpen = false } }, modifier = Modifier.fillMaxWidth()) { Text("清除筛选") }
    }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("当前范围：${period.start} 至 ${period.end}", fontSize = 12.sp, color = Muted)
            Field("分类、备注或金额", query, { query = it.take(200); filterError = null })
            DateField("开始日期", from, { from = it; filterError = null }, optional = true)
            DateField("截至日期", until, { until = it; filterError = null }, optional = true)
        }
    }

}

@Composable fun LedgerRow(row: LedgerEntry, onClick: () -> Unit) {
    val amount = (when (row.type) { LedgerType.EXPENSE -> "−"; LedgerType.TRANSFER -> ""; else -> "+" }) + Money.format(row.cents)
    val scale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(15.dp)).clickable(onClick = onClick).padding(14.dp)) {
        val stacked = maxWidth.value / scale < 300 || amount.length > 11
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.size(36.dp).background(Soft, CircleShape), contentAlignment = Alignment.Center) { ReiconIcon(when (row.category) { "伙食" -> "food"; "饮水" -> "water"; "交通" -> "transport"; "购物" -> "shopping"; else -> "ledger" }, Modifier.size(19.dp)) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                if (stacked) {
                    Text(row.note.ifBlank { row.category }, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Text(amount, color = if (row.type == LedgerType.INCOME) Forest else Ink, fontSize = 18.sp, modifier = Modifier.padding(top = 5.dp))
                } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(row.note.ifBlank { row.category }, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    Text(amount, color = if (row.type == LedgerType.INCOME) Forest else Ink, fontSize = 18.sp, modifier = Modifier.padding(start = 8.dp))
                }
                Text(row.category + " · " + row.type.chinese() + if (row.occurredTime != null) " · ${row.occurredTime}" else "", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 5.dp))
                val at = remember(row.meta.createdAt) { Instant.ofEpochMilli(row.meta.createdAt).atZone(ZoneId.of(row.meta.createdZone)).format(DateTimeFormatter.ofPattern("MM-dd HH:mm")) }
                Text("添加于 $at" + if (row.meta.version > 1) " · 已更新" else "", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp))
            }
        }
    }
}
