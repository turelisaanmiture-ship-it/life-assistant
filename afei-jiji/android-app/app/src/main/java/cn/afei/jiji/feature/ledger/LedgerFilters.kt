package cn.afei.jiji.feature.ledger

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.afei.jiji.app.*

@Composable fun LedgerFilters(type: String, advanced: Boolean, choose: (String) -> Unit, other: () -> Unit) {
    val values = listOf("" to "全部", "EXPENSE" to "支出", "INCOME" to "收入", "REFUND" to "退款", "TRANSFER" to "转账", "more" to "其他")
    val scale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxOf((maxWidth - 25.dp) / 6, maxOf(48.dp, (26f * scale + 8f).dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            values.forEach { (value, title) ->
                val active = if (value == "more") advanced else value == type
                Surface(Modifier.width(width).heightIn(min = 48.dp).semantics { selected = active }
                    .clickable(role = Role.Tab) { if (value == "more") other() else choose(value) },
                    shape = RoundedCornerShape(24.dp), color = if (active) Ink else CardPaper,
                    border = if (active) null else androidx.compose.foundation.BorderStroke(1.dp, Line)) {
                    Box(Modifier.padding(horizontal = 2.dp, vertical = 10.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
                        Text(title, fontSize = 12.sp, textAlign = TextAlign.Center, color = if (active) CardPaper else Muted, maxLines = 1, fontWeight = if (active) androidx.compose.ui.text.font.FontWeight.Bold else null)
                    }
                }
            }
        }
    }
}
