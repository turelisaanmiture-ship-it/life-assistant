package cn.afei.jiji.feature.plans

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.afei.jiji.app.*
import cn.afei.jiji.domain.*

@Composable fun PlanChecklist(row: PlanDay, enabled: Boolean, toggle: (String, Boolean) -> Unit, complete: () -> Unit) {
    val steps = PlanContent.steps(row.plan, row.progress)
    if (steps.isEmpty()) return
    var expanded by rememberSaveable(row.plan.meta.id, row.sourceDay.toString()) { mutableStateOf(false) }
    val checked = if (row.progress?.done == true) steps.map { it.id }.toSet() else PlanContent.checked(row.progress)
    TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
        Text("动作 ${checked.size}/${steps.size} · ${if (expanded) "收起" else "展开"}", modifier = Modifier.weight(1f), color = Forest, fontSize = 12.sp)
    }
    if (expanded) {
        if (row.progress?.stepsSnapshotJson != null && row.progress.stepsSnapshotJson != row.plan.stepsJson) Text("这次保留开始时的动作，后续安排使用修改后的清单。", color = Muted, fontSize = 12.sp)
        steps.forEach { step ->
            val done = step.id in checked
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { contentDescription = "动作：${step.title}" }
                .toggleable(value = done, enabled = enabled, role = Role.Checkbox, onValueChange = { toggle(step.id, it) }).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(done, onCheckedChange = null, enabled = enabled)
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text(step.title, fontSize = 16.sp, color = if (done) Muted else Ink, textDecoration = if (done) TextDecoration.LineThrough else null)
                    if (step.detail.isNotBlank()) Text(step.detail, fontSize = 12.sp, color = Muted, modifier = Modifier.padding(top = 3.dp))
                }
            }
        }
        TextButton(onClick = complete, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(if (row.progress?.done == true) "撤销整次完成" else "完成整次", fontSize = 12.sp) }
    }
}
