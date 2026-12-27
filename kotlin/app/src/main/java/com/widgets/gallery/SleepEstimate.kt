package com.widgets.gallery

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

private class ShortTimeFormatter(
    val locale: Locale,
    val zone: ZoneId,
    val formatter: DateTimeFormatter,
)

@Volatile private var cachedShortTimeFormatter: ShortTimeFormatter? = null

private fun shortTimeFormatter(): DateTimeFormatter {
    val locale = Locale.getDefault(Locale.Category.FORMAT)
    val zone = ZoneId.systemDefault()
    val cached = cachedShortTimeFormatter
    if (cached != null && cached.locale == locale && cached.zone == zone) {
        return cached.formatter
    }
    return DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
        .withLocale(locale)
        .withZone(zone)
        .also { cachedShortTimeFormatter = ShortTimeFormatter(locale, zone, it) }
}

internal data class SleepSchedule(
    val bedtime: LocalTime = LocalTime.of(23, 0),
    val wakeTime: LocalTime = LocalTime.of(7, 0),
) {
    fun bed(day: LocalDate, zone: ZoneId) =
        (if (bedtime >= wakeTime) day.minusDays(1) else day).atTime(bedtime).atZone(zone)
}

internal data class SleepPeriod(val bedtime: Long, val wakeTime: Long) {
    val durationMillis: Long get() = wakeTime - bedtime
    val duration: String get() = sleepDuration(durationMillis)
    val interval: String get() {
        val format = shortTimeFormatter()
        return "${format.format(Instant.ofEpochMilli(bedtime))} – ${format.format(Instant.ofEpochMilli(wakeTime))}"
    }
}

internal data class SleepEstimate(val periods: List<SleepPeriod>) {
    constructor(bedtime: Long, wakeTime: Long) : this(listOf(SleepPeriod(bedtime, wakeTime)))
    val bedtime: Long get() = periods.first().bedtime
    val wakeTime: Long get() = periods.last().wakeTime
    val durationMillis: Long get() = periods.sumOf { it.durationMillis }
    val minutes: Int get() = Duration.ofMillis(durationMillis).toMinutes().toInt()
    val awakeMinutes: Int get() = Duration.ofMillis(wakeTime - bedtime - durationMillis).toMinutes().toInt()
    val duration: String get() = sleepDuration(durationMillis)
    val interval: String get() = periods.joinToString(" · ") { it.interval }
}

private fun sleepDuration(millis: Long): String = Duration.ofMillis(millis).toMinutes().let {
    "${it / 60}h ${it % 60}m"
}

internal fun encodeSleepPeriods(estimate: SleepEstimate): String =
    estimate.periods.joinToString(",") { "${it.bedtime}:${it.wakeTime}" }

internal fun decodeSleepPeriods(saved: String?): SleepEstimate? {
    if (saved == null) return null
    return runCatching {
        val periods = saved.split(",").map { part ->
            val times = part.split(":")
            require(times.size == 2)
            SleepPeriod(times[0].toLong(), times[1].toLong()).also { require(it.wakeTime > it.bedtime) }
        }
        require(periods.zipWithNext().all { (first, second) -> first.wakeTime <= second.bedtime })
        SleepEstimate(periods)
    }.getOrNull()
}

internal enum class SleepSignal { ScreenOn, ScreenOff, Locked, Unlocked, Interaction, Restart }
internal data class SleepEvent(val time: Long, val signal: SleepSignal)

// Group overnight inactivity into separate sleep periods around brief phone use.
internal fun estimateSleep(
    events: Sequence<SleepEvent>, day: LocalDate, schedule: SleepSchedule, zone: ZoneId, now: Long,
): SleepEstimate? {
    val bed = schedule.bed(day, zone)
    val wake = day.atTime(schedule.wakeTime).atZone(zone)
    val bedWindow = bed.minusHours(4).toInstant().toEpochMilli()..bed.plusHours(4).toInstant().toEpochMilli()
    val wakeWindow = wake.minusHours(3).toInstant().toEpochMilli()..wake.plusHours(5).toInstant().toEpochMilli()
    val midpoint = (bed.toInstant().toEpochMilli() + wake.toInstant().toEpochMilli()) / 2
    val restWindow = Duration.ofHours(3).toMillis()..Duration.ofHours(16).toMillis()
    val minimumPeriod = Duration.ofMinutes(30).toMillis()
    val maximumAwakeGap = Duration.ofMinutes(90).toMillis()
    val periods = mutableListOf<SleepPeriod>()
    val settlingTime = Duration.ofMinutes(5).toMillis()
    var screenOn = false
    var locked = false
    var used = false
    var lastInteraction: Long? = null
    var best: SleepEstimate? = null
    for ((time, signal) in events) {
        when (signal) {
            SleepSignal.ScreenOn -> screenOn = true
            SleepSignal.ScreenOff -> {
                if (used) lastInteraction = time
                screenOn = false
                used = false
            }
            SleepSignal.Locked -> {
                if (screenOn && used) lastInteraction = time
                locked = true
                used = false
            }
            SleepSignal.Unlocked -> {
                locked = false
                screenOn = true
            }
            SleepSignal.Restart -> {
                screenOn = false
                locked = true
                used = false
                lastInteraction = null
                periods.clear()
            }
            SleepSignal.Interaction -> Unit
        }
        if (!screenOn || locked || signal !in sleepInteractions) continue
        val start = lastInteraction
        if (start != null && time - start >= minimumPeriod) {
            if (periods.lastOrNull()?.let { start - it.wakeTime > maximumAwakeGap } == true) periods.clear()
            if (time - start <= restWindow.last) {
                periods.add(SleepPeriod(start, time))
                while (periods.firstOrNull()?.bedtime?.let { it < bedWindow.first } == true) periods.removeAt(0)
                if (periods.isEmpty()) {
                    lastInteraction = time
                    used = true
                    continue
                }
                val estimate = SleepEstimate(periods.toList())
                if (estimate.bedtime in bedWindow && time in wakeWindow &&
                    midpoint in estimate.bedtime..time && estimate.durationMillis in restWindow &&
                    time - estimate.bedtime <= restWindow.last && now - time >= settlingTime &&
                    estimate.durationMillis > (best?.durationMillis ?: 0)
                ) best = estimate
            } else periods.clear()
        }
        lastInteraction = time
        used = true
    }
    return best
}

private val sleepInteractions = setOf(SleepSignal.Unlocked, SleepSignal.Interaction)
