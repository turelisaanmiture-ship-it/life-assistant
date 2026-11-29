package cn.afei.jiji.feature.ledger

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.afei.jiji.app.*
import cn.afei.jiji.data.local.BalanceReadout
import cn.afei.jiji.data.local.LedgerTotals
import cn.afei.jiji.domain.LedgerMoneyEvent
import cn.afei.jiji.domain.Money
import cn.afei.jiji.domain.QuotaStatus
import kotlin.math.ceil

@Composable fun LedgerSummaryCard(totals: LedgerTotals?, quota: QuotaStatus?, filtered: Boolean = false, modifier: Modifier = Modifier,
    balance: BalanceReadout? = null, moneyEvent: LedgerMoneyEvent? = null, onMoneyFinished: () -> Unit = {}) {
    val clearFeedback by rememberUpdatedState(onMoneyFinished)
    DisposableEffect(Unit) { onDispose { clearFeedback() } }
    TiltPanel(modifier.padding(top = 8.dp).washiTape(TapeRust, at = .18f, angle = -6f).testTag("ledger-summary"), decorated = true, tiltMultiplier = 1.4f) {
        SubcomposeLayout(Modifier.fillMaxWidth()) { constraints ->
            val width = constraints.maxWidth
            val padding = 18.dp.roundToPx()
            val gap = 9.dp.roundToPx()
            val top = subcompose("totals") {
                Column {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("当前余额 · BALANCE", Modifier.weight(1f), style = KickerStyle)
                        ReiconIcon("wallet", Modifier.size(22.dp).testTag("ledger-wallet-decoration"), Rust)
                    }
                    BalanceAmount(balance, moneyEvent, onMoneyFinished, Modifier.fillMaxWidth().padding(top = 3.dp, bottom = 14.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        SummaryMetric("收入", totals?.income, Sage, "ledger-income", Modifier.weight(1f))
                        Box(Modifier.padding(horizontal = 16.dp).width(1.dp).height(35.dp).background(Line))
                        SummaryMetric("支出", totals?.expense, Rust, "ledger-expense", Modifier.weight(1f))
                    }
                }
            }.single().measure(Constraints(maxWidth = width))
            val bottom = subcompose("quota") {
                Column(Modifier.testTag("ledger-quota-summary"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(when (quota?.quota?.period) { "day" -> "每日配额"; "week" -> "每周配额"; "month" -> "每月配额"; else -> "消费配额" }, Modifier.weight(1f), color = Muted, fontSize = 12.sp, lineHeight = 18.sp)
                        Text(quota?.quota?.let { "¥${Money.format(it.limitCents)}" } ?: if (quota == null) "—" else "未设置", color = Ink, fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
                    }
                    if (quota?.quota != null) QuotaMeter(quota, compact = true)
                }
            }.single().measure(Constraints(maxWidth = width))
            val cardHeight = maxOf(222.dp.roundToPx(), ceil((top.height + padding + gap) * 1.5).toInt(), (bottom.height + padding + gap) * 3)
            val dividerY = cardHeight * 2 / 3 - padding
            val divider = subcompose("divider") {
                HorizontalDivider(Modifier.testTag("ledger-summary-divider"), thickness = 1.dp, color = Line)
            }.single().measure(Constraints.fixedWidth(width))
            layout(width, cardHeight - padding * 2) {
                top.placeRelative(0, 0)
                divider.placeRelative(0, dividerY)
                bottom.placeRelative(0, dividerY + gap)
            }
        }
    }
}

// The label sits as a highlighter chip beside the amount, as in the reference; on a narrow card the amount drops below it.
@OptIn(ExperimentalLayoutApi::class)
@Composable private fun SummaryMetric(label: String, cents: Long?, dot: Color, tag: String, modifier: Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, Modifier.align(Alignment.CenterVertically).background(dot.copy(alpha = .22f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp).testTag("$tag-label"),
            color = Ink, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold)
        Text(cents?.let { "¥ ${Money.format(it)}" } ?: "—", Modifier.align(Alignment.CenterVertically).testTag(tag), color = if (tag == "ledger-expense") Rust else Ink, fontFamily = Display, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold)
    }
}
