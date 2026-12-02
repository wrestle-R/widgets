package com.widgets.gallery

import android.annotation.SuppressLint
import android.app.usage.UsageEvents.Event
import android.content.Context
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

internal object SleepReadings {
    private fun prefs(context: Context) = context.getSharedPreferences("sleep_schedule", Context.MODE_PRIVATE)

    fun schedule(context: Context): SleepSchedule {
        val settings = prefs(context)
        return SleepSchedule(
            LocalTime.ofSecondOfDay(settings.getLong("bedtime", 23 * 3600L)),
            LocalTime.ofSecondOfDay(settings.getLong("wakeTime", 7 * 3600L)),
        )
    }

    fun save(context: Context, schedule: SleepSchedule) {
        prefs(context).edit()
            .putLong("bedtime", schedule.bedtime.toSecondOfDay().toLong())
            .putLong("wakeTime", schedule.wakeTime.toSecondOfDay().toLong())
            .apply()
        UnlockRefresh.enqueue(context, WidgetKind.Sleep.ids(context))
    }

    // API 28 publishes ACTIVITY_RESUMED under the older MOVE_TO_FOREGROUND name.
    // Shutdown and startup entries are used when the OS supplies them.
    @SuppressLint("InlinedApi")
    private val signals = mapOf(
        Event.SCREEN_INTERACTIVE to SleepSignal.ScreenOn,
        Event.SCREEN_NON_INTERACTIVE to SleepSignal.ScreenOff,
        Event.KEYGUARD_SHOWN to SleepSignal.Locked,
        Event.KEYGUARD_HIDDEN to SleepSignal.Unlocked,
        Event.ACTIVITY_RESUMED to SleepSignal.Interaction,
        Event.USER_INTERACTION to SleepSignal.Interaction,
        Event.DEVICE_SHUTDOWN to SleepSignal.Restart,
        Event.DEVICE_STARTUP to SleepSignal.Restart,
    )

    fun read(context: Context): Reading {
        if (!Readings.hasUsageAccess(context)) return sleepReading("Enable Usage Access")
        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        val schedule = schedule(context)
        val today = now.atZone(zone).toLocalDate()
        val earliestWake = today.atTime(schedule.wakeTime).atZone(zone).minusHours(3).toInstant().toEpochMilli()
        val day = if (now.toEpochMilli() < earliestWake) today.minusDays(1) else today
        val start = schedule.bed(day, zone).minusHours(6).toInstant().toEpochMilli()
        val latestWake = day.atTime(schedule.wakeTime).atZone(zone).plusHours(5).toInstant().toEpochMilli()
        val events = usageEvents(context, start, minOf(now.toEpochMilli(), latestWake + 1), signals.keys.toIntArray())
            ?: return sleepReading("Sleep unavailable")
        val samples = sequence {
            val event = Event()
            while (events.getNextEvent(event)) {
                val signal = signals[event.eventType] ?: continue
                yield(SleepEvent(event.timeStamp, signal))
            }
        }
        val estimate = estimateSleep(samples, day, schedule, zone, now.toEpochMilli())
        return if (estimate == null) sleepReading("No estimate yet") else sleepReading("Last night · estimated", estimate)
    }

    private fun sleepReading(label: String, estimate: SleepEstimate? = null) =
        Reading(null, emptyList(), label, sleep = estimate, isSleep = true)
}
