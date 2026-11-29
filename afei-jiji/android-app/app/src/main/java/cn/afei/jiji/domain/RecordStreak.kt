package cn.afei.jiji.domain

import java.time.LocalDate

/** Days in a row with at least one saved change, counted back from today (or from yesterday while today is still empty). */
object RecordStreak {
    fun days(active: Set<LocalDate>, today: LocalDate): Int {
        var day = if (today in active) today else today.minusDays(1)
        var count = 0
        while (day in active) { count++; day = day.minusDays(1) }
        return count
    }
}
