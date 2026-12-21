package com.widgets.gallery

import android.app.AppOpsManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.Process
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.io.File
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h850dp-night-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DashboardRenderTest {
    private fun views(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) repeat(view.childCount) { yieldAll(views(view.getChildAt(it))) }
    }

    @Test fun renderWeeklyDashboardFixtures() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.getSystemService(AppOpsManager::class.java)).setMode(
            AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName, AppOpsManager.MODE_ALLOWED
        )
        val days = historyDates(LocalDate.now(), 7)
        val pours = listOf(6, 5, 8, 7, 4, 9, 5)
        val history = days.mapIndexed { index, date ->
            app.getSharedPreferences("water", Context.MODE_PRIVATE).edit()
                .putString("day.$date", List(pours[index]) { "250" }.joinToString(",")).apply()
            HistoryDay(date, listOf(460, 409, 505, 320, 417, 512, 465)[index],
                listOf(25, 15, 39, 8, 22, 17, 14)[index], Reading.sample.buckets[index],
                awayMinutes = listOf(322, 244, 361, 173, 403, 387, 438)[index])
        }
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            UnlockRefresh.enqueue(activity).get(15, TimeUnit.SECONDS)
            shadowOf(Looper.getMainLooper()).idle()
            // Replace only the reading snapshot. The real activity handles layout and navigation.
            fun fixture(name: String, data: Any) {
                MainActivity::class.java.getDeclaredField(name).apply {
                    isAccessible = true
                    set(activity, data)
                }
            }
            fixture("history", history)
            fixture("reading", activity.sample(WidgetKind.Unlocks))
            fixture("sleepReading", activity.sample(WidgetKind.Sleep))
            fixture("awayReading", activity.sample(WidgetKind.Away))
            fixture("feedReading", activity.sample(WidgetKind.Feed).copy(label = "Tracking off"))
            val root = activity.window.decorView
            val output = File("build/widget-matrix").apply { mkdirs() }
            fun capture(name: String) {
                shadowOf(Looper.getMainLooper()).idle()
                val density = activity.resources.displayMetrics.density
                fun exact(dp: Int) = View.MeasureSpec.makeMeasureSpec((dp * density).toInt(), View.MeasureSpec.EXACTLY)
                root.measure(exact(400), exact(850))
                root.layout(0, 0, root.measuredWidth, root.measuredHeight)
                val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
                root.draw(Canvas(bitmap))
                File(output, "Fixture-$name.png").outputStream().use {
                    assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
                bitmap.recycle()
            }
            views(root).first { it is TextView && it.text.toString() == "Dashboard" }.performClick()
            capture("Home")
            for (kind in WidgetKind.entries) {
                views(root).first { it.contentDescription?.startsWith("${kind.title},") == true }.performClick()
                assertTrue(views(root).any { it is HistoryChart })
                capture(kind.name)
                views(root).first { it.contentDescription == "Back to Today" }.performClick()
            }
        }
    }
}
