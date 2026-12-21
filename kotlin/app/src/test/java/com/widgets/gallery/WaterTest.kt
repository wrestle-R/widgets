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

    @Test fun undoRemovesTheActualLastServing() {
        Drinks.change(context, false, day)
        Drinks.configure(context, 1500, 350)
        Drinks.change(context, false, day)
        assertEquals(600, Drinks.today(context, day).ml)
        assertEquals(Water(250, 1500, 350), Drinks.change(context, true, day)?.after)
        assertEquals(0, Drinks.change(context, true, day)?.after?.ml)
        assertNull(Drinks.change(context, true, day))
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
