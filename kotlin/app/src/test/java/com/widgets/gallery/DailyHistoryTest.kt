package com.widgets.gallery

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class DailyHistoryTest {
    private val today = LocalDate.of(2026, 12, 2)

    @Test
    fun showsExactlyNinetyCalendarDaysIncludingToday() {
        val dates = historyDates(today, HISTORY_DAYS)
        assertEquals(90, dates.size)
        assertEquals(LocalDate.of(2026, 9, 4), dates.first())
        assertEquals(today, dates.last())
    }

    @Test
    fun keepsAnExistingReelTotalAfterMidnightBeforeAnotherFeedEvent() {
        val legacy = mapOf("day" to "2026-12-01", "Reels" to 13, "X" to 5)
        assertEquals(mapOf(today.minusDays(1) to 13, today to 0), recordedReels(legacy, today, tracking = true))
        assertEquals(mapOf(today.minusDays(1) to 13), recordedReels(legacy, today, tracking = false))
    }

    @Test
    fun reelsReadAcrossRolloverNeverUseOtherFeedCounts() {
        val saved = mapOf("day" to today.toString(), "X" to 8, "reels.2026-12-01" to 13, "reels.2026-09-03" to 99)
        assertEquals(mapOf(today.minusDays(1) to 13, today to 0), recordedReels(saved, today, tracking = true))
        assertEquals(mapOf(today.minusDays(1) to 13), recordedReels(saved, today, tracking = false))
    }

    @Test
    fun expiresOnlyMetricKeysOutsideTheNinetyDayWindow() {
        val keys = setOf("sleep.2026-09-03", "sleep.2026-09-04", "unlocks.2026-09-03",
            "finalized", "reels.2026-09-03", "unlocks.2026-12-02")
        assertEquals(setOf("sleep.2026-09-03", "unlocks.2026-09-03"),
            trimHistoryKeys(keys, today, "sleep.", "unlocks.").toSet())
    }
    @Test fun onlyReusesRecentSleepWithGenuineSavedPeriods() {
        val estimate = SleepEstimate(1_000, 2_000)
        val rows = listOf(
            HistoryDay(today.minusDays(2), 480, null, null, estimate),
            HistoryDay(today.minusDays(1), 455, null, null, estimate),
            HistoryDay(today, 500, null, null),
        )
        assertEquals(today.minusDays(1), recentSavedSleep(rows, today)?.date)
        assertEquals(estimate, recentSavedSleep(rows, today)?.sleep)
        org.junit.Assert.assertNull(recentSavedSleep(rows.take(1), today))
        org.junit.Assert.assertNull(recentSavedSleep(rows.takeLast(1), today))
    }
}
