package cn.afei.jiji.feature.plans

import androidx.compose.ui.semantics.clearAndSetSemantics
import cn.afei.jiji.R
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.afei.jiji.app.*
import cn.afei.jiji.data.local.*
import cn.afei.jiji.domain.*
import cn.afei.jiji.feature.notes.NotesGrid
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable fun PlansScreen(vm: PlansViewModel, notes: NotesViewModel, onSearch: (() -> Unit)? = null) {
    val week by vm.week.collectAsStateWithLifecycle()
    val today by vm.today.collectAsStateWithLifecycle()
    val notesMode by vm.notesMode.collectAsStateWithLifecycle()
    val rows by vm.rows.collectAsStateWithLifecycle()
    val allPlans by vm.plans.collectAsStateWithLifecycle()
    val editor by vm.editor.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    var historyOpen by rememberSaveable { mutableStateOf(false) }
    var allOpen by rememberSaveable { mutableStateOf(false) }
    var adjusting by remember { mutableStateOf<PlanDay?>(null) }
    val usableHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp().value / fontScale }
    val compact = usableHeight < 480
    // Like the reference, the page opens on the whole month with today circled. On a short window or with large text it opens on the week, so the day's list keeps its room.
    var monthOpen by rememberSaveable { mutableStateOf(usableHeight >= 700) }
    val weekScroll = rememberScrollState()
    val density = LocalDensity.current
    LaunchedEffect(week.selected, compact) {
        if (compact) week.selected?.let { weekScroll.scrollTo(with(density) { (72.dp * java.time.temporal.ChronoUnit.DAYS.between(week.monday, it).toInt().coerceIn(0, 6)).roundToPx() }) }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        PageHeader(if (notesMode) "小字条" else "计划", "一件一件来，慢慢也会完成", onSearch = onSearch, actions = listOf(
            PageAction("添加计划", "plan", vm::newPlan), PageAction("添加小字条", "note", { notes.open(null) }),
            PageAction("全部计划", "plan", { allOpen = true }), PageAction("过往计划", "backup", { historyOpen = true })))
        ChoiceRow(listOf(false to "计划", true to "小字条"), notesMode) { vm.notesMode.value = it }
        if (notesMode) NotesGrid(notes)
        else Column(Modifier.weight(1f)) {
            // The week sits on a torn sheet held by a strip of kraft tape; the chosen day gets a hand-drawn rust circle.
            Column(Modifier.padding(top = 14.dp, bottom = 6.dp).fillMaxWidth().pinned(-.6f).washiTape(TapeRust, at = .1f, width = 46.dp, angle = -12f).washiTape(TapeKraft, at = .88f, width = 46.dp, angle = 9f).paperCard(seed = 5).padding(horizontal = 8.dp, vertical = 10.dp)) {
            val heading = week.selected ?: week.monday.plusDays(3)
            if (compact) {
            DateHeader("%04d-%02d".format(heading.year, heading.monthValue), if (week.selected == today) "今天" else null, "上一周", "下一周", { vm.shiftWeek(-1) }, { vm.shiftWeek(1) })
            Row(Modifier.fillMaxWidth().horizontalScroll(weekScroll), horizontalArrangement = Arrangement.SpaceBetween) {
                (0..6).forEach { offset ->
                    val day = week.monday.plusDays(offset.toLong())
                    val selected = week.selected == day
                    Column(Modifier.width(72.dp).heightIn(min = 56.dp).semantics { this.selected = selected; contentDescription = "$day" + if (day == today) "，今天" else "" }
                        .bouncyClickable(pressedScale = .9f) { vm.select(day) }.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(contentAlignment = Alignment.Center) {
                            HandCircle(selected, Modifier.matchParentSize())
                            Text("${"一二三四五六日"[offset]} ${day.dayOfMonth}", fontSize = 14.sp, lineHeight = 18.sp, maxLines = 1, color = if (selected) Rust else Ink, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                        }
                        Box(Modifier.size(5.dp).background(if (day != today) Color.Transparent else Orange, CircleShape))
                    }
                }
            }
            } else {
            // A whole month on the torn sheet, as in the reference; arrows turn the month and a tap picks the day.
            val month = java.time.YearMonth.from(heading)
            fun shiftMonth(delta: Long) {
                val target = month.plusMonths(delta).atDay(15)
                vm.shiftWeek(java.time.temporal.ChronoUnit.WEEKS.between(week.monday, target.minusDays(target.dayOfWeek.value - 1L)))
            }
            // Folded, the sheet shows the chosen day's week so the day's list keeps its room; unfolded, the whole month.
            DateHeader("${month.year}年${month.monthValue}月", if (week.selected == today) "今天" else null, if (monthOpen) "上一月" else "上一周", if (monthOpen) "下一月" else "下一周",
                { if (monthOpen) shiftMonth(-1) else vm.shiftWeek(-1) }, { if (monthOpen) shiftMonth(1) else vm.shiftWeek(1) })
            Row(Modifier.fillMaxWidth()) {
                (0..6).forEach { offset -> Text("一二三四五六日"[offset].toString(), Modifier.weight(1f), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = if (offset >= 5) Rust.copy(alpha = .8f) else Ink.copy(alpha = .7f), textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
            }
            val first = month.atDay(1)
            val gridStart = first.minusDays(first.dayOfWeek.value - 1L)
            val rowsInMonth = (first.dayOfWeek.value - 1 + month.lengthOfMonth() + 6) / 7
            val shownRows = if (monthOpen) (0 until rowsInMonth).toList()
                else listOf((java.time.temporal.ChronoUnit.DAYS.between(gridStart, heading).toInt() / 7).coerceIn(0, rowsInMonth - 1))
            shownRows.forEach { w ->
                Row(Modifier.fillMaxWidth()) {
                    (0..6).forEach { d ->
                        val day = gridStart.plusDays((w * 7 + d).toLong())
                        val selected = week.selected == day
                        val inMonth = day.monthValue == month.monthValue
                        Box(Modifier.weight(1f).height(36.dp).semantics { this.selected = selected; contentDescription = "$day" + if (day == today) "，今天" else "" }
                            .bouncyClickable(pressedScale = .9f) { vm.select(day) }, contentAlignment = Alignment.Center) {
                            Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                                HandCircle(selected, Modifier.matchParentSize())
                                Text(day.dayOfMonth.toString(), fontFamily = Display, fontWeight = if (selected || day == today) FontWeight.Bold else FontWeight.Normal, fontSize = 15.sp, lineHeight = 18.sp,
                                    color = when { selected -> Rust; !inMonth -> Ink.copy(alpha = .3f); else -> Ink })
                            }
                            if (day == today) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 1.dp).size(4.dp).background(Orange, CircleShape))
                        }
                    }
                }
            }
            if (monthOpen) Text("今天 ${today.monthValue}月${today.dayOfMonth}日 星期${"一二三四五六日"[today.dayOfWeek.value - 1]}", style = NoteHandStyle.copy(color = Ink, fontSize = 14.sp), modifier = Modifier.padding(start = 8.dp, top = 6.dp))
            Text(if (monthOpen) "收起 ▴" else "整月 ▾", Modifier.align(Alignment.CenterHorizontally).semantics { role = Role.Button; contentDescription = if (monthOpen) "收起月历" else "展开整月" }
                .clickable { monthOpen = !monthOpen }.padding(horizontal = 16.dp, vertical = 4.dp), color = Kraft, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
            }
            val seen = rememberSeenSet()
            val dayList = androidx.compose.foundation.lazy.rememberLazyListState()
            // Scrolling the day's list folds the month back to its week, so the list gets the room as soon as you reach for it.
            LaunchedEffect(dayList) {
                androidx.compose.runtime.snapshotFlow { dayList.firstVisibleItemIndex > 0 || dayList.firstVisibleItemScrollOffset > 24 }
                    .collect { scrolled -> if (scrolled) monthOpen = false }
            }
            LazyColumn(Modifier.weight(1f), state = dayList, contentPadding = PaddingValues(bottom = 104.dp)) {
            item { Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (week.selected == today) "今日日程" else "当日日程", style = SectionTitleStyle.copy(fontSize = 16.sp, fontFamily = null))
                Text(if (week.selected == today) "  ·  TODAY'S SCHEDULE" else "  ·  SCHEDULE", style = KickerStyle, maxLines = 1, modifier = Modifier.weight(1f))
                TextButton(onClick = { allOpen = true }) { Text("全部计划 · ${allPlans.size} 项", fontSize = 13.sp, color = Rust) }
            } }
            item { Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(week.selected?.let { "$it 的安排" } ?: "选择一天，看看安排", style = NoteHandStyle, modifier = Modifier.weight(1f))
                Text("当天安排 · ${rows.size} 项", color = Muted, fontSize = 12.sp)
            } }
            if (week.selected != null && rows.isEmpty()) item { EmptyState("这天没有安排。") }
            itemsIndexed(rows, key = { _, it -> it.plan.meta.id + it.sourceDay }) { index, row ->
                val plan = row.plan
                // Schedule lines sit straight on the page like a printed agenda: a numeral, the plan, a dashed rule.
                Column(Modifier.animateItem().paperEnter(plan.meta.id + row.sourceDay, index, seen).fillMaxWidth()) {
                Row(Modifier.fillMaxWidth()) {
                Text("%02d.".format(index + 1), fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = if (row.done) Muted else Ink,
                    modifier = Modifier.padding(start = 2.dp, top = 19.dp).width(38.dp))
                Column(Modifier.weight(1f).padding(end = 6.dp, top = 8.dp, bottom = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(plan.title, fontSize = 16.sp, color = if (row.done) Muted else Ink, textDecoration = if (row.done) TextDecoration.LineThrough else null,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).clickable(enabled = PlanContent.steps(plan, row.progress).isEmpty() && plan.meta.id !in busy && !row.ended && row.scheduleState == null) { vm.complete(row) }.padding(vertical = 13.dp))
                        IconButton(onClick = { adjusting = row }, modifier = Modifier.semantics { contentDescription = "调整计划${plan.title}" }) { ReiconIcon("more", Modifier.size(18.dp)) }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (PlanContent.weekdays(plan).isNotEmpty()) "每周安排" else plan.kind.chinese(), fontSize = 12.sp, color = Rust, modifier = Modifier.background(Soft, RoundedCornerShape(12.dp)).padding(horizontal = 9.dp, vertical = 4.dp))
                        Text(if (plan.kind in listOf(PlanKind.WEEK, PlanKind.MONTH)) " 截止 ${plan.endDate}" else " ${row.displayClock ?: row.displayHint.orEmpty()}", color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        if (row.ended) Text(if (row.goalDone) "已达成" else "已结束", color = Muted, fontSize = 12.sp)
                        else if (row.day >= today && plan.kind in listOf(PlanKind.WEEK, PlanKind.MONTH)) TextButton(onClick = { vm.goal(plan, "achieved") }, enabled = plan.meta.id !in busy) { Text("达成目标", fontSize = 12.sp) }
                    }
                    row.scheduleDetail?.let { Text(it, fontSize = 12.sp, color = Muted, modifier = Modifier.padding(vertical = 6.dp)) }
                    PlanContent.scheduleText(plan).takeIf { it.isNotBlank() }?.let { Text(it, fontSize = 12.sp, color = Muted) }
                    PlanChecklist(row, plan.meta.id !in busy && !row.ended && row.scheduleState == null && (row.day <= today || plan.kind == PlanKind.DAY), { step, done -> vm.step(row, step, done) }, { vm.complete(row) })
                }
                }
                DashedRule(Modifier.padding(vertical = 4.dp), Kraft.copy(alpha = .35f))
                }
            }
            // A sticky note at the end of the day, with the way to plans already past.
            item { Box(Modifier.fillMaxWidth().padding(top = 16.dp), contentAlignment = Alignment.CenterStart) {
                Column(Modifier.fillMaxWidth(.86f).graphicsLayer { rotationZ = -1.6f }.washiTape(TapeRust, at = .5f, width = 54.dp, angle = 4f)
                    .paperCard(StickyColors[0], torn = false, corner = 2.dp, lift = 3.dp, border = false).padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("小提醒", style = NoteHandStyle.copy(color = Ink, fontSize = 15.sp), modifier = Modifier.weight(1f))
                        // The paper heart sticker from the reference artwork; decoration only.
                        Image(painterResource(R.drawable.deco_heart), contentDescription = null, modifier = Modifier.size(28.dp).graphicsLayer { rotationZ = 12f }.clearAndSetSemantics { })
                    }
                    Text("一件一件来，慢慢也会完成。", style = NoteHandStyle, modifier = Modifier.padding(top = 4.dp))
                    TextButton(onClick = { historyOpen = true }, modifier = Modifier.padding(top = 4.dp)) { Text("过往计划", fontSize = 13.sp, color = Rust) }
                }
            } }
            }
        }
    }
    RecordEditor(editor, busy, vm::save, vm::delete, vm::closeEditor)
    if (allOpen) SheetFrame("全部计划", { allOpen = false }) {
        Column(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 16.dp)) {
                if (allPlans.isEmpty()) item { EmptyState("还没有保存的计划。") }
                items(allPlans, key = { it.meta.id }) { plan ->
                    val next = PlanSchedule(plan).nextDay(today)
                    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                        Text(plan.title, fontSize = 16.sp)
                        Text(PlanContent.scheduleText(plan).ifBlank { "${plan.startDate} — ${plan.endDate.orEmpty()}" }, color = Muted, fontSize = 12.sp)
                        Text(next?.let { "日程中的下次安排：${cn.afei.jiji.ai.DateFacts.label(it)}" } ?: "目前没有后续日程", color = Rust, fontSize = 12.sp)
                        FlowRow { TextButton(onClick = { allOpen = false; vm.edit(plan) }) { Text("查看计划") }
                            if (next != null) TextButton(onClick = { allOpen = false; vm.select(next) }) { Text("查看安排日期") }
                        }
                    }
                    DashedRule()
                }
            }
        }
    }
    adjusting?.let { row -> PlanActionsSheet(row, busy, { change -> vm.adjust(row.plan, change) { adjusting = null } }, { adjusting = null; vm.edit(row.plan) }, { adjusting = null }) }
    if (historyOpen) {
    val history by vm.past.collectAsStateWithLifecycle()
    val historyQuery by vm.pastQuery.collectAsStateWithLifecycle()
    SheetFrame("过往计划", { historyOpen = false }) {
        Column(Modifier.fillMaxSize()) {
            Field("查找标题或日期", historyQuery, { vm.pastQuery.value = it })
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 16.dp)) {
                if (history.isEmpty()) item { EmptyState("没有找到过往计划。") }
                items(history, key = { it.first.meta.id }) { (plan, state) ->
                    Column(Modifier.fillMaxWidth().paperCard(torn = false, corner = 10.dp).padding(14.dp)) {
                        Row { Text(plan.title, modifier = Modifier.weight(1f), fontSize = 16.sp); Text(state, color = Muted, fontSize = 12.sp) }
                        Text("${plan.kind.chinese()} · ${plan.startDate} — ${plan.endDate.orEmpty()}", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                        FlowRow {
                            TextButton(onClick = { historyOpen = false; vm.edit(plan) }) { Text(if (state == "待处理") "修改／改期" else "查看记录", fontSize = 12.sp) }
                            if (state == "已达成" || state == "已结束") TextButton(onClick = { vm.goal(plan, "active") }) { Text("撤回状态", fontSize = 12.sp) }
                            if (state == "待处理") TextButton(onClick = { vm.goal(plan, "ended") }) { Text("结束计划", fontSize = 12.sp) }
                            if (state == "待处理" && plan.kind in listOf(PlanKind.WEEK, PlanKind.MONTH)) TextButton(onClick = { vm.goal(plan, "achieved") }) { Text("目标已达成", fontSize = 12.sp) }
                            if (state == "待处理" && plan.kind == PlanKind.DAY) TextButton(onClick = { vm.complete(cn.afei.jiji.domain.PlanDay(plan, LocalDate.parse(plan.startDate), null, null)) }) { Text("标为完成", fontSize = 12.sp) }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
    }
}

/** A loose rust ring, drawn on like a pen stroke when the day is chosen and erased quickly when it is not. */
@Composable private fun HandCircle(visible: Boolean, modifier: Modifier) {
    val motion = rememberMotionEnabled()
    val sweep = remember { Animatable(if (visible) 1f else 0f) }
    LaunchedEffect(visible, motion) {
        if (!motion) sweep.snapTo(if (visible) 1f else 0f)
        else sweep.animateTo(if (visible) 1f else 0f, tween(if (visible) 380 else 120))
    }
    if (sweep.value > 0f) Canvas(modifier) {
        val stroke = 1.8.dp.toPx()
        val inset = stroke
        // Slightly wider than tall and tilted, overshooting its start like a quick hand circle.
        drawArc(Rust, startAngle = -110f, sweepAngle = 380f * sweep.value, useCenter = false,
            topLeft = Offset(inset - 2.dp.toPx(), inset), size = Size(size.width - inset * 2 + 3.dp.toPx(), size.height - inset * 2),
            style = Stroke(stroke, cap = StrokeCap.Round))
    }
}
