package cn.afei.jiji.feature.ledger

import java.time.LocalDate
import java.time.YearMonth

enum class LedgerUnit(val label: String, val previous: String, val next: String) {
    DAY("今日", "上一天", "下一天"), MONTH("本月", "上个月", "下个月"), YEAR("本年", "上一年", "下一年")
}

data class LedgerPeriod(val unit: LedgerUnit = LedgerUnit.MONTH, val anchor: LocalDate) {
    val start: LocalDate get() = when (unit) { LedgerUnit.DAY -> anchor; LedgerUnit.MONTH -> anchor.withDayOfMonth(1); LedgerUnit.YEAR -> anchor.withDayOfYear(1) }
    val end: LocalDate get() = when (unit) { LedgerUnit.DAY -> anchor; LedgerUnit.MONTH -> YearMonth.from(anchor).atEndOfMonth(); LedgerUnit.YEAR -> anchor.withMonth(12).withDayOfMonth(31) }
    val title: String get() = when (unit) { LedgerUnit.DAY -> "${anchor.year}年${anchor.monthValue}月${anchor.dayOfMonth}日"; LedgerUnit.MONTH -> "${anchor.year}年${anchor.monthValue}月"; LedgerUnit.YEAR -> "${anchor.year}年" }
    fun shift(amount: Long): LedgerPeriod {
        val next = when (unit) { LedgerUnit.DAY -> start.plusDays(amount); LedgerUnit.MONTH -> start.plusMonths(amount); LedgerUnit.YEAR -> start.plusYears(amount) }
        require(next.year in 1..9999) { "已到支持的日期边界" }
        return copy(anchor = next)
    }
    fun expenseLabel(today: LocalDate): String = when (unit) {
        LedgerUnit.DAY -> if (anchor == today) "今日支出" else "当日支出"
        LedgerUnit.MONTH -> if (YearMonth.from(anchor) == YearMonth.from(today)) "本月支出" else "当月支出"
        LedgerUnit.YEAR -> if (anchor.year == today.year) "本年支出" else "当年支出"
    }
}
