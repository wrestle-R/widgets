package com.widgets.gallery

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class ChartDataTest {
    @Test fun weekHasSevenCalendarDaysAndEndsWithTheDisplayedCount() {
        val day = LocalDate.parse("2026-12-03")
        val saved = mapOf(day.minusDays(6) to 100, day.minusDays(2) to 0, day to 8)
        assertEquals(listOf(100, null, null, null, 0, null, 9), weeklyUnlocks(day, saved, 9))
    }

    @Test fun waterScaleIncludesTheGoalAndAmountsBeyondIt() {
        assertEquals(2000, chartPeak(listOf(null, 1250), 2000))
        assertEquals(2250, chartPeak(listOf(2250, 1250), 2000))
        assertEquals(1250, chartPeak(listOf(null, 1250), null))
    }

    @Test fun barsAreProportionalAndZeroIsNotAPositiveBar() {
        assertEquals(0f, chartFraction(0, 100))
        assertEquals(.02f, chartFraction(2, 100))
        assertEquals(1f, chartFraction(100, 100))
        assertNull(chartFraction(null, 100))
    }
    @Test fun dailyTotalsUseLocalCalendarDaysAndIgnoreDuplicateUnlockEvents() {
        val zone = java.time.ZoneId.of("Asia/Kolkata")
        fun event(time: String, locked: Boolean) = UnlockEvent(java.time.Instant.parse(time).toEpochMilli(), locked)
        val totals = dailyUnlockTotals(sequenceOf(
            event("2026-12-01T18:20:00Z", false),
            event("2026-12-01T18:21:00Z", false),
            event("2026-12-01T18:22:00Z", true),
            event("2026-12-01T18:23:00Z", false),
            event("2026-12-01T18:29:00Z", true),
            event("2026-12-01T18:31:00Z", false),
            event("2026-12-01T18:32:00Z", false),
        ), zone)
        assertEquals(mapOf(LocalDate.parse("2026-12-01") to 2, LocalDate.parse("2026-12-02") to 1), totals)
        assertFalse(totals.containsKey(LocalDate.parse("2026-11-30")))
    }

}
