package com.widgets.gallery

import android.app.AppOpsManager
import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.Context
import android.os.Process
import android.widget.ImageView
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class UnlockRefreshTest {
    @Test fun weeklyRefreshPreservesOlderHistoryAndUnknownDays() {
        val app = RuntimeEnvironment.getApplication()
        val ops = shadowOf(app.getSystemService(AppOpsManager::class.java))
        ops.setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName, AppOpsManager.MODE_ALLOWED)
        val day = LocalDate.now()
        val saved = app.getSharedPreferences("daily_history", Context.MODE_PRIVATE)
        saved.edit()
            .putInt("unlocks.${day.minusDays(89)}", 35)
            .putInt("unlocks.${day.minusDays(7)}", 42)
            .putInt("unlocks.${day.minusDays(6)}", 13)
            .putInt("unlocks.${day.minusDays(2)}", 0)
            .putInt("unlocks.$day", 9)
            .apply()

        val reading = DailyHistory.capture(app).unlocks
        assertEquals(listOf(13, null, null, null, 0, null, 9), reading.buckets)
        val history = DailyHistory.read(app, day, HISTORY_DAYS)
        assertEquals(35, history.first().unlocks)
        assertEquals(42, history[HISTORY_DAYS - 8].unlocks)
        assertEquals(9, history.last().unlocks)

        val midnight = Readings.read(app, day, day.atStartOfDay(ZoneId.of("UTC")).toInstant(), ZoneId.of("UTC"))
        assertEquals(listOf(13, null, null, null, 0, null, 0), midnight.buckets)
    }

    @Test fun unchangedWidgetDoesNotHideAStaleSiblingAfterPermissionChange() {
        val app = RuntimeEnvironment.getApplication()
        val widgets = shadowOf(AppWidgetManager.getInstance(app))
        for (id in 1..3) widgets.bindAppWidgetId(id, WidgetKind.Unlocks.component(app))
        val ids = WidgetKind.Unlocks.ids(app)
        val ops = shadowOf(app.getSystemService(AppOpsManager::class.java))
        fun access(mode: Int) = ops.setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName, mode)
        fun refresh(targets: IntArray) = UnlockRefresh.enqueue(app, targets).get(10, TimeUnit.SECONDS)
        fun art(id: Int) = widgets.getViewFor(id).findViewById<ImageView>(R.id.widget_art)

        access(AppOpsManager.MODE_ALLOWED)
        refresh(ids)
        val original = Readings.read(app).accessibilityLabel
        access(AppOpsManager.MODE_IGNORED)
        refresh(intArrayOf(ids.first()))
        val denied = Readings.read(app).accessibilityLabel
        assertTrue(original != denied)
        assertEquals(denied, art(ids.first()).contentDescription)
        assertEquals(original, art(ids.last()).contentDescription)

        refresh(ids)
        for (id in ids) {
            assertEquals(denied, art(id).contentDescription)
            assertTrue(art(id).performClick())
            val intent = shadowOf(app).nextStartedActivity
            assertEquals(EDIT_WIDGET, intent.action)
            assertEquals(id, intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1))
        }
    }
}
