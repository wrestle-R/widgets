package com.widgets.gallery

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

internal val logRanges = listOf(7, 30, HISTORY_DAYS)

internal data class LogDay(val date: LocalDate, val value: Int?, val sleep: SleepEstimate? = null)

internal class ActivityLog(val days: List<LogDay>) {
    val latest: LogDay? get() = days.lastOrNull { it.value != null }

    fun recent(range: Int): List<LogDay> = days.takeLast(range).asReversed()

    fun dayOffset(date: LocalDate): Int = ChronoUnit.DAYS.between(date, days.last().date).toInt()

    fun rangeFor(date: LocalDate): Int = logRanges.firstOrNull { dayOffset(date) < it } ?: logRanges.last()
}

internal fun unlockLog(days: List<HistoryDay>, today: LocalDate, count: Int?) =
    ActivityLog(days.map { LogDay(it.date, if (it.date == today) count ?: it.unlocks else it.unlocks) })

internal fun sleepLog(days: List<HistoryDay>, live: SleepEstimate?, zone: ZoneId): ActivityLog {
    val wakeDate = live?.let { Instant.ofEpochMilli(it.wakeTime).atZone(zone).toLocalDate() }
    return ActivityLog(days.map { day ->
        val estimate = if (day.date == wakeDate) live else day.sleep
        LogDay(day.date, estimate?.minutes ?: day.sleepMinutes, estimate)
    })
}

internal fun reelsLog(days: List<HistoryDay>) = ActivityLog(days.map { LogDay(it.date, it.reels) })

internal class DashboardWeek(log: ActivityLog) {
    val days = log.days.takeLast(7)
    private val readings = days.mapNotNull { it.value }
    val count = readings.size
    val average = if (count > 0) Math.round(readings.average()).toInt() else null
    val peak = days.filter { it.value != null }.maxByOrNull { requireNotNull(it.value) }
}
