package cn.afei.jiji.feature.ledger

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.afei.jiji.domain.Money
import cn.afei.jiji.domain.QuotaStatus
import cn.afei.jiji.domain.QuotaRules
import java.math.BigDecimal
import java.math.RoundingMode

@OptIn(ExperimentalLayoutApi::class)
@Composable fun QuotaMeter(value: QuotaStatus, compact: Boolean = false) {
    val limit = value.quota?.limitCents ?: return
    val fraction = (value.used.toDouble() / limit.coerceAtLeast(1)).toFloat()
    val over = value.over > 0
    val state = when { over -> "已超额"; value.categories.any { it.over > 0 } -> "分类超额"; value.remaining == 0L -> "配额已用完"; fraction >= .8f -> "接近配额"; else -> "配额内" }
    val accent = when { value.excessSignal > 0 -> Color(0xFFFF928A); fraction >= .8f -> Color(0xFFFFD28E); else -> Color(0xFFD5E7B4) }
    val progress by animateFloatAsState(fraction.coerceIn(0f, 1f), label = "quota-spending")
    val percent = BigDecimal.valueOf(value.used).multiply(BigDecimal.valueOf(100)).divide(BigDecimal.valueOf(limit.coerceAtLeast(1)), 0, RoundingMode.DOWN).toPlainString() + "%"
    Column(Modifier.fillMaxWidth().padding(top = 3.dp)) {
        if (compact) CompactQuotaReadout("已花 ¥${Money.format(value.used)}",
            (if (over) "超额 ¥${Money.format(value.over)} · " else if (value.categories.any { it.over > 0 }) "分类超额 · " else "") + percent, accent)
        else Row(verticalAlignment = Alignment.CenterVertically) {
            Text("已花 ¥${Money.format(value.used)}", Modifier.weight(1f), color = Color.White, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
            Text(state, color = accent, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.background(accent.copy(alpha = .13f), RoundedCornerShape(7.dp)).padding(horizontal = 8.dp, vertical = 5.dp))
        }
        Box(Modifier.padding(top = if (compact) 6.dp else 8.dp, bottom = if (compact) 0.dp else 7.dp).fillMaxWidth().height(3.dp)
            .background(Color.White.copy(alpha = .13f), RoundedCornerShape(5.dp)).semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(fraction.coerceIn(0f, 1f), 0f..1f)
                stateDescription = "$state，已使用$percent"
            }) {
            if (progress > 0f) Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(accent, RoundedCornerShape(5.dp)))
        }
        if (!compact) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(if (over) "超出 ¥${Money.format(value.over)}" else "还可花 ¥${Money.format(value.remaining)}", color = accent, fontSize = 12.sp, lineHeight = 16.sp)
                Text("已使用 $percent", color = accent, fontSize = 12.sp, lineHeight = 16.sp)
            }
            Text("统计范围：${QuotaRules.scope(value.quota!!)}", color = Color.White.copy(alpha = .78f), fontSize = 10.sp, lineHeight = 14.sp, modifier = Modifier.padding(top = 4.dp))
            value.categories.forEach { category ->
                HorizontalDivider(Modifier.padding(vertical = 5.dp), color = Color.White.copy(alpha = .15f))
                Text("${category.category}：已花 ¥${Money.format(category.used)} / 限额 ¥${Money.format(category.limitCents)}", color = Color.White, fontSize = 13.sp, lineHeight = 18.sp)
                Text(if (category.over > 0) "超出 ¥${Money.format(category.over)}" else "还可花 ¥${Money.format(category.remaining)}",
                    color = if (category.over > 0) Color(0xFFFFC7BA) else Color.White.copy(alpha = .78f), fontSize = 12.sp, lineHeight = 16.sp)
            }
        }
    }
}

@Composable private fun CompactQuotaReadout(spent: String, status: String, accent: Color) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val spentStyle = LocalTextStyle.current.copy(color = Color.White, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
    val statusStyle = LocalTextStyle.current.copy(color = accent, fontSize = 12.sp, lineHeight = 16.sp)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val spentWidth = kotlin.math.ceil(measurer.measure(AnnotatedString(spent), spentStyle, softWrap = false).multiParagraph.maxIntrinsicWidth).toInt()
        val statusWidth = kotlin.math.ceil(measurer.measure(AnnotatedString(status), statusStyle, softWrap = false).multiParagraph.maxIntrinsicWidth).toInt() + with(density) { 1.dp.roundToPx() }
        if (spentWidth + statusWidth + with(density) { 8.dp.roundToPx() } > constraints.maxWidth) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(spent, Modifier.fillMaxWidth(), style = spentStyle)
                Text(status, Modifier.fillMaxWidth(), style = statusStyle)
            }
        } else Row(verticalAlignment = Alignment.CenterVertically) {
            Text(spent, Modifier.weight(1f), style = spentStyle)
            Text(status, Modifier.width(with(density) { statusWidth.toDp() }), style = statusStyle)
        }
    }
}
