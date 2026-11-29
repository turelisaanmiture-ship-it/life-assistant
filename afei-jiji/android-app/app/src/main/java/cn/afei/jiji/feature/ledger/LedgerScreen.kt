package cn.afei.jiji.feature.ledger

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.repeatOnLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import cn.afei.jiji.app.*
import cn.afei.jiji.data.local.*
import cn.afei.jiji.domain.Money
import cn.afei.jiji.domain.LedgerMoneyEvent
import cn.afei.jiji.domain.BalanceRules
import kotlinx.coroutines.delay
import cn.afei.jiji.feature.account.AppSheet
import java.time.*
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalLayoutApi::class)
@Composable fun LedgerScreen(vm: LedgerViewModel, onSearch: (() -> Unit)? = null) {
    val balance by vm.balance.collectAsStateWithLifecycle()
    var moneyEvent by remember { mutableStateOf<LedgerMoneyEvent?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(vm, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { vm.moneyEvents.collect { moneyEvent = it } } }
    LaunchedEffect(moneyEvent?.id) {
        val current = moneyEvent ?: return@LaunchedEffect
        delay((300 + (BalanceRules.flyingNotes(current.cents) - 1) * 200 + 1400 + 180).toLong())
        if (moneyEvent?.id == current.id) moneyEvent = null
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) moneyEvent = null }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val period by vm.period.collectAsStateWithLifecycle()
    val summary by vm.summary.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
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
        PageHeader("记账", "把每一笔记清楚", onSearch = onSearch, actions = listOf(PageAction("记一笔", "plus", vm::newEntry), PageAction("设置当前余额", "wallet", vm::configureBalance), PageAction("配额", "ledger", vm::configureQuota)))
        val seen = rememberSeenSet()
        // Rows sit edge to edge on one long receipt, so the list itself has no gaps; other blocks bring their own spacing.
        LazyColumn(contentPadding = PaddingValues(bottom = 104.dp)) {
            item {
                DateHeader(period.title, null, period.unit.previous, period.unit.next, { vm.shiftPeriod(-1) }, { vm.shiftPeriod(1) })
            }
            item {
                LedgerSummaryCard(totals, quota, filter != LedgerFilter(), Modifier.padding(horizontal = 3.dp, vertical = 6.dp).paperEnter("summary", 0, seen), balance, moneyEvent) { moneyEvent = null }
            }
            categories.takeIf { it.first == period && it.second.isNotEmpty() }?.second?.let { bars ->
                item { CategoryBars(bars, Modifier.paperEnter("categories", 1, seen)) }
            }
            // The flow opens like a printed receipt: a centred heading between rules, then the range and search below it.
            item { Row(Modifier.fillMaxWidth().padding(top = 16.dp).heightIn(min = 36.dp).testTag("ledger-flow-heading"), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).height(1.dp).background(Ink.copy(alpha = .55f)))
                Text("流水 · 收据流水", Modifier.padding(horizontal = 10.dp), style = SectionTitleStyle.copy(fontSize = 16.sp), maxLines = 1)
                Box(Modifier.weight(1f).height(1.dp).background(Ink.copy(alpha = .55f)))
            } }
            item { FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(totals?.let { "共 ${it.count} 笔" } ?: "", color = Muted, fontSize = 12.sp, modifier = Modifier.align(Alignment.CenterVertically))
                Box(Modifier.testTag("ledger-period-control")) {
                    TextButton(onClick = { periodMenu = true }, modifier = Modifier.semantics { contentDescription = "选择日期范围" }) { Text(period.unit.label, fontSize = 12.sp, color = Rust); Spacer(Modifier.width(3.dp)); ReiconIcon("down", Modifier.size(12.dp), Rust) }
                    DropdownMenu(expanded = periodMenu, onDismissRequest = { periodMenu = false }, containerColor = CardPaper, shape = RoundedCornerShape(16.dp)) {
                        LedgerUnit.entries.forEach { unit -> DropdownMenuItem(text = { Text(unit.label, color = if (unit == period.unit) Rust else Ink) }, onClick = { vm.choosePeriod(unit); periodMenu = false }) }
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { searchOpen = !searchOpen; filterError = null; query = filter.query; from = filter.from; until = filter.until }) { Text("查找", fontSize = 12.sp, color = Rust) }
            } }
            item { Spacer(Modifier.height(4.dp)) }
            item { LedgerFilters(filter.type, filter.query.isNotBlank() || filter.from.isNotBlank() || filter.until.isNotBlank(), { vm.search(filter.copy(type = it)) }, { query = filter.query; from = filter.from; until = filter.until; searchOpen = true; filterError = null }) }
            item { Spacer(Modifier.height(12.dp)) }
            if (rows.loadState.refresh is androidx.paging.LoadState.Loading) item { LinearProgressIndicator(Modifier.fillMaxWidth(), color = Rust, trackColor = Soft) }
            if (rows.itemCount == 0 && rows.loadState.refresh is androidx.paging.LoadState.NotLoading) item { EmptyState(if (filter.query.isBlank()) "还没有记录，记下第一笔吧。" else "没有找到相关记录。") }
            items(count = rows.itemCount, key = rows.itemKey { it.meta.id }) { index ->
                rows[index]?.takeIf { row -> row.occurredDate >= period.start.toString() && row.occurredDate <= period.end.toString() &&
                    (filter.from.isBlank() || row.occurredDate >= filter.from) && (filter.until.isBlank() || row.occurredDate <= filter.until) && (filter.type.isBlank() || row.type.name == filter.type) && (filter.query.isBlank() || row.note.contains(filter.query, true) || row.category.contains(filter.query, true) || Money.format(row.cents).contains(filter.query)) }?.let { row ->
                    val firstOfDay = index == 0 || rows.peek(index - 1)?.occurredDate != row.occurredDate
                    val lastOfDay = index + 1 >= rows.itemCount || rows.peek(index + 1)?.occurredDate != row.occurredDate
                    Column(Modifier.paperEnter(row.meta.id, index, seen)) {
                        if (firstOfDay) ReceiptDate(row.occurredDate, top = index != 0)
                        LedgerRow(row, last = lastOfDay) { vm.edit(row) }
                    }
                }
            }
        }
    }
    RecordEditor(editor, busy, vm::save, vm::delete, vm::closeEditor, quotaStatus = quota)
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

/** The date line that opens each day on the receipt: a torn top edge, the day, and dashes either side. */
@Composable private fun ReceiptDate(date: String, top: Boolean) {
    val label = remember(date) { runCatching { LocalDate.parse(date).let { "${it.monthValue}月${it.dayOfMonth}日 · 周${"一二三四五六日"[it.dayOfWeek.value - 1]}" } }.getOrDefault(date) }
    Column(Modifier.fillMaxWidth().padding(top = if (top) 14.dp else 0.dp)) {
        Box(Modifier.fillMaxWidth().height(8.dp).background(CardPaper, TornPaperShape(date.hashCode(), top = true, bottom = false)))
        Row(Modifier.fillMaxWidth().background(CardPaper).padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            DashedRule(Modifier.weight(1f), Kraft.copy(alpha = .5f))
            Text(label, Modifier.padding(horizontal = 10.dp), style = KickerStyle.copy(color = Kraft))
            DashedRule(Modifier.weight(1f), Kraft.copy(alpha = .5f))
        }
    }
}

@Composable fun LedgerRow(row: LedgerEntry, last: Boolean = true, onClick: () -> Unit) {
    val amount = (when (row.type) { LedgerType.EXPENSE -> "−"; LedgerType.TRANSFER -> ""; else -> "+" }) + Money.format(row.cents)
    val scale = LocalDensity.current.fontScale
    val amountStyle = androidx.compose.ui.text.TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 18.sp, fontFeatureSettings = "tnum",
        color = if (row.type == LedgerType.INCOME) Rust else Ink)
    Column(Modifier.fillMaxWidth().background(CardPaper, if (last) TornPaperShape(row.meta.id.hashCode(), top = false, bottom = true) else androidx.compose.ui.graphics.RectangleShape)) {
    BoxWithConstraints(Modifier.fillMaxWidth().bouncyClickable(pressedScale = .985f, onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp)) {
        val stacked = maxWidth.value / scale < 300 || amount.length > 11
        Row(verticalAlignment = Alignment.Top) {
            // The ring is drawn 26 dp like the reference, inside the same 36 dp slot the row has always reserved, so amounts keep their width.
            Box(Modifier.size(36.dp), contentAlignment = Alignment.TopCenter) { Box(Modifier.padding(top = 2.dp).size(26.dp).border(1.dp, Line, CircleShape), contentAlignment = Alignment.Center) { ReiconIcon(when (row.category) { "伙食" -> "food"; "饮水" -> "water"; "交通" -> "transport"; "购物" -> "shopping"; else -> "ledger" }, Modifier.size(15.dp), Kraft) } }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                if (stacked) {
                    Text(row.note.ifBlank { row.category }, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Text(amount, style = amountStyle, modifier = Modifier.padding(top = 5.dp))
                } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(row.note.ifBlank { row.category }, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    Text(amount, style = amountStyle, modifier = Modifier.padding(start = 8.dp))
                }
                Text(row.category + " · " + row.type.chinese() + if (row.occurredTime != null) " · ${row.occurredTime}" else "", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 5.dp))
                val at = remember(row.meta.createdAt) { Instant.ofEpochMilli(row.meta.createdAt).atZone(ZoneId.of(row.meta.createdZone)).format(DateTimeFormatter.ofPattern("MM-dd HH:mm")) }
                Text("添加于 $at" + if (row.meta.version > 1) " · 已更新" else "", style = NoteHandStyle.copy(fontSize = 12.sp), modifier = Modifier.padding(top = 3.dp))
            }
        }
    }
    if (!last) DashedRule(Modifier.padding(horizontal = 14.dp))
    else Spacer(Modifier.height(6.dp))
    }
}

/** Spending by category as short kraft-and-rust bars on a torn strip, like the bar charts on the reference's ledger card. */
@Composable private fun CategoryBars(bars: List<CategoryTotal>, modifier: Modifier = Modifier) {
    val top = bars.maxOf { it.total }.coerceAtLeast(1)
    val motion = rememberMotionEnabled()
    val grow = remember { androidx.compose.animation.core.Animatable(if (motion) 0f else 1f) }
    LaunchedEffect(bars, motion) { if (motion) { grow.snapTo(0f); grow.animateTo(1f, androidx.compose.animation.core.tween(520, easing = androidx.compose.animation.core.FastOutSlowInEasing)) } else grow.snapTo(1f) }
    Column(modifier.padding(horizontal = 3.dp).padding(top = 12.dp).fillMaxWidth().pinned(.9f).washiTape(TapeKraft, at = .86f, width = 44.dp, angle = 8f).paperCard(seed = 33).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text("支出分布 · BY CATEGORY", style = KickerStyle)
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
            bars.forEachIndexed { index, bar ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth(.62f).height((14 + 50 * bar.total.toFloat() / top * grow.value).dp)
                        .background(listOf(Rust, Orange, Kraft, Peach)[index % 4].copy(alpha = .82f), RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.copy(alpha = .4f)))
                    Text(bar.category, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
                    Text("¥" + Money.format(bar.total), fontSize = 11.sp, color = Muted, maxLines = 1)
                }
            }
            // Four slots always, so one category reads as one bar rather than a block across the card.
            repeat((4 - bars.size).coerceAtLeast(0)) { Spacer(Modifier.weight(1f)) }
        }
    }
}
