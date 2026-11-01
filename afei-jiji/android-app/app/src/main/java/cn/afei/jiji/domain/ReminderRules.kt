package cn.afei.jiji.domain

import java.time.LocalTime

fun inQuietHours(now: LocalTime, start: LocalTime, end: LocalTime): Boolean = when {
    start == end -> false
    start < end -> now >= start && now < end
    else -> now >= start || now < end
}

fun reminderStillTimely(dueAt: Long, now: Long): Boolean = dueAt <= now && now - dueAt <= 30 * 60_000
