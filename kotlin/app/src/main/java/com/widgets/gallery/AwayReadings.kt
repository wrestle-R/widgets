package com.widgets.gallery

import android.annotation.SuppressLint
import android.app.usage.UsageEvents.Event
import android.content.Context
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal object AwayReadings {
    @SuppressLint("InlinedApi")
    private val signals = mapOf(
        Event.SCREEN_NON_INTERACTIVE to SleepSignal.ScreenOff,
        Event.SCREEN_INTERACTIVE to SleepSignal.ScreenOn,
        Event.KEYGUARD_HIDDEN to SleepSignal.Unlocked,
        Event.DEVICE_SHUTDOWN to SleepSignal.Restart,
        Event.DEVICE_STARTUP to SleepSignal.Restart,
    )

    fun read(context: Context): Reading {
        if (!Readings.hasUsageAccess(context)) return unavailable("Enable Usage Access")
        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        val today = now.atZone(zone).toLocalDate()
        val sleep = SleepReadings.read(context).sleep?.takeIf { it.wakeDay(zone) == today }
            ?: DailyHistory.savedSleep(context, today)
        return read(context, today, zone, now, sleep)
    }

    fun read(context: Context, date: LocalDate, zone: ZoneId, now: Instant,
             sleep: SleepEstimate?, nextSleep: SleepEstimate? = null): Reading {
        if (sleep == null) return unavailable("Waiting for Sleep")
        val end = minOf(date.plusDays(1).atStartOfDay(zone).toInstant(), now).toEpochMilli()
        val events = usageEvents(context, sleep.wakeTime, end, signals.keys.toIntArray())
            ?: return unavailable("Away unavailable")
        val samples = sequence {
            val event = Event()
            while (events.getNextEvent(event)) {
                val signal = signals[event.eventType] ?: continue
                yield(SleepEvent(event.timeStamp, signal))
            }
        }
        val day = awayDay(date, zone, now.toEpochMilli(), sleep, nextSleep, samples)
            ?: return unavailable("Waiting for Sleep")
        return Reading(null, emptyList(), "Screen off since waking", away = day, isAway = true)
    }

    fun unavailable(label: String) = Reading(null, emptyList(), label, isAway = true)
}
