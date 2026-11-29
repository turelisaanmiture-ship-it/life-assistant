package cn.afei.jiji.app

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
import java.time.LocalDate
import java.time.LocalTime

data class PageAction(val label: String, val icon: String, val onClick: () -> Unit, val enabled: Boolean = true)

@Composable fun PageActionsMenu(title: String, actions: List<PageAction>, description: String = "${title}更多选项") {
    var expanded by remember { mutableStateOf(false) }
    Box {
        ToolButton(description, "more") { expanded = true }
        DropdownMenu(expanded, { expanded = false }, containerColor = CardPaper, shape = RoundedCornerShape(18.dp), tonalElevation = 0.dp) {
            actions.forEach { action -> DropdownMenuItem(text = { Text(action.label, fontSize = 15.sp) }, leadingIcon = { ReiconIcon(action.icon, Modifier.size(20.dp)) },
                enabled = action.enabled, onClick = { expanded = false; action.onClick() }) }
        }
    }
}

/**
 * The big page title now lives in the masthead above the tabs, so a page header is a slim strip:
 * a handwritten aside on the left and the page's tools on the right. The title still names the tools for screen readers.
 */
@Composable fun PageHeader(title: String, subtitle: String, action: (() -> Unit)? = null, icon: String = "plus", onSearch: (() -> Unit)? = null, actions: List<PageAction> = emptyList(), compactMode: Boolean = false) {
    val density = LocalDensity.current
    val compact = compactMode || with(density) { LocalWindowInfo.current.containerSize.height.toDp() } < 600.dp || density.fontScale >= 1.5f
    Row(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 6.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            if (!compact) {
                Box(Modifier.size(6.dp).background(Orange, CircleShape))
                Spacer(Modifier.width(8.dp))
                Text(subtitle, style = NoteHandStyle, maxLines = 2)
            }
        }
        if (onSearch != null) ToolButton("全局搜索", "search", onSearch)
        if (actions.isNotEmpty()) PageActionsMenu(title, actions)
        else if (action != null) ToolButton(if (icon == "plus") "添加$title" else "查看$title", icon, action)
    }
}

/** A round paper button for a page tool. */
@Composable fun ToolButton(description: String, icon: String, onClick: () -> Unit) {
    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(38.dp).background(CardPaper, CircleShape).border(1.dp, Line, CircleShape)
            .bouncyClickable(role = androidx.compose.ui.semantics.Role.Button, pressedScale = .88f, onClick = onClick)
            .semantics { contentDescription = description }, contentAlignment = Alignment.Center) { ReiconIcon(icon, Modifier.size(19.dp)) }
    }
}

@Composable fun EmptyState(text: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("— 这里还空着 —", style = KickerStyle)
        Text(text, style = NoteHandStyle.copy(fontSize = 16.sp, lineHeight = 22.sp), textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
    }
}
@Composable fun SoftButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FilledTonalButton(onClick, modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), colors = ButtonDefaults.filledTonalButtonColors(containerColor = Soft, contentColor = Rust)) { ReiconIcon("plus", Modifier.size(16.dp), Rust); Spacer(Modifier.width(7.dp)); Text(label, fontSize = 16.sp, fontWeight = FontWeight.Medium) }
}
@Composable fun SmallSection(title: String, actionLabel: String? = null, action: (() -> Unit)? = null) {
    // Magazine section label: serif title, a short rust rule, and an optional quiet link.
    Row(Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(14.dp).height(2.dp).background(Rust))
        Spacer(Modifier.width(8.dp))
        Text(title, style = SectionTitleStyle, modifier = Modifier.weight(1f))
        if (action != null && actionLabel != null) TextButton(onClick = action) { Text(actionLabel, fontSize = 12.sp, color = Rust) }
    }
}
@Composable fun Field(label: String, value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier, singleLine: Boolean = true, placeholder: String = "", keyboardType: androidx.compose.ui.text.input.KeyboardType = androidx.compose.ui.text.input.KeyboardType.Text) {
    OutlinedTextField(value, onValueChange, modifier.fillMaxWidth(), label = { Text(label, fontSize = 14.sp) }, placeholder = { Text(placeholder, fontSize = 14.sp) }, singleLine = singleLine,
        shape = RoundedCornerShape(14.dp), textStyle = MaterialTheme.typography.bodyMedium, colors = paperFieldColors(), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = keyboardType))
}
@Composable fun DateField(label: String, value: String, onValueChange: (String) -> Unit, optional: Boolean = false) {
    val context = LocalContext.current
    OutlinedTextField(value, onValueChange, Modifier.fillMaxWidth(), label = { Text(label, fontSize = 14.sp) }, singleLine = true, textStyle = MaterialTheme.typography.bodyMedium,
        placeholder = { Text(if (optional) "可留空" else "YYYY-MM-DD", fontSize = 12.sp) }, shape = RoundedCornerShape(14.dp), colors = paperFieldColors(), trailingIcon = {
            IconButton(onClick = { val day = runCatching { LocalDate.parse(value) }.getOrDefault(LocalDate.now()); DatePickerDialog(context, { _, y, m, d -> onValueChange(LocalDate.of(y, m + 1, d).toString()) }, day.year, day.monthValue - 1, day.dayOfMonth).show() }) { ReiconIcon("plan", Modifier.size(18.dp)) }
        })
}
@Composable fun TimeField(label: String, value: String, onValueChange: (String) -> Unit) {
    val context = LocalContext.current
    OutlinedTextField(value, onValueChange, Modifier.fillMaxWidth(), label = { Text(label, fontSize = 14.sp) }, singleLine = true, textStyle = MaterialTheme.typography.bodyMedium,
        placeholder = { Text("未提供时分，可留空", fontSize = 12.sp) }, shape = RoundedCornerShape(14.dp), colors = paperFieldColors(), trailingIcon = {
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
                        PillChoice(selected == value, label, style, Modifier.weight(1f).heightIn(min = 48.dp).fillMaxHeight()) { onSelect(value) }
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

@Composable fun paperFieldColors() = OutlinedTextFieldDefaults.colors(focusedBorderColor = Rust, unfocusedBorderColor = Line, focusedLabelColor = Rust,
    cursorColor = Rust, focusedContainerColor = CardPaper, unfocusedContainerColor = CardPaper)

/** A pill that fills with terracotta when chosen; the fill and text color ease, the pill springs when pressed. */
@Composable fun PillChoice(selected: Boolean, label: String, style: TextStyle, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val motion = rememberMotionEnabled()
    val fill by androidx.compose.animation.animateColorAsState(if (selected) Rust else CardPaper, androidx.compose.animation.core.tween(if (motion) 220 else 0), label = "pill-fill")
    val ink by androidx.compose.animation.animateColorAsState(if (selected) CardPaper else Ink, androidx.compose.animation.core.tween(if (motion) 220 else 0), label = "pill-ink")
    val shape = RoundedCornerShape(24.dp)
    Box(modifier.background(fill, shape).border(1.dp, if (selected) Rust else Line, shape)
        .semantics { this.selected = selected; role = androidx.compose.ui.semantics.Role.Checkbox }
        .bouncyClickable(pressedScale = .94f, onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Text(label, style = style.copy(color = ink, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
}
