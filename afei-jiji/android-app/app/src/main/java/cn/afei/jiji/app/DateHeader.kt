package cn.afei.jiji.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ceil

/** Keeps the date and its range control together between the two navigation buttons. */
@Composable fun DateHeader(title: String, current: String?, previous: String, next: String, back: () -> Unit, forward: () -> Unit, currentContent: (@Composable () -> Unit)? = null) {
    val measurer = rememberTextMeasurer()
    SubcomposeLayout(Modifier.fillMaxWidth()) { constraints ->
        val width = constraints.maxWidth
        val button = 48.dp.roundToPx()
        val gap = 6.dp.roundToPx()
        val available = (width - button * 2).coerceAtLeast(0)
        val range = subcompose("range") {
            Box(Modifier.testTag("date-range")) { if (currentContent != null) currentContent() else current?.let { Text(it, color = Rust, fontSize = 12.sp) } }
        }.single().measure(Constraints(maxWidth = available))
        val spacing = if (range.width > 0) gap else 0
        val dateAvailable = (available - range.width - spacing).coerceAtLeast(1)
        fun style(size: Int) = TextStyle(fontFamily = Display, fontSize = size.sp, lineHeight = (size + 6).sp, fontWeight = FontWeight.Bold, color = Ink)
        fun textWidth(size: Int) = ceil(measurer.measure(AnnotatedString(title), style(size), softWrap = false).multiParagraph.maxIntrinsicWidth).toInt() + 1.dp.roundToPx()
        val fontSize = (18 downTo 14).firstOrNull { textWidth(it) <= dateAvailable } ?: 14
        val dateWidth = textWidth(fontSize).coerceAtMost(dateAvailable)
        val date = subcompose("date") {
            Text(title, Modifier.testTag("date-title"), style = style(fontSize), textAlign = TextAlign.Center)
        }.single().measure(Constraints.fixedWidth(dateWidth))
        val left = subcompose("previous") { IconButton(onClick = back, modifier = Modifier.size(48.dp).semantics { contentDescription = previous }) { ReiconIcon("back", Modifier.size(18.dp)) } }.single().measure(Constraints.fixed(button, button))
        val right = subcompose("next") { IconButton(onClick = forward, modifier = Modifier.size(48.dp).semantics { contentDescription = next }) { ReiconIcon("next", Modifier.size(18.dp)) } }.single().measure(Constraints.fixed(button, button))
        val height = maxOf(button, date.height, range.height)
        val start = button + (available - date.width - spacing - range.width) / 2
        layout(width, height) {
            left.placeRelative(0, (height - button) / 2)
            right.placeRelative(width - button, (height - button) / 2)
            date.placeRelative(start, (height - date.height) / 2)
            range.placeRelative(start + date.width + spacing, (height - range.height) / 2)
        }
    }
}
