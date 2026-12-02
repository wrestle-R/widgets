package com.widgets.gallery

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

internal data class SleepSchedule(
    val bedtime: LocalTime = LocalTime.of(23, 0),
    val wakeTime: LocalTime = LocalTime.of(7, 0),
) {
    fun bed(day: LocalDate, zone: ZoneId) =
        (if (bedtime >= wakeTime) day.minusDays(1) else day).atTime(bedtime).atZone(zone)
}

internal data class SleepEstimate(val bedtime: Long, val wakeTime: Long) {
    val duration: String get() = Duration.ofMillis(wakeTime - bedtime).toMinutes().let {
        "${it / 60}h ${it % 60}m"
    }
    val interval: String get() {
        val format = java.time.format.DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT)
            .withZone(ZoneId.systemDefault())
        return "${format.format(Instant.ofEpochMilli(bedtime))} – ${format.format(Instant.ofEpochMilli(wakeTime))}"
    }
}

internal enum class SleepSignal { ScreenOn, ScreenOff, Locked, Unlocked, Interaction, Restart }
internal data class SleepEvent(val time: Long, val signal: SleepSignal)

// Logit's overnight rest rule, using only the phone events needed for the estimate.
internal fun estimateSleep(
    events: Sequence<SleepEvent>, day: LocalDate, schedule: SleepSchedule, zone: ZoneId, now: Long,
): SleepEstimate? {
    val bed = schedule.bed(day, zone)
    val wake = day.atTime(schedule.wakeTime).atZone(zone)
    val bedWindow = bed.minusHours(4).toInstant().toEpochMilli()..bed.plusHours(4).toInstant().toEpochMilli()
    val wakeWindow = wake.minusHours(3).toInstant().toEpochMilli()..wake.plusHours(5).toInstant().toEpochMilli()
    val midpoint = (bed.toInstant().toEpochMilli() + wake.toInstant().toEpochMilli()) / 2
    val restWindow = Duration.ofHours(3).toMillis()..Duration.ofHours(16).toMillis()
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
            }
            SleepSignal.Interaction -> Unit
        }
        if (!screenOn || locked || signal !in sleepInteractions) continue
        val start = lastInteraction
        if (start != null && start in bedWindow && time in wakeWindow &&
            midpoint in start..time && time - start in restWindow && now - time >= settlingTime &&
            time - start > (best?.let { it.wakeTime - it.bedtime } ?: 0)
        ) best = SleepEstimate(start, time)
        lastInteraction = time
        used = true
    }
    return best
}

private val sleepInteractions = setOf(SleepSignal.Unlocked, SleepSignal.Interaction)
