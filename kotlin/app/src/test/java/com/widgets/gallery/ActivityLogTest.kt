package com.widgets.gallery

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ActivityLogTest {
    private val today = LocalDate.of(2026, 12, 11)
    private val yesterday = today.minusDays(1)
    private val utc = ZoneId.of("UTC")

    @Test fun dashboardSummarizesOnlyRecordedDaysInTheLastWeek() {
        val days = historyDates(today, 8).map { LogDay(it, null) }
        assertNull(DashboardWeek(ActivityLog(days)).average)
        val week = DashboardWeek(ActivityLog(days.mapIndexed { index, day ->
            day.copy(value = mapOf(0 to 80, 4 to 31, 7 to 0)[index])
        }))
        assertEquals(2, week.count)
        assertEquals(16, week.average)
        assertEquals(today.minusDays(3), week.peak?.date)
    }

    @Test fun showsNewestDatesFirstIncludingGaps() {
        val days = historyDates(today, 90).map { day(it) }
        val log = unlockLog(days, today, 0)
        val week = log.recent(7)

        assertEquals(7, week.size)
        assertEquals(today, week.first().date)
        assertEquals(today.minusDays(6), week.last().date)
        assertEquals(listOf(0, null, null, null, null, null, null), week.map { it.value })
    }

    @Test fun allRangesIncludeTheirOldestDayAndKeepTheSameNewestDay() {
        val log = unlockLog(historyDates(today, 90).map { day(it) }, today, 9)

        assertEquals(today.minusDays(29), log.recent(30).last().date)
        assertEquals(today.minusDays(89), log.recent(90).last().date)
        assertEquals(listOf(today, today, today), logRanges.map { log.recent(it).first().date })
    }

    @Test fun selectsTheSmallestRangeThatContainsAnOlderReading() {
        val log = unlockLog(historyDates(today, 90).map { day(it) }, today, null)

        assertEquals(7, log.rangeFor(today.minusDays(6)))
        assertEquals(30, log.rangeFor(today.minusDays(7)))
        assertEquals(30, log.rangeFor(today.minusDays(29)))
        assertEquals(90, log.rangeFor(today.minusDays(30)))
        assertEquals(89, log.dayOffset(today.minusDays(89)))
    }

    @Test fun todaysLiveZeroOverridesTodaysSavedCountOnly() {
        val log = unlockLog(listOf(day(yesterday, unlocks = 12), day(today, unlocks = 8)), today, 0)

        assertEquals(listOf(0, 12), log.recent(7).map { it.value })
        assertEquals(0, log.latest?.value)
    }

    @Test fun retainedCountStaysVisibleWhileUsageAccessIsOff() {
        val older = today.minusDays(13)
        val log = unlockLog(historyDates(today, 90).map { day(it, unlocks = if (it == older) 5 else null) }, today, null)

        assertEquals(LogDay(older, 5), log.latest)
        assertEquals(LogDay(older, 5), log.recent(log.rangeFor(older)).first { it.value != null })
    }

    @Test fun emptyLogIsDifferentFromAZeroReading() {
        assertNull(unlockLog(listOf(day(today)), today, null).latest)
        assertEquals(LogDay(today, 0), reelsLog(listOf(day(today, reels = 0))).latest)
    }

    @Test fun sleepUsesTheLocalWakeDateRatherThanUtcOrToday() {
        val awake = java.time.Instant.parse("2026-12-10T20:00:00Z").toEpochMilli()
        val estimate = SleepEstimate(awake - 8 * 3_600_000L, awake)
        val log = sleepLog(listOf(day(yesterday), day(today)), estimate, ZoneId.of("Asia/Kolkata"))

        assertEquals(LogDay(today, 480, estimate), log.latest)
        assertNull(log.recent(7)[1].value)
    }

    @Test fun interruptedSleepCarriesItsPeriodsAndExcludesAwakeTime() {
        val wake = today.atTime(7, 0).atZone(utc).toInstant().toEpochMilli()
        val hour = 3_600_000L
        val estimate = SleepEstimate(listOf(SleepPeriod(wake - 8 * hour, wake - 5 * hour), SleepPeriod(wake - 4 * hour, wake)))
        val log = sleepLog(listOf(day(today, sleepMinutes = 480)), estimate, utc)

        assertEquals(420, log.latest?.value)
        assertEquals(60, log.latest?.sleep?.awakeMinutes)
        assertEquals(2, log.latest?.sleep?.periods?.size)
    }

    @Test fun olderSleepTotalsRemainVisibleWithoutInventedPeriods() {
        val log = sleepLog(listOf(day(yesterday, sleepMinutes = 425), day(today)), null, utc)

        assertEquals(LogDay(yesterday, 425), log.latest)
        assertNull(log.latest?.sleep)
    }

    @Test fun reelsLogUsesOnlyReelsTotals() {
        val log = reelsLog(listOf(day(yesterday, reels = 3, unlocks = 80), day(today, unlocks = 25)))

        assertEquals(listOf(null, 3), log.recent(7).map { it.value })
        assertEquals(LogDay(yesterday, 3), log.latest)
    }

    @Test fun countChartUsesWholeNumbersAndNeverDuplicatesTheBaseline() {
        assertEquals(listOf(0, 1), chartTicks(1))
        assertEquals(listOf(0, 21, 43), chartTicks(43))
    }

    private fun day(date: LocalDate, sleepMinutes: Int? = null, reels: Int? = null, unlocks: Int? = null) =
        HistoryDay(date, sleepMinutes, reels, unlocks)
}
