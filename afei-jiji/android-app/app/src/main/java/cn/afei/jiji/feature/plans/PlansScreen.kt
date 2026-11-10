package cn.afei.jiji.feature.plans

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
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

@OptIn(ExperimentalMaterial3Api::class)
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
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        PageHeader(if (notesMode) "小字条" else "计划", "一件一件来，慢慢也会完成", { if (notesMode) notes.open(null) else vm.newPlan() }, onSearch = onSearch)
        ChoiceRow(listOf(false to "计划", true to "小字条"), notesMode) { vm.notesMode.value = it }
        if (notesMode) NotesGrid(notes)
        else Column(Modifier.weight(1f)) {
            run {
                val heading = week.selected ?: week.monday.plusDays(3)
                DateHeader("${heading.year}年${heading.monthValue}月", if (week.selected == today) "今天" else null, "上一周", "下一周", { vm.shiftWeek(-1) }, { vm.shiftWeek(1) })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                (0..6).forEach { offset ->
                    val day = week.monday.plusDays(offset.toLong())
                    val selected = week.selected == day
                    Column(Modifier.weight(1f).heightIn(min = 55.dp).background(if (selected) Forest else Color.Transparent, RoundedCornerShape(13.dp)).semantics { this.selected = selected; contentDescription = "$day" + if (day == today) "，今天" else "" }.clickable { vm.select(day) }.padding(vertical = 9.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("一二三四五六日"[offset].toString(), fontSize = 12.sp, color = if (selected) Color.White else Muted)
                        Text(day.dayOfMonth.toString(), fontSize = 18.sp, color = if (selected) Color.White else Ink, modifier = Modifier.padding(top = 4.dp))
                        Spacer(Modifier.height(4.dp))
                        Box(Modifier.size(5.dp).background(if (day != today) Color.Transparent else if (selected) Color.White else Forest, CircleShape))
                    }
                }
            }
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { Row(verticalAlignment = Alignment.CenterVertically) { Text(week.selected?.let { "$it 的安排" } ?: "选择一天，看看安排", modifier = Modifier.weight(1f), color = Muted, fontSize = 12.sp); TextButton(onClick = { historyOpen = true }) { Text("过往计划", fontSize = 12.sp) } } }
            item { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("当天安排 · ${rows.size} 项", color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { allOpen = true }) { Text("全部计划 · ${allPlans.size} 项", fontSize = 13.sp) }
            } }
            if (week.selected != null && rows.isEmpty()) item { EmptyState("这天没有安排。") }
            items(rows, key = { it.plan.meta.id + it.sourceDay }) { row ->
                val plan = row.plan
                Column(Modifier.animateItem().fillMaxWidth().background(Color.White, RoundedCornerShape(13.dp)).padding(horizontal = 14.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(plan.title, fontSize = 16.sp, color = if (row.done) Muted else Ink, textDecoration = if (row.done) TextDecoration.LineThrough else null,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).clickable(enabled = PlanContent.steps(plan, row.progress).isEmpty() && plan.meta.id !in busy && !row.ended && row.scheduleState == null) { vm.complete(row) }.padding(vertical = 13.dp))
                        IconButton(onClick = { adjusting = row }, modifier = Modifier.semantics { contentDescription = "调整计划${plan.title}" }) { SketchIcon("more", Modifier.size(18.dp)) }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (PlanContent.weekdays(plan).isNotEmpty()) "每周安排" else plan.kind.chinese(), fontSize = 12.sp, color = Forest, modifier = Modifier.background(Soft, RoundedCornerShape(5.dp)).padding(5.dp))
                        Text(if (plan.kind in listOf(PlanKind.WEEK, PlanKind.MONTH)) " 截止 ${plan.endDate}" else " ${row.displayClock ?: row.displayHint.orEmpty()}", color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        if (row.ended) Text(if (row.goalDone) "已达成" else "已结束", color = Muted, fontSize = 12.sp)
                        else if (row.day >= today && plan.kind in listOf(PlanKind.WEEK, PlanKind.MONTH)) TextButton(onClick = { vm.goal(plan, "achieved") }, enabled = plan.meta.id !in busy) { Text("达成目标", fontSize = 12.sp) }
                    }
                    row.scheduleDetail?.let { Text(it, fontSize = 12.sp, color = Muted, modifier = Modifier.padding(vertical = 6.dp)) }
                    PlanContent.scheduleText(plan).takeIf { it.isNotBlank() }?.let { Text(it, fontSize = 12.sp, color = Muted) }
                    PlanChecklist(row, plan.meta.id !in busy && !row.ended && row.scheduleState == null && (row.day <= today || plan.kind == PlanKind.DAY), { step, done -> vm.step(row, step, done) }, { vm.complete(row) })
                }
                Spacer(Modifier.height(9.dp))
            }
            item { SoftButton("添加计划", onClick = vm::newPlan) }
            }
        }
    }
    RecordEditor(editor, busy, vm::save, vm::delete, vm::closeEditor)
    if (allOpen) ModalBottomSheet(onDismissRequest = { allOpen = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Paper) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Text("全部计划", style = MaterialTheme.typography.titleLarge)
            LazyColumn(contentPadding = PaddingValues(vertical = 16.dp)) {
                if (allPlans.isEmpty()) item { EmptyState("还没有保存的计划。") }
                items(allPlans, key = { it.meta.id }) { plan ->
                    val next = PlanSchedule(plan).nextDay(today)
                    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                        Text(plan.title, fontSize = 16.sp)
                        Text(PlanContent.scheduleText(plan).ifBlank { "${plan.startDate} — ${plan.endDate.orEmpty()}" }, color = Muted, fontSize = 12.sp)
                        Text(next?.let { "日程中的下次安排：${cn.afei.jiji.ai.DateFacts.label(it)}" } ?: "目前没有后续日程", color = Forest, fontSize = 12.sp)
                        Row { TextButton(onClick = { allOpen = false; vm.edit(plan) }) { Text("查看计划") }
                            if (next != null) TextButton(onClick = { allOpen = false; vm.select(next) }) { Text("查看安排日期") }
                        }
                    }
                    HorizontalDivider(color = Soft)
                }
            }
        }
    }
    adjusting?.let { row -> PlanActionsSheet(row, busy, { change -> vm.adjust(row.plan, change) { adjusting = null } }, { adjusting = null; vm.edit(row.plan) }, { adjusting = null }) }
    if (historyOpen) {
    val history by vm.past.collectAsStateWithLifecycle()
    val historyQuery by vm.pastQuery.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = { historyOpen = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Paper) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Text("过往计划", style = MaterialTheme.typography.titleLarge)
            Field("查找标题或日期", historyQuery, { vm.pastQuery.value = it })
            LazyColumn(contentPadding = PaddingValues(vertical = 16.dp)) {
                if (history.isEmpty()) item { EmptyState("没有找到过往计划。") }
                items(history, key = { it.first.meta.id }) { (plan, state) ->
                    Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(13.dp)).padding(14.dp)) {
                        Row { Text(plan.title, modifier = Modifier.weight(1f), fontSize = 16.sp); Text(state, color = Muted, fontSize = 12.sp) }
                        Text("${plan.kind.chinese()} · ${plan.startDate} — ${plan.endDate.orEmpty()}", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                        Row {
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
