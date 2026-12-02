package com.widgets.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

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

    private fun estimate(events: Sequence<SleepEvent>, now: String = "2026-11-25T08:00:00Z") =
        estimateSleep(events, day, schedule, zone, Instant.parse(now).toEpochMilli())

    private fun event(time: String, signal: SleepSignal) = SleepEvent(Instant.parse(time).toEpochMilli(), signal)
}
