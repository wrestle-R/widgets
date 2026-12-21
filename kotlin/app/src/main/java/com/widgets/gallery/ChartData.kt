package com.widgets.gallery

import java.time.LocalDate

// Old days without a recorded total are unknown, never an invented zero.
internal fun weeklyUnlocks(day: LocalDate, recorded: Map<LocalDate, Int>, current: Int): List<Int?> =
    (6 downTo 0).map { offset -> if (offset == 0) current else recorded[day.minusDays(offset.toLong())] }

internal fun chartPeak(values: List<Int?>, goal: Int?) =
    maxOf(1, goal ?: 0, values.filterNotNull().maxOrNull() ?: 0)

internal fun chartFraction(value: Int?, peak: Int): Float? =
    value?.coerceAtLeast(0)?.toFloat()?.div(peak.coerceAtLeast(1))

internal fun chartTicks(peak: Int): List<Int> =
    if (peak <= 1) listOf(0, 1) else listOf(0, peak / 2, peak)

internal data class UnlockEvent(val time: Long, val locked: Boolean)

internal fun dailyUnlockTotals(events: Sequence<UnlockEvent>, zone: java.time.ZoneId): Map<LocalDate, Int> {
    val totals = mutableMapOf<LocalDate, Int>()
    val transitions = mutableMapOf<LocalDate, UnlockTransitions>()
    for (event in events) {
        val day = java.time.Instant.ofEpochMilli(event.time).atZone(zone).toLocalDate()
        val keyguard = transitions.getOrPut(day) { UnlockTransitions() }
        totals.putIfAbsent(day, 0)
        if (event.locked) keyguard.locked()
        else if (keyguard.unlocked()) totals[day] = totals.getValue(day) + 1
    }
    return totals
}
