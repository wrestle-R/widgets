package com.widgets.gallery

import android.content.Context
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal const val HISTORY_DAYS = 90

internal data class HistoryDay(
    val date: LocalDate,
    val sleepMinutes: Int?,
    val reels: Int?,
    val unlocks: Int?,
    val sleep: SleepEstimate? = null,
    val awayMinutes: Int? = null,
)

internal fun historyDates(end: LocalDate, days: Int): List<LocalDate> =
    List(days) { end.minusDays((days - 1 - it).toLong()) }

internal object DailyHistory {
    private fun prefs(context: Context) = context.getSharedPreferences("daily_history", Context.MODE_PRIVATE)

    fun unlockTotals(context: Context): Map<LocalDate, Int> = prefs(context).all.mapNotNull { (key, value) ->
        if (!key.startsWith("unlocks.") || value !is Int) null
        else runCatching { LocalDate.parse(key.removePrefix("unlocks.")) to value }.getOrNull()
    }.toMap()

    fun read(context: Context, today: LocalDate, days: Int): List<HistoryDay> {
        val saved = prefs(context).all
        val reels = FeedReadings.reelHistory(context, today)
        return historyDates(today, days).map { date ->
            val sleep = decodeSleepPeriods(saved["periods.$date"] as? String)
            HistoryDay(date, sleep?.minutes ?: saved["sleep.$date"] as? Int, reels[date], saved["unlocks.$date"] as? Int, sleep, saved["away.$date"] as? Int)
        }
    }

    fun savedSleep(context: Context, date: LocalDate) =
        decodeSleepPeriods(prefs(context).getString("periods.$date", null))

    data class Snapshot(val unlocks: Reading, val sleep: Reading, val away: Reading)

    // The refresh worker calls this even when there are no pinned widgets.
    fun capture(context: Context): Snapshot {
        val now = Instant.now()
        val zone = ZoneId.systemDefault()
        val today = now.atZone(zone).toLocalDate()
        val prefs = prefs(context)
        val lastBackfill = prefs.getLong("unlock_backfill", 0)
        val backfill = now.toEpochMilli() - lastBackfill !in 0 until 3_600_000L ||
            Instant.ofEpochMilli(lastBackfill).atZone(zone).toLocalDate() != today ||
            prefs.getString("unlock_zone", null) != zone.id
        val unlocks = Readings.read(context, today, now, zone, historyDays = if (backfill) 7 else 1)
        val sleep = SleepReadings.read(context)
        val edit = prefs.edit()
        if (backfill && unlocks.count != null) {
            edit.putLong("unlock_backfill", now.toEpochMilli())
            edit.putString("unlock_zone", zone.id)
        }
        unlocks.dailyUnlocks.forEach { (date, count) -> edit.putInt("unlocks.$date", count) }
        sleep.sleep?.let { estimate ->
            val wake = Instant.ofEpochMilli(estimate.wakeTime)
            val date = wake.atZone(zone).toLocalDate()
            val minutes = estimate.minutes
            edit.putInt("sleep.$date", minutes)
            edit.putString("periods.$date", encodeSleepPeriods(estimate))
        }
        fun sleepOn(date: LocalDate) = sleep.sleep?.takeIf { it.wakeDay(zone) == date } ?: savedSleep(context, date)
        val currentNight = sleepOn(today)
        val away = AwayReadings.read(context, today, zone, now, currentNight)
        away.away?.let { edit.putInt("away.$today", it.minutes) }
        // Once Sleep confirms bedtime, remove last night's screen-off time from yesterday.
        val yesterday = today.minusDays(1)
        if (backfill || currentNight != savedSleep(context, today)) {
            AwayReadings.read(context, yesterday, zone, now, sleepOn(yesterday), currentNight).away?.let {
                edit.putInt("away.$yesterday", it.minutes)
            }
        }
        trimHistoryKeys(prefs.all.keys, today, "away.", "sleep.", "periods.", "unlocks.").forEach(edit::remove)
        edit.apply()
        return Snapshot(unlocks, sleep, away)
    }
}

internal fun trimHistoryKeys(keys: Set<String>, today: LocalDate, vararg prefixes: String): List<String> {
    val oldest = today.minusDays(HISTORY_DAYS.toLong() - 1).toString()
    return keys.filter { key ->
        prefixes.any { prefix -> key.startsWith(prefix) && key.removePrefix(prefix) < oldest }
    }
}

// Only reuse actual saved intervals from the latest two wake dates; never invent times from a total.
internal fun recentSavedSleep(days: List<HistoryDay>, today: LocalDate): HistoryDay? =
    days.lastOrNull { it.date in today.minusDays(1)..today && it.sleep != null }
