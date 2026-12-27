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

    @Test fun dailyTotalsHandleEmptyAndOutOfOrderEventsWithStableDayOrder() {
        val zone = java.time.ZoneId.of("UTC")
        assertEquals(emptyMap<LocalDate, Int>(), dailyUnlockTotals(emptySequence(), zone))
        fun event(time: String, locked: Boolean) = UnlockEvent(java.time.Instant.parse(time).toEpochMilli(), locked)
        val totals = dailyUnlockTotals(sequenceOf(
            event("2026-12-02T01:00:00Z", false),
            event("2026-12-01T10:00:00Z", false),
            event("2026-12-01T10:05:00Z", true),
            event("2026-12-02T01:05:00Z", true),
            event("2026-12-01T10:06:00Z", false),
            event("2026-12-02T01:06:00Z", false),
            event("2026-12-03T00:00:00Z", true),
        ), zone)
        assertEquals(
            listOf(
                LocalDate.parse("2026-12-02") to 2,
                LocalDate.parse("2026-12-01") to 2,
                LocalDate.parse("2026-12-03") to 0,
            ),
            totals.entries.map { it.key to it.value },
        )
    }

    @Test fun dailyTotalsFollowLocalDatesWhenTheClocksChange() {
        fun checkDays(zone: String, vararg samples: Pair<String, String>) {
            val events = samples.asSequence().flatMap { (time, _) ->
                val millis = java.time.Instant.parse(time).toEpochMilli()
                sequenceOf(UnlockEvent(millis, true), UnlockEvent(millis, false))
            }
            val expected = samples.groupingBy { LocalDate.parse(it.second) }.eachCount()
            assertEquals(zone, expected, dailyUnlockTotals(events, java.time.ZoneId.of(zone)))
        }

        checkDays("America/New_York",
            "2026-03-08T05:00:00Z" to "2026-03-08",
            "2026-03-09T03:59:59Z" to "2026-03-08",
            "2026-03-09T04:00:00Z" to "2026-03-09",
            "2026-11-01T04:00:00Z" to "2026-11-01",
            "2026-11-02T04:59:59Z" to "2026-11-01",
            "2026-11-02T05:00:00Z" to "2026-11-02",
        )
        checkDays("Pacific/Apia",
            "2011-12-30T09:59:59Z" to "2011-12-29",
            "2011-12-30T10:00:00Z" to "2011-12-31",
        )
        // Newfoundland rolled back at 00:01, briefly returning to the previous date.
        checkDays("America/St_Johns",
            "2009-11-01T02:30:00Z" to "2009-11-01",
            "2009-11-01T02:31:00Z" to "2009-10-31",
            "2009-11-01T03:30:00Z" to "2009-11-01",
        )
    }
}
