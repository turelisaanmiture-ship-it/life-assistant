package cn.afei.jiji.app

import androidx.compose.foundation.background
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
        // Keep boundary drags and flings inside the content instead of moving the whole form.
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), sheetGesturesEnabled = false, dragHandle = null) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.94f).imePadding().padding(horizontal = 20.dp).testTag("sheet-frame")) {
            // A small torn tab of kraft paper stands in for the drag handle.
            Box(Modifier.fillMaxWidth().padding(top = 10.dp), contentAlignment = Alignment.Center) { Box(Modifier.width(44.dp).height(5.dp).background(TapeKraft, androidx.compose.foundation.shape.RoundedCornerShape(3.dp))) }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = SectionTitleStyle.copy(fontSize = 22.sp, lineHeight = 28.sp))
                IconButton(onClick = onDismiss, enabled = !busy, modifier = Modifier.size(48.dp).semantics { contentDescription = "关闭$title" }) { ReiconIcon("close", Modifier.size(20.dp)) }
            }
            Column(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp).testTag("sheet-content"), content = content)
            if (footer != null) {
                DashedRule()
                Column(Modifier.fillMaxWidth().padding(vertical = 10.dp).testTag("sheet-footer"), verticalArrangement = Arrangement.spacedBy(6.dp), content = footer)
            }
        }
    }
}
