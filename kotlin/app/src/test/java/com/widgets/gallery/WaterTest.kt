package com.widgets.gallery

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WaterTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val day = LocalDate.of(2026, 12, 20)

    @Test fun historyAndUndoSkipInvalidEntriesButKeepRecordedZeroDays() {
        context.getSharedPreferences("water", android.content.Context.MODE_PRIVATE).edit()
            .putString("day.$day", "100,,broken,250,9999999999999,")
            .putString("day.${day.minusDays(1)}", "")
            .apply()
        assertEquals(350, Drinks.today(context, day).ml)
        assertEquals(listOf(350, 0, null), Drinks.log(context, day).recent(3).map { it.value })
        assertEquals(100, Drinks.change(context, true, day)?.after?.ml)
        assertEquals(100, Drinks.today(context, day).ml)
        assertEquals(0, Drinks.change(context, true, day)?.after?.ml)
        assertEquals(listOf(0, 0, null), Drinks.log(context, day).recent(3).map { it.value })
    }

    @Test fun undoRemovesTheActualLastServing() {
        Drinks.change(context, false, day)
        Drinks.configure(context, 1500, 350)
        Drinks.change(context, false, day)
        assertEquals(600, Drinks.today(context, day).ml)
        assertEquals(Water(250, 1500, 350), Drinks.change(context, true, day)?.after)
        assertEquals(0, Drinks.change(context, true, day)?.after?.ml)
        assertNull(Drinks.change(context, true, day))
    }

    @Test fun retargetsFromTheDisplayedLevelWithoutChangingTheLedger() {
        val first = Drinks.change(context, false, day)!!
        val next = Drinks.change(context, false, day)!!
        assertEquals(first.level(0f), next.level(0f), 0.01f)
        val undo = Drinks.change(context, true, day)!!
        assertEquals(next.level(0f), undo.level(0f), 0.01f)
        assertEquals(250f, undo.level(1f), 0.01f)
        assertEquals(250, Drinks.today(context, day).ml)
    }

    @Test fun staleFinalCallbacksCompleteButCannotInterruptANewerUndo() {
        val first = Drinks.change(context, false, day)!!
        val second = Drinks.change(context, false, day)!!
        val undo = Drinks.change(context, true, day)!!
        val frames = mutableListOf<Int>()
        var completed = 0
        fun finish(pour: Pour) = Drinks.finishAnimation(pour, { frames.add(pour.after.ml) }, { completed++ })
        // Replay pending callbacks while the undo still owns the launcher.
        finish(first)
        finish(second)
        assertTrue(frames.isEmpty())
        assertEquals(2, completed)
        finish(undo)
        assertEquals(listOf(250), frames)
        assertEquals(3, completed)
    }

    @Test fun delayedMidnightRefreshUsesTheNewLocalDayAcrossDst() {
        val zone = java.time.ZoneId.of("America/New_York")
        val clock = java.time.Clock.fixed(java.time.Instant.parse("2026-03-08T05:05:00Z"), zone)
        val before = LocalDate.now(clock)
        Drinks.change(context, false, before)
        val alarm = Drinks.nextMidnight(clock)
        assertEquals(java.time.Instant.parse("2026-03-09T04:00:00Z"), alarm)
        val after = LocalDate.now(java.time.Clock.fixed(alarm.plusSeconds(900), zone))
        assertEquals(0, Drinks.today(context, after).ml)
        assertEquals(250, Drinks.today(context, before).ml)
    }

    @Test fun midnightStartsEmptyWithoutLosingYesterday() {
        val tomorrow = day.plusDays(1)
        repeat(7) { Drinks.change(context, false, day) }
        assertTrue(Drinks.change(context, false, day)!!.celebrate)
        assertFalse(Drinks.change(context, false, day)!!.celebrate)
        assertNull(Drinks.change(context, true, tomorrow))
        assertEquals(listOf(0, 2250, null), Drinks.log(context, tomorrow).recent(3).map { it.value })
    }
}
