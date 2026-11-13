package cn.afei.jiji.domain

import cn.afei.jiji.data.local.LedgerType
import java.math.BigDecimal

/** A calibration includes the existing ledger once; later ledger deltas remain live. */
object BalanceRules {
    const val MAX_CALIBRATION = 999_999_999_999L
    fun parse(value: String): Long {
        require(Regex("-?[0-9]+(?:\\.[0-9]{1,2})?").matches(value.trim())) { "余额请填写数字，最多两位小数" }
        return BigDecimal(value.trim()).movePointRight(2).longValueExact().also {
            require(it in -MAX_CALIBRATION..MAX_CALIBRATION) { "余额超出可保存范围" }
        }
    }
    fun effect(type: LedgerType, cents: Long): Long = when (type) {
        LedgerType.EXPENSE -> -cents
        LedgerType.INCOME, LedgerType.REFUND -> cents
        LedgerType.TRANSFER -> 0
    }
    fun current(calibrated: Long, baseline: Long, net: Long): Long = Math.addExact(calibrated, Math.subtractExact(net, baseline))
    fun flyingNotes(cents: Long): Int = when {
        cents > 10_000 -> 6
        cents == 10_000L -> 4
        cents >= 5_000 -> 3
        cents > 1_000 -> 2
        else -> 1
    }
}

/** Decorative feedback emitted once, only after a newly created ledger record commits. */
data class LedgerMoneyEvent(val id: String, val epoch: String, val type: LedgerType, val cents: Long)
