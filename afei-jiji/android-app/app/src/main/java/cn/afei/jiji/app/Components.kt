package cn.afei.jiji.app

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import java.time.LocalDate
import java.time.LocalTime

data class PageAction(val label: String, val icon: String, val onClick: () -> Unit, val enabled: Boolean = true)

@Composable fun PageActionsMenu(title: String, actions: List<PageAction>, description: String = "${title}更多选项") {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, modifier = Modifier.size(48.dp).semantics { contentDescription = description }) { ReiconIcon("more") }
        DropdownMenu(expanded, { expanded = false }, containerColor = Color.White, shape = RoundedCornerShape(18.dp), tonalElevation = 0.dp) {
            actions.forEach { action -> DropdownMenuItem(text = { Text(action.label, fontSize = 15.sp) }, leadingIcon = { ReiconIcon(action.icon, Modifier.size(20.dp)) },
                enabled = action.enabled, onClick = { expanded = false; action.onClick() }) }
        }
    }
}

@Composable fun PageHeader(title: String, subtitle: String, action: (() -> Unit)? = null, icon: String = "plus", onSearch: (() -> Unit)? = null, actions: List<PageAction> = emptyList(), compactMode: Boolean = false) {
    val density = LocalDensity.current
    val compact = compactMode || with(density) { LocalWindowInfo.current.containerSize.height.toDp() } < 600.dp || density.fontScale >= 1.5f
    Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold)
            if (!compact) Text(subtitle, color = Muted, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 4.dp))
        }
        if (onSearch != null) IconButton(onClick = onSearch, modifier = Modifier.semantics { contentDescription = "全局搜索" }) { ReiconIcon("search") }
        if (actions.isNotEmpty()) PageActionsMenu(title, actions)
        else if (action != null) IconButton(onClick = action, modifier = Modifier.size(48.dp).semantics { contentDescription = if (icon == "plus") "添加$title" else "查看$title" }) { ReiconIcon(icon) }
    }
}

@Composable fun EmptyState(text: String, modifier: Modifier = Modifier) { Text(text, color = Muted, fontSize = 16.sp, modifier = modifier.fillMaxWidth().padding(vertical = 35.dp)) }
@Composable fun SoftButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FilledTonalButton(onClick, modifier.fillMaxWidth(), shape = RoundedCornerShape(13.dp), colors = ButtonDefaults.filledTonalButtonColors(containerColor = Soft, contentColor = Forest)) { ReiconIcon("plus", Modifier.size(16.dp)); Spacer(Modifier.width(7.dp)); Text(label, fontSize = 16.sp) }
}
@Composable fun SmallSection(title: String, actionLabel: String? = null, action: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (action != null && actionLabel != null) TextButton(onClick = action) { Text(actionLabel, fontSize = 12.sp) }
    }
}
@Composable fun Field(label: String, value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier, singleLine: Boolean = true, placeholder: String = "", keyboardType: androidx.compose.ui.text.input.KeyboardType = androidx.compose.ui.text.input.KeyboardType.Text) {
    OutlinedTextField(value, onValueChange, modifier.fillMaxWidth(), label = { Text(label, fontSize = 14.sp) }, placeholder = { Text(placeholder, fontSize = 14.sp) }, singleLine = singleLine,
        shape = RoundedCornerShape(12.dp), textStyle = MaterialTheme.typography.bodyMedium, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = keyboardType))
}
@Composable fun DateField(label: String, value: String, onValueChange: (String) -> Unit, optional: Boolean = false) {
    val context = LocalContext.current
    OutlinedTextField(value, onValueChange, Modifier.fillMaxWidth(), label = { Text(label, fontSize = 14.sp) }, singleLine = true, textStyle = MaterialTheme.typography.bodyMedium,
        placeholder = { Text(if (optional) "可留空" else "YYYY-MM-DD", fontSize = 12.sp) }, shape = RoundedCornerShape(12.dp), trailingIcon = {
            IconButton(onClick = { val day = runCatching { LocalDate.parse(value) }.getOrDefault(LocalDate.now()); DatePickerDialog(context, { _, y, m, d -> onValueChange(LocalDate.of(y, m + 1, d).toString()) }, day.year, day.monthValue - 1, day.dayOfMonth).show() }) { ReiconIcon("plan", Modifier.size(18.dp)) }
        })
}
@Composable fun TimeField(label: String, value: String, onValueChange: (String) -> Unit) {
    val context = LocalContext.current
    OutlinedTextField(value, onValueChange, Modifier.fillMaxWidth(), label = { Text(label, fontSize = 14.sp) }, singleLine = true, textStyle = MaterialTheme.typography.bodyMedium,
        placeholder = { Text("未提供时分，可留空", fontSize = 12.sp) }, shape = RoundedCornerShape(12.dp), trailingIcon = {
            TextButton(onClick = { val time = runCatching { LocalTime.parse(value) }.getOrDefault(LocalTime.now()); TimePickerDialog(context, { _, h, m -> onValueChange("%02d:%02d".format(h, m)) }, time.hour, time.minute, true).show() }) { Text("选择", fontSize = 12.sp) }
        })
}
@Composable fun <T> ChoiceRow(choices: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    if (choices.isEmpty()) return
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val limit = if (choices.size == 4) 2 else minOf(3, choices.size)
        val textWidth = choices.maxOf { measurer.measure(AnnotatedString(it.second), style).size.width }
        val minimum = maxOf(80.dp, with(density) { textWidth.toDp() } + 32.dp)
        val columns = ((maxWidth.value + 8) / (minimum.value + 8)).toInt().coerceIn(1, limit)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            choices.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (value, label) ->
                        FilterChip(selected == value, onClick = { onSelect(value) }, label = { Text(label, style = style, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).fillMaxHeight(), shape = RoundedCornerShape(12.dp),
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Soft, selectedLabelColor = Forest))
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable fun ResponsivePair(modifier: Modifier = Modifier, first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit) {
    val scale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier.fillMaxWidth()) {
        if (maxWidth.value / scale < 280f) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { first(Modifier.fillMaxWidth()); second(Modifier.fillMaxWidth()) }
        else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { first(Modifier.weight(1f)); second(Modifier.weight(1f)) }
    }
}
