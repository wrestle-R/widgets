package com.widgets.gallery

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AwayDayTest {
    private val date = LocalDate.of(2026, 12, 15)
    private val zone = ZoneId.of("Asia/Kolkata")
    private val midnight = date.atStartOfDay(zone).toInstant().toEpochMilli()
    private fun time(hour: Int) = midnight + hour * 3_600_000L
    private val night = SleepEstimate(listOf(SleepPeriod(time(-1), time(3)), SleepPeriod(time(4), time(7))))
    private fun off(hour: Int) = SleepEvent(time(hour), SleepSignal.ScreenOff)
    private fun on(hour: Int) = SleepEvent(time(hour), SleepSignal.ScreenOn)

    @Test fun startsOnlyAfterFinalWakeAndIncludesOngoingScreenOffTime() {
        val day = awayDay(date, zone, time(14), night, null,
            sequenceOf(off(-1), on(3), off(3), on(4), off(5), on(7), off(9), off(10), on(11), off(13)))!!
        assertEquals(listOf(AwayPeriod(time(9), time(11)), AwayPeriod(time(13), time(14))), day.periods)
        assertEquals("3h 0m", day.duration)
        assertEquals(time(7), day.start)
    }

    @Test fun rejectsStaleOrFutureWakeTimes() {
        assertNull(awayDay(date.minusDays(1), zone, time(12), night, null, emptySequence()))
        assertNull(awayDay(date.plusDays(1), zone, time(36), night, null, emptySequence()))
        assertNull(awayDay(date, zone, time(6), night, null, emptySequence()))
    }

    @Test fun usesScheduleUntilTheNextActualBedtime() {
        val events = sequenceOf(off(20), on(31))
        assertEquals(180, awayDay(date, zone, time(32), night, null, events)!!.minutes)
        val next = SleepEstimate(time(22), time(31))
        assertEquals(120, awayDay(date, zone, time(32), night, next, events)!!.minutes)
    }

    @Test fun shutdownAndUnlockCloseIntervalsWithoutCountingPoweredOffTime() {
        val events = sequenceOf(off(8), SleepEvent(time(9), SleepSignal.Restart), on(12),
            off(13), SleepEvent(time(14), SleepSignal.Unlocked), off(17))
        assertEquals(120, awayDay(date, zone, time(15), night, null, events)!!.minutes)
    }

    @Test fun noOffSignalAfterWakingMeansZero() {
        assertEquals("0h 0m", awayDay(date, zone, time(12), night, null, sequenceOf(on(9)))!!.duration)
    }

    @Test fun keepsZeroForHistoryAndOnlyLabelsMeaningfulDurations() {
        fun interval(seconds: Int) = awayDay(date, zone, time(12), night, null,
            sequenceOf(off(9), SleepEvent(time(9) + seconds * 1000L, SleepSignal.ScreenOn)))!!
        assertEquals(0, interval(59).minutes)
        assertEquals(null, interval(59).visibleDuration)
        assertEquals("1m", interval(60).visibleDuration)
        assertEquals("42m", interval(42 * 60).visibleDuration)
    }

    @Test fun ignoresIndividualPeriodsUnderOneMinute() {
        val events = sequenceOf(off(8), SleepEvent(time(8) + 35_000, SleepSignal.ScreenOn),
            off(9), SleepEvent(time(9) + 35_000, SleepSignal.ScreenOn))
        assertEquals(0, awayDay(date, zone, time(12), night, null, events)!!.minutes)
    }

    @Test fun fallbackUsesLocalHoursAndKeepsExactlyOneMinute() {
        val dst = LocalDate.of(2026, 3, 8)
        val ny = ZoneId.of("America/New_York")
        fun local(hour: Int) = dst.atTime(hour, 0).atZone(ny).toInstant().toEpochMilli()
        val schedule = SleepSchedule(java.time.LocalTime.of(1, 0), java.time.LocalTime.of(6, 0))
        val day = awayDay(dst, ny, local(10), null, null, sequenceOf(
            SleepEvent(local(6), SleepSignal.ScreenOff),
            SleepEvent(local(6)+60000, SleepSignal.ScreenOn)), schedule)!!
        assertEquals(local(6), day.start)
        assertEquals(dst.plusDays(1).atStartOfDay(ny).toInstant().toEpochMilli(), day.end)
        assertEquals(1, day.minutes)
        assertNull(awayDay(dst, ny, local(5), null, null, emptySequence(), schedule))
    }
}
