package com.widgets.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.TimeZone

class SleepEstimateTest {
    private val day = LocalDate.parse("2026-11-25")
    private val zone = ZoneId.of("UTC")
    private val schedule = SleepSchedule()
    private val usePhone = event("2026-11-24T22:45:00Z", SleepSignal.Unlocked)
    private val screenOff = event("2026-11-24T23:15:00Z", SleepSignal.ScreenOff)
    private val wake = event("2026-11-25T07:00:00Z", SleepSignal.Unlocked)

    @Test fun measuresRestFromScreenOffToFirstMorningUse() {
        val result = estimate(sequenceOf(usePhone, screenOff, wake))
        assertEquals(SleepEstimate(screenOff.time, wake.time), result)
        assertEquals("7h 45m", result?.duration)
    }

    @Test fun waitsForWakeEvidenceToSettle() {
        assertNull(estimate(sequenceOf(usePhone, screenOff)))
        assertNull(estimate(sequenceOf(usePhone, screenOff, wake), "2026-11-25T07:04:59Z"))
    }

    @Test fun restartInvalidatesTheGap() {
        val restart = event("2026-11-25T03:00:00Z", SleepSignal.Restart)
        assertNull(estimate(sequenceOf(usePhone, screenOff, restart, wake)))
    }

    @Test fun userScheduleCanMoveRestPastMidnight() {
        val lateUse = event("2026-11-25T03:00:00Z", SleepSignal.Unlocked)
        val lateOff = event("2026-11-25T03:30:00Z", SleepSignal.ScreenOff)
        val lateWake = event("2026-11-25T11:30:00Z", SleepSignal.Unlocked)
        val now = Instant.parse("2026-11-25T12:00:00Z").toEpochMilli()
        val lateSchedule = SleepSchedule(LocalTime.of(3, 30), LocalTime.of(11, 30))
        val events = sequenceOf(lateUse, lateOff, lateWake)
        assertNull(estimateSleep(events, day, schedule, zone, now))
        assertEquals(SleepEstimate(lateOff.time, lateWake.time), estimateSleep(events, day, lateSchedule, zone, now))
    }

    @Test fun briefNighttimePhoneUseKeepsBothSleepPeriods() {
        val nightWake = event("2026-11-25T04:30:00Z", SleepSignal.Unlocked)
        val backToSleep = event("2026-11-25T04:40:00Z", SleepSignal.ScreenOff)
        val result = estimate(sequenceOf(usePhone, screenOff, nightWake, backToSleep, wake))
        assertEquals("7h 35m", result?.duration)
    }

    @Test fun wakeBeforeTheMorningWindowDoesNotDiscardTheFirstPeriod() {
        val nightWake = event("2026-11-25T02:00:00Z", SleepSignal.Unlocked)
        val backToSleep = event("2026-11-25T02:10:00Z", SleepSignal.ScreenOff)
        assertEquals("7h 35m", estimate(sequenceOf(usePhone, screenOff, nightWake, backToSleep, wake))?.duration)
    }

    @Test fun periodsExcludeAwakeTimeAndSurviveHistoryStorage() {
        val nightWake = event("2026-11-25T04:30:00Z", SleepSignal.Unlocked)
        val backToSleep = event("2026-11-25T04:40:00Z", SleepSignal.ScreenOff)
        val result = estimate(sequenceOf(usePhone, screenOff, nightWake, backToSleep, wake))!!
        assertEquals(listOf(SleepPeriod(screenOff.time, nightWake.time), SleepPeriod(backToSleep.time, wake.time)), result.periods)
        assertEquals(455, result.minutes)
        assertEquals(10, result.awakeMinutes)
        assertEquals(result, decodeSleepPeriods(encodeSleepPeriods(result)))
    }

    @Test fun aShortSecondPeriodStillCountsAsSleep() {
        val nightWake = event("2026-11-25T06:00:00Z", SleepSignal.Unlocked)
        val backToSleep = event("2026-11-25T06:15:00Z", SleepSignal.ScreenOff)
        val result = estimate(sequenceOf(usePhone, screenOff, nightWake, backToSleep, wake))!!
        assertEquals(2, result.periods.size)
        assertEquals("7h 30m", result.duration)
    }

    @Test fun repeatedBriefWakeUpsKeepEverySleepPeriod() {
        val events = sequenceOf(usePhone, screenOff,
            event("2026-11-25T02:00:00Z", SleepSignal.Unlocked),
            event("2026-11-25T02:10:00Z", SleepSignal.ScreenOff),
            event("2026-11-25T04:30:00Z", SleepSignal.Unlocked),
            event("2026-11-25T04:35:00Z", SleepSignal.ScreenOff), wake)
        val result = estimate(events)!!
        assertEquals(3, result.periods.size)
        assertEquals("7h 30m", result.duration)
    }

    @Test fun longAwakeGapDoesNotCombineSeparateNightsOrNaps() {
        val events = sequenceOf(usePhone, screenOff,
            event("2026-11-25T03:00:00Z", SleepSignal.Unlocked),
            event("2026-11-25T05:00:00Z", SleepSignal.ScreenOff), wake)
        assertNull(estimate(events))
    }

    @Test fun restartDoesNotJoinSleepAcrossMissingPhoneHistory() {
        val events = sequenceOf(usePhone, screenOff,
            event("2026-11-25T02:00:00Z", SleepSignal.Unlocked),
            event("2026-11-25T02:10:00Z", SleepSignal.ScreenOff),
            event("2026-11-25T03:00:00Z", SleepSignal.Restart), wake)
        assertNull(estimate(events))
    }

    @Test fun corruptOrOverlappingSavedPeriodsAreIgnored() {
        assertNull(decodeSleepPeriods(null))
        assertNull(decodeSleepPeriods("bad history"))
        assertNull(decodeSleepPeriods("10:20,15:30"))
        assertNull(decodeSleepPeriods("20:10"))
    }

    @Test fun intervalFollowsTimeZoneAndFormatLocaleChanges() {
        val previousZone = TimeZone.getDefault()
        val previousFormat = Locale.getDefault(Locale.Category.FORMAT)
        val period = SleepPeriod(screenOff.time, wake.time)
        fun expected(): String {
            val fmt = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withZone(ZoneId.systemDefault())
            return "${fmt.format(Instant.ofEpochMilli(period.bedtime))} – ${fmt.format(Instant.ofEpochMilli(period.wakeTime))}"
        }
        try {
            val cases = listOf(
                Locale.US to "UTC",
                Locale.US to "Asia/Kolkata",
                Locale.FRANCE to "Asia/Kolkata",
                Locale.FRANCE to "UTC",
            )
            for ((locale, zoneId) in cases) {
                Locale.setDefault(Locale.Category.FORMAT, locale)
                TimeZone.setDefault(TimeZone.getTimeZone(zoneId))
                assertEquals(expected(), period.interval)
                assertEquals(expected(), period.interval)
            }
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, previousFormat)
            TimeZone.setDefault(previousZone)
        }
    }

    private fun estimate(events: Sequence<SleepEvent>, now: String = "2026-11-25T08:00:00Z") =
        estimateSleep(events, day, schedule, zone, Instant.parse(now).toEpochMilli())

    private fun event(time: String, signal: SleepSignal) = SleepEvent(Instant.parse(time).toEpochMilli(), signal)
}
