package cn.afei.jiji.feature.ledger

import androidx.compose.foundation.layout.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.afei.jiji.app.TiltPanel
import cn.afei.jiji.data.local.LedgerTotals
import cn.afei.jiji.domain.Money
import cn.afei.jiji.domain.QuotaStatus
import kotlin.math.ceil

@Composable fun LedgerSummaryCard(totals: LedgerTotals?, quota: QuotaStatus?, filtered: Boolean = false, modifier: Modifier = Modifier) {
    TiltPanel(modifier.testTag("ledger-summary")) {
        SubcomposeLayout(Modifier.fillMaxWidth()) { constraints ->
            val width = constraints.maxWidth
            val padding = 18.dp.roundToPx() // TiltPanel's vertical inset is part of the card ratio.
            val gap = 6.dp.roundToPx()
            val top = subcompose("totals") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("支出", Modifier.testTag("ledger-expense-label").padding(end = 10.dp), color = Color.White.copy(alpha = .78f), fontSize = 12.sp, lineHeight = 18.sp)
                        Text(totals?.let { "¥ ${Money.format(it.expense)}" } ?: "—", Modifier.weight(1f).testTag("ledger-expense"), color = Color.White, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Text(totals?.let { "收入：¥${Money.format(it.income)}" } ?: "正在读取…", Modifier.fillMaxWidth().testTag("ledger-income"), color = Color.White.copy(alpha = .82f), fontSize = 14.sp, lineHeight = 20.sp)
                    if (totals != null && (totals.refunds > 0 || totals.transfers > 0)) Text("退款 ¥${Money.format(totals.refunds)} · 转账 ¥${Money.format(totals.transfers)} · 单独列示", color = Color.White.copy(alpha = .72f), fontSize = 11.sp)
                    if (filtered) Text("汇总与下方筛选结果一致", color = Color.White.copy(alpha = .7f), fontSize = 11.sp)
                }
            }.single().measure(Constraints(maxWidth = width))
            val bottom = subcompose("quota") {
                Column(Modifier.testTag("ledger-quota-summary"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(quota?.quota?.let { (when (it.period) { "day" -> "每日配额"; "week" -> "每周配额"; else -> "每月配额" }) + " ¥${Money.format(it.limitCents)}" } ?: "消费配额", Modifier.fillMaxWidth(), color = Color.White, fontSize = 13.sp, lineHeight = 18.sp)
                    if (quota?.quota == null) Text(if (quota == null) "尚未开始" else "未设置", Modifier.fillMaxWidth(), color = Color.White.copy(alpha = .74f), fontSize = 12.sp, lineHeight = 18.sp)
                    else QuotaMeter(quota, compact = true)
                }
            }.single().measure(Constraints(maxWidth = width))
            val cardHeight = maxOf(180.dp.roundToPx(), ceil((top.height + padding + gap) * 1.5).toInt(), (bottom.height + padding + gap) * 3)
            val dividerY = (cardHeight * 2 / 3) - padding
            val divider = subcompose("divider") {
                HorizontalDivider(Modifier.testTag("ledger-summary-divider"), thickness = .5.dp, color = Color.White.copy(alpha = .18f))
            }.single().measure(Constraints.fixedWidth(width))
            layout(width, cardHeight - padding * 2) {
                top.placeRelative(0, 0)
                divider.placeRelative(0, dividerY)
                bottom.placeRelative(0, dividerY + gap)
            }
        }
    }
}
