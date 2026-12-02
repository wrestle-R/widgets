package com.widgets.gallery

import android.content.Context
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal const val HISTORY_DAYS = 90

internal data class HistoryDay(
    val date: LocalDate,
    val sleepMinutes: Int?,
    val reels: Int?,
    val unlocks: Int?,
)

internal fun historyDates(end: LocalDate, days: Int): List<LocalDate> =
    List(days) { end.minusDays((days - 1 - it).toLong()) }

internal object DailyHistory {
    private fun prefs(context: Context) = context.getSharedPreferences("daily_history", Context.MODE_PRIVATE)

    fun read(context: Context, today: LocalDate, days: Int): List<HistoryDay> {
        val saved = prefs(context).all
        val reels = FeedReadings.reelHistory(context, today)
        return historyDates(today, days).map { date ->
            HistoryDay(date, saved["sleep.$date"] as? Int, reels[date], saved["unlocks.$date"] as? Int)
        }
    }

    // The refresh worker calls this even when there are no pinned widgets.
    fun capture(context: Context): Pair<Reading, Reading> {
        val now = Instant.now()
        val zone = ZoneId.systemDefault()
        val today = now.atZone(zone).toLocalDate()
        val unlocks = Readings.read(context, today, now, zone)
        val sleep = SleepReadings.read(context)
        val prefs = prefs(context)
        val edit = prefs.edit()
        val yesterday = today.minusDays(1)
        val yesterdayKey = "unlocks.$yesterday"
        if (unlocks.count != null) {
            edit.putInt("unlocks.$today", unlocks.count)
            // Finish a recorded day with the system's last events before midnight.
            if (prefs.contains(yesterdayKey) && prefs.getString("finalized", null) != yesterday.toString()) {
                Readings.read(context, yesterday, now, zone).count?.let { count ->
                    edit.putInt(yesterdayKey, maxOf(count, prefs.getInt(yesterdayKey, 0)))
                    edit.putString("finalized", yesterday.toString())
                }
            }
        }
        sleep.sleep?.let { estimate ->
            val wake = Instant.ofEpochMilli(estimate.wakeTime)
            val date = wake.atZone(zone).toLocalDate()
            val minutes = Duration.between(Instant.ofEpochMilli(estimate.bedtime), wake).toMinutes().toInt()
            edit.putInt("sleep.$date", minutes)
        }
        trimHistoryKeys(prefs.all.keys, today, "sleep.", "unlocks.").forEach(edit::remove)
        edit.apply()
        return unlocks to sleep
    }
}

internal fun trimHistoryKeys(keys: Set<String>, today: LocalDate, vararg prefixes: String): List<String> {
    val oldest = today.minusDays(HISTORY_DAYS.toLong() - 1).toString()
    return keys.filter { key ->
        prefixes.any { prefix -> key.startsWith(prefix) && key.removePrefix(prefix) < oldest }
    }
}
