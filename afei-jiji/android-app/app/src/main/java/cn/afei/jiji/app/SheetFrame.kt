package cn.afei.jiji.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun SheetFrame(title: String, onDismiss: () -> Unit, busy: Boolean = false,
    footer: (@Composable ColumnScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = { if (!busy) onDismiss() }, containerColor = Paper,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), sheetGesturesEnabled = !busy, dragHandle = null) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.94f).imePadding().padding(horizontal = 20.dp).testTag("sheet-frame")) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { BottomSheetDefaults.DragHandle(Modifier.padding(top = 4.dp, bottom = 2.dp)) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                IconButton(onClick = onDismiss, enabled = !busy, modifier = Modifier.size(48.dp).semantics { contentDescription = "关闭$title" }) { ReiconIcon("close", Modifier.size(20.dp)) }
            }
            Column(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp), content = content)
            if (footer != null) {
                HorizontalDivider(color = Soft)
                Column(Modifier.fillMaxWidth().padding(vertical = 10.dp).testTag("sheet-footer"), verticalArrangement = Arrangement.spacedBy(6.dp), content = footer)
            }
        }
    }
}
