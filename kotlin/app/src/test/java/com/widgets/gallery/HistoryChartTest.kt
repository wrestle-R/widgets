package com.widgets.gallery

import android.app.Application
import android.view.MotionEvent
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class HistoryChartTest {
    @Test fun scrubbingOnlyUpdatesWhenTheDayChangesAndStillClicksOnRelease() {
        val chart = HistoryChart(RuntimeEnvironment.getApplication(), 0, 0, 0)
        chart.layout(0, 0, 1000, 300)
        val values = listOf(2, null, 0)
        val dates = List(3) { LocalDate.of(2026, 1, 1).plusDays(it.toLong()) }
        val selections = mutableListOf<Int>()
        var clicks = 0
        chart.setOnClickListener { clicks++ }
        chart.onDaySelected = {
            selections.add(it)
            chart.show(values, dates, it)
        }
        chart.show(values, dates, 0)
        fun touch(action: Int, x: Float) {
            val event = MotionEvent.obtain(0, 0, action, x, 100f, 0)
            try { chart.onTouchEvent(event) } finally { event.recycle() }
        }
        touch(MotionEvent.ACTION_DOWN, 100f)
        for (x in listOf(150f, 550f, 560f, 1100f, 570f)) touch(MotionEvent.ACTION_MOVE, x)
        touch(MotionEvent.ACTION_UP, 570f)
        assertEquals(listOf(1, 2, 1), selections)
        assertEquals(1, clicks)

        touch(MotionEvent.ACTION_DOWN, 100f)
        touch(MotionEvent.ACTION_UP, 100f)
        assertEquals(listOf(1, 2, 1, 0), selections)
        assertEquals(2, clicks)
    }
}
