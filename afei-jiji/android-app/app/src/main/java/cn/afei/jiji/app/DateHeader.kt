package cn.afei.jiji.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable fun DateHeader(title: String, current: String?, previous: String, next: String, back: () -> Unit, forward: () -> Unit, currentContent: (@Composable () -> Unit)? = null) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth.value / LocalDensity.current.fontScale < 320f
        val titleWidth = maxWidth - 184.dp
        val label: @Composable () -> Unit = { if (currentContent != null) currentContent() else current?.let { Text(it, color = Forest, fontSize = 12.sp) } }
        if (compact) Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = back, modifier = Modifier.semantics { contentDescription = previous }) { SketchIcon("back", Modifier.size(17.dp)) }
                Text(title, Modifier.weight(1f), textAlign = TextAlign.Center, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                IconButton(onClick = forward, modifier = Modifier.semantics { contentDescription = next }) { SketchIcon("next", Modifier.size(17.dp)) }
            }
            Box(Modifier.fillMaxWidth().heightIn(min = 24.dp).padding(end = 52.dp), contentAlignment = Alignment.CenterEnd) { label() }
        } else Box(Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            IconButton(onClick = back, modifier = Modifier.align(Alignment.CenterStart).semantics { contentDescription = previous }) { SketchIcon("back", Modifier.size(17.dp)) }
            Text(title, Modifier.align(Alignment.Center).widthIn(max = titleWidth), textAlign = TextAlign.Center, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Box(Modifier.align(Alignment.CenterEnd).padding(end = 52.dp)) { label() }
            IconButton(onClick = forward, modifier = Modifier.align(Alignment.CenterEnd).semantics { contentDescription = next }) { SketchIcon("next", Modifier.size(17.dp)) }
        }
    }
}
