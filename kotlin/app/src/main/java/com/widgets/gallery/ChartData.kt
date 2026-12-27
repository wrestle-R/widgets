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

private class DailyUnlockState {
    val transitions = UnlockTransitions()
    var count = 0
}

internal fun dailyUnlockTotals(events: Sequence<UnlockEvent>, zone: java.time.ZoneId): Map<LocalDate, Int> {
    val states = mutableMapOf<LocalDate, DailyUnlockState>()
    var cachedFrom = 0L
    var cachedUntil = 0L
    var current: DailyUnlockState? = null
    for (event in events) {
        val second = Math.floorDiv(event.time, 1000L)
        val cached = current
        val state = if (cached != null && second >= cachedFrom && second < cachedUntil) {
            cached
        } else {
            val instant = java.time.Instant.ofEpochSecond(second)
            val local = instant.atZone(zone)
            val day = local.toLocalDate()
            // Either midnight or an offset change can move us to another local date.
            cachedFrom = second
            cachedUntil = minOf(
                day.plusDays(1).atStartOfDay().toEpochSecond(local.offset),
                zone.rules.nextTransition(instant)?.toEpochSecond() ?: Long.MAX_VALUE,
            )
            states.getOrPut(day) { DailyUnlockState() }.also { current = it }
        }
        if (event.locked) state.transitions.locked()
        else if (state.transitions.unlocked()) state.count++
    }
    return states.mapValues { it.value.count }
}
