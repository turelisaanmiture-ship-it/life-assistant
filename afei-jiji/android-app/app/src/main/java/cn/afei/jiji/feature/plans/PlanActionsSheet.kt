package cn.afei.jiji.feature.plans

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.afei.jiji.app.*
import cn.afei.jiji.domain.*
import cn.afei.jiji.feature.account.AppSheet
import java.time.LocalDate

@Composable fun PlanActionsSheet(row: PlanDay, busy: Set<String>, save: (Mutation.Schedule) -> Unit, edit: () -> Unit, close: () -> Unit) {
    val options = listOf("skip" to "跳过这一次", "reset" to "恢复这次原安排", "move" to "推迟这一次", "time" to "只改这次时间", "future_time" to "修改后续时间", "pause" to "暂停一段时间", "resume" to "恢复后续安排")
    var op by remember { mutableStateOf(if (row.scheduleState == "paused") "resume" else if (row.scheduleState != null) "reset" else "skip") }
    var menu by remember { mutableStateOf(false) }
    var source by remember { mutableStateOf(row.sourceDay.toString()) }
    var from by remember { mutableStateOf(maxOf(LocalDate.now(), row.day).toString()) }
    var until by remember { mutableStateOf(maxOf(LocalDate.now(), row.day).plusDays(6).toString()) }
    var target by remember { mutableStateOf(maxOf(LocalDate.now(), row.day).plusDays(1).toString()) }
    var clock by remember { mutableStateOf(row.displayClock.orEmpty()) }
    val change = Mutation.Schedule(row.plan.meta.id, op, if (op in setOf("pause", "resume", "future_time")) from else source,
        until.takeIf { op == "pause" && it.isNotBlank() }, target.takeIf { op == "move" }, clock.takeIf { op in setOf("time", "future_time", "move") && it.isNotBlank() }, expectedVersion = row.plan.meta.version)
    AppSheet("调整计划", close, footer = {
        Button(onClick = { save(change) }, enabled = row.plan.meta.id !in busy, modifier = Modifier.fillMaxWidth()) { Text("确认调整") }
        TextButton(onClick = edit, enabled = row.plan.meta.id !in busy, modifier = Modifier.fillMaxWidth()) { Text("编辑基本信息／取消整个计划") }
    }) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(row.plan.title, style = MaterialTheme.typography.titleMedium)
            Text("原安排 ${row.sourceDay} · 当前显示 ${row.day}", color = Muted)
            Box {
                OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth()) { Text(options.first { it.first == op }.second) }
                DropdownMenu(menu, { menu = false }) { options.forEach { (key, text) -> DropdownMenuItem(text = { Text(text) }, onClick = { op = key; menu = false }) } }
            }
            if (op in setOf("skip", "reset", "move", "time")) DateField("仅调整哪一次（原日期）", source, { source = it })
            else DateField("从哪天开始", from, { from = it })
            if (op == "pause") DateField("暂停至（留空表示直到恢复）", until, { until = it }, optional = true)
            if (op == "move") DateField("推迟到", target, { target = it })
            if (op in setOf("time", "future_time", "move")) TimeField(if (op == "move") "这次提醒时间（留空沿用）" else "新提醒时间（留空不提醒）", clock, { clock = it })
            Text(change.description(), color = Forest)
            Text("跳过和暂停会停止相应提醒。仅一次的调整保留其他日期；修改后续时间保留过去安排。推迟到同一天的多次安排各自保留完成状态。", color = Muted)
            Spacer(Modifier.height(24.dp))
        }
    }
}
