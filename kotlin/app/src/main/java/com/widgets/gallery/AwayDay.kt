package com.widgets.gallery

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal data class AwayPeriod(val start: Long, val end: Long)

internal data class AwayDay(val start: Long, val end: Long, val now: Long, val periods: List<AwayPeriod>, val scheduled: Boolean = false) {
    val minutes = (periods.sumOf { it.end - it.start } / 60_000).toInt()
    val duration get() = if (minutes in 1..59) "${minutes}m" else "${minutes / 60}h ${minutes % 60}m"
    val visibleDuration get() = duration.takeIf { minutes > 0 }
}

// Only count observed screen-off intervals within Sleep's waking window.
internal fun awayDay(
    date: LocalDate, zone: ZoneId, now: Long, sleep: SleepEstimate?, nextSleep: SleepEstimate?,
    events: Sequence<SleepEvent>, schedule: SleepSchedule = SleepSchedule(),
): AwayDay? {
    val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
    val end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val wake = sleep?.wakeTime ?: date.atTime(schedule.wakeTime).atZone(zone).toInstant().toEpochMilli()
    if (wake !in start until end || wake > now) return null
    val bed = nextSleep?.bedtime ?: schedule.bed(date.plusDays(1), zone).toInstant().toEpochMilli()
    val limit = minOf(end, bed)
    if (limit <= wake) return null
    val stop = minOf(now, limit)
    val periods = mutableListOf<AwayPeriod>()
    var off: Long? = null
    fun close(time: Long) {
        val from = off ?: return
        if (time - from >= 60_000L) periods.add(AwayPeriod(from, time))
        off = null
    }
    for ((time, signal) in events) {
        if (time < wake) continue
        if (time >= stop) break
        when (signal) {
            SleepSignal.ScreenOff -> if (off == null) off = time
            SleepSignal.ScreenOn, SleepSignal.Unlocked, SleepSignal.Restart -> close(time)
            else -> Unit
        }
    }
    close(stop)
    return AwayDay(wake, limit, stop, periods, scheduled = sleep == null)
}

internal fun SleepEstimate.wakeDay(zone: ZoneId) = Instant.ofEpochMilli(wakeTime).atZone(zone).toLocalDate()
