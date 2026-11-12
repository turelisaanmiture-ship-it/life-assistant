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

/** Measures the date and range together before deciding whether a second row is needed. */
@Composable fun DateHeader(title: String, current: String?, previous: String, next: String, back: () -> Unit, forward: () -> Unit, currentContent: (@Composable () -> Unit)? = null) {
    val measurer = rememberTextMeasurer()
    val dateStyle = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
    SubcomposeLayout(Modifier.fillMaxWidth()) { constraints ->
        val width = constraints.maxWidth
        val button = 48.dp.roundToPx()
        val gap = 8.dp.roundToPx()
        val available = (width - button * 2).coerceAtLeast(0)
        val range = subcompose("range") {
            Box(Modifier.testTag("date-range")) { if (currentContent != null) currentContent() else current?.let { Text(it, color = Forest, fontSize = 12.sp) } }
        }.single().measure(Constraints(maxWidth = available))
        val intrinsicWidth = measurer.measure(AnnotatedString(title), dateStyle, softWrap = false).multiParagraph.maxIntrinsicWidth
        val dateWidth = (ceil(intrinsicWidth).toInt() + 1.dp.roundToPx()).coerceAtMost(width)
        val date = subcompose("date") {
            Text(title, Modifier.testTag("date-title"), style = dateStyle, textAlign = TextAlign.Center)
        }.single().measure(Constraints.fixedWidth(dateWidth))
        val left = subcompose("previous") { IconButton(onClick = back, modifier = Modifier.size(48.dp).semantics { contentDescription = previous }) { ReiconIcon("back", Modifier.size(18.dp)) } }.single().measure(Constraints.fixed(button, button))
        val right = subcompose("next") { IconButton(onClick = forward, modifier = Modifier.size(48.dp).semantics { contentDescription = next }) { ReiconIcon("next", Modifier.size(18.dp)) } }.single().measure(Constraints.fixed(button, button))
        val dateNeedsFullRow = date.width > available
        val together = range.width == 0 || date.width + 2 * (range.width + gap) <= available
        val rowHeight = if (dateNeedsFullRow) date.height else maxOf(button, date.height, if (together) range.height else 0)
        val controlsHeight = maxOf(button, range.height)
        val height = rowHeight + when { dateNeedsFullRow -> controlsHeight + gap; together -> 0; else -> range.height + gap }
        layout(width, height) {
            if (dateNeedsFullRow) {
                date.placeRelative((width - date.width) / 2, 0)
                left.placeRelative(0, rowHeight + gap + (controlsHeight - button) / 2)
                right.placeRelative(width - button, rowHeight + gap + (controlsHeight - button) / 2)
                range.placeRelative((width - range.width) / 2, rowHeight + gap + (controlsHeight - range.height) / 2)
            } else {
                left.placeRelative(0, (rowHeight - left.height) / 2)
                right.placeRelative(width - button, (rowHeight - right.height) / 2)
                date.placeRelative((width - date.width) / 2, (rowHeight - date.height) / 2)
                if (together) range.placeRelative((width + date.width) / 2 + gap, (rowHeight - range.height) / 2)
                else range.placeRelative((width - button - range.width).coerceAtLeast(0), rowHeight + gap)
            }
        }
    }
}
