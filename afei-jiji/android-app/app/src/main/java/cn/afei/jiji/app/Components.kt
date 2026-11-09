package cn.afei.jiji.app

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import java.time.LocalDate
import java.time.LocalTime

private val iconPaths = mapOf(
    "ledger" to "M5 4H18A1 1 0 0 1 19 5V20H6A3 3 0 0 1 3 17V6A2 2 0 0 1 5 4M3 16H19M7 4V12M10 8H15M10 12H13",
    "plan" to "M4 5H20V21H4ZM8 3V7M16 3V7M4 10H20M9 15L11 17L15 13",
    "ai" to "M4 13C4 8 8 5 12 5S20 8 20 13C20 17 17 20 12 20H6L3 21L4 17M12 1L13 4M12 9V11M8 13H9M15 13H16M9 16C10.5 17.3 13.5 17.3 15 16",
    "health" to "M20 5A5 5 0 0 0 12 6A5 5 0 0 0 4 5C0 9 5 16 12 21C19 16 24 9 20 5M4 12H8L10 8L13 16L15 12H20",
    "weight" to "M4 4H20V21H4ZM8 8C10 6 14 6 16 8L14 12H10ZM12 7V10",
    "me" to "M8 8A4 4 0 1 0 16 8A4 4 0 1 0 8 8M4 21V19A8 8 0 0 1 20 19V21",
    "plus" to "M12 5V19M5 12H19",
    "more" to "M4 12H5M11 12H12M18 12H19",
    "close" to "M6 6L18 18M6 18L18 6",
    "back" to "M15 5L8 12L15 19",
    "next" to "M8 5L15 12L8 19",
    "send" to "M12 19V5M7 10L12 5L17 10",
    "keyboard" to "M3 5H21V19H3ZM6 9H7M10 9H11M14 9H15M18 9H19M6 12H7M10 12H11M14 12H15M18 12H19M7 16H17",
    "voice" to "M3 12A9 9 0 1 0 21 12A9 9 0 1 0 3 12M8 10V14M12 7V17M16 9V15",
    "mic" to "M9 5A3 3 0 0 1 15 5V11A3 3 0 0 1 9 11ZM6 10V11A6 6 0 0 0 18 11V10M12 17V21M9 21H15",
    "image" to "M4 4H20V20H4ZM4 16L9 11L13 15L16 12L20 16M15 8H16",
    "camera" to "M3 7H7L9 4H15L17 7H21V20H3ZM8 13A4 4 0 1 0 16 13A4 4 0 1 0 8 13",
    "note" to "M5 3H19V16L14 21H5ZM14 21V16H19M8 8H16M8 12H14",
    "backup" to "M4 4H20V20H4ZM8 4V10H16V4M8 20V14H16V20",
    "key" to "M3 9A5 5 0 1 0 13 9A5 5 0 1 0 3 9M12 13L20 21M15 16L18 13M18 19L21 16",
    "bell" to "M5 16H19L17 13V9A5 5 0 0 0 7 9V13ZM10 20H14",
    "search" to "M3 10A7 7 0 1 0 17 10A7 7 0 1 0 3 10M15 15L21 21",
    "food" to "M6 3V9M4 3V7C4 9 8 9 8 7V3M6 9V21M16 3V21M16 3C12 7 12 13 16 13",
    "water" to "M12 3C9 7 5 11 5 15A7 7 0 0 0 19 15C19 11 15 7 12 3M8 15A4 4 0 0 0 12 19",
    "transport" to "M5 4H19V18H5ZM5 10H19M8 18V21M16 18V21M8 14H9M15 14H16",
    "shopping" to "M5 7H19L18 21H6ZM9 7V5A3 3 0 0 1 15 5V7",
)

@Composable fun SketchIcon(name: String, modifier: Modifier = Modifier.size(21.dp), color: Color = Forest) {
    val path = remember(name) { PathParser().parsePathString(iconPaths[name] ?: iconPaths.getValue("plus")).toPath() }
    Canvas(modifier) { val factor = size.width / 24; withTransform({ scale(factor, factor, pivot = androidx.compose.ui.geometry.Offset.Zero) }) {
        drawPath(path, color, style = Stroke(width = 1.7f, cap = StrokeCap.Round))
    } }
}

@Composable fun PageHeader(title: String, subtitle: String, action: (() -> Unit)? = null, icon: String = "plus", onSearch: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleLarge); Text(subtitle, color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 5.dp)) }
        if (onSearch != null) IconButton(onClick = onSearch, modifier = Modifier.semantics { contentDescription = "全局搜索" }) { SketchIcon("search") }
        if (action != null) IconButton(onClick = action, modifier = Modifier.size(48.dp).semantics { contentDescription = if (icon == "plus") "添加$title" else "查看$title" }) { Box(Modifier.size(34.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) { SketchIcon(icon, Modifier.size(18.dp)) } }
    }
}

@Composable fun EmptyState(text: String, modifier: Modifier = Modifier) { Text(text, color = Muted, fontSize = 16.sp, modifier = modifier.fillMaxWidth().padding(vertical = 35.dp)) }
@Composable fun SoftButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FilledTonalButton(onClick, modifier.fillMaxWidth(), shape = RoundedCornerShape(13.dp), colors = ButtonDefaults.filledTonalButtonColors(containerColor = Soft, contentColor = Forest)) { SketchIcon("plus", Modifier.size(16.dp)); Spacer(Modifier.width(7.dp)); Text(label, fontSize = 16.sp) }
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
            IconButton(onClick = { val day = runCatching { LocalDate.parse(value) }.getOrDefault(LocalDate.now()); DatePickerDialog(context, { _, y, m, d -> onValueChange(LocalDate.of(y, m + 1, d).toString()) }, day.year, day.monthValue - 1, day.dayOfMonth).show() }) { SketchIcon("plan", Modifier.size(18.dp)) }
        })
}
@Composable fun TimeField(label: String, value: String, onValueChange: (String) -> Unit) {
    val context = LocalContext.current
    OutlinedTextField(value, onValueChange, Modifier.fillMaxWidth(), label = { Text(label, fontSize = 14.sp) }, singleLine = true, textStyle = MaterialTheme.typography.bodyMedium,
        placeholder = { Text("未提供时分，可留空", fontSize = 12.sp) }, shape = RoundedCornerShape(12.dp), trailingIcon = {
            TextButton(onClick = { val time = runCatching { LocalTime.parse(value) }.getOrDefault(LocalTime.now()); TimePickerDialog(context, { _, h, m -> onValueChange("%02d:%02d".format(h, m)) }, time.hour, time.minute, true).show() }) { Text("选择", fontSize = 12.sp) }
        })
}
@OptIn(ExperimentalLayoutApi::class)
@Composable fun <T> ChoiceRow(choices: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = (maxWidth.value / (104 * scale)).toInt().coerceIn(1, choices.size.coerceAtLeast(1))
        val width = (maxWidth - 6.dp * (columns - 1)) / columns
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            choices.forEach { (value, label) -> FilterChip(selected == value, onClick = { onSelect(value) }, label = { Text(label, fontSize = 12.sp) }, modifier = Modifier.width(width).heightIn(min = 48.dp)) }
        }
    }
}
