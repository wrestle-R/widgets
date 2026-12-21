package com.widgets.gallery

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Looper
import android.os.Process
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp")
class CompactActivityTest {
    @Test fun waterActionsStayInsideTheWaterDashboard() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            refresh(activity)
            assertEquals(null, find(activity, "+ 250 ml"))
            assertEquals(null, find(activity, "Undo"))
            click(activity, "Water Drink,")
            assertNotNull(find(activity, "Last 7 days"))
            assertEquals(1, views(activity.window.decorView).count { it is TextView && it.text.toString() == "+ 250 ml" })
            click(activity, "+ 250 ml")
            assertEquals(250, Drinks.today(activity).ml)
            click(activity, "Undo")
            assertEquals(0, Drinks.today(activity).ml)
            click(activity, "Back to Today")
            assertEquals(null, find(activity, "+ 250 ml"))
        }
    }

    @Test fun homeFitsAllFourEntriesWithReadableAndroidTouchTargets() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            refresh(activity)
            assertHomeFits(activity)
        }
    }

    @Test fun homeKeepsAllEntriesOnScreenAtLargeText() {
        val config = RuntimeEnvironment.getApplication().resources.configuration
        val fontScale = config.fontScale
        RuntimeEnvironment.setFontScale(1.75f)
        try {
            Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
                val activity = controller.get()
                refresh(activity)
                assertHomeFits(activity)
            }
        } finally {
            RuntimeEnvironment.setFontScale(fontScale)
        }
    }

    @Test fun dashboardShowsHistoryBeforeSetupAndDropsPermissionPromptOnResume() {
        val context = RuntimeEnvironment.getApplication()
        val ops = shadowOf(context.getSystemService(AppOpsManager::class.java))
        fun mode(value: Int) = ops.setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName, value)
        mode(AppOpsManager.MODE_IGNORED)
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            refresh(activity)
            assertEquals(null, find(activity, "Edit dashboard"))
            click(activity, "Sleep,")
            assertNotNull(find(activity, "Open Usage Access"))
            assertNotNull(find(activity, "Allow Usage Access for Widgets to estimate sleep."))
            assertNotNull(find(activity, "Last 7 days"))
            assertTrue(views(activity.window.decorView).any { it is HistoryChart })
            controller.pause()
            mode(AppOpsManager.MODE_ALLOWED)
            controller.resume()
            assertEquals(null, find(activity, "Open Usage Access"))
            assertEquals(null, find(activity, "Allow Usage Access for Widgets to estimate sleep."))
            assertNotNull(find(activity, "Add widget"))
        }
    }

    @Test fun missingAccessLeadsFromTheLogDirectlyToAndroidSettings() {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context.getSystemService(AppOpsManager::class.java)).setMode(
            AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName, AppOpsManager.MODE_IGNORED
        )
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            refresh(activity)
            click(activity, "App Unlocks,")
            click(activity, "Tracking options")
            click(activity, "Log")
            assertNotNull(find(activity, "No readings yet"))
            assertFalse(views(activity.window.decorView).any { it is HistoryChart })
            click(activity, "Open Usage Access")
            assertEquals(Settings.ACTION_USAGE_ACCESS_SETTINGS, shadowOf(activity).nextStartedActivity.action)
        }
    }

    @Test fun populatedLogShowsSevenRowsWithZerosAndGapsBeforeOpeningTheChart() {
        val today = LocalDate.now()
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("daily_history", Context.MODE_PRIVATE)
        prefs.edit().putInt("unlocks.$today", 0).putInt("unlocks.${today.minusDays(2)}", 42).commit()
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            refresh(activity)
            click(activity, "App Unlocks,")
            click(activity, "Tracking options")
            click(activity, "Log")
            val root = layout(activity)
            val formatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
            fun row(offset: Long, value: String) = find(activity, "${today.minusDays(offset).format(formatter)}, $value")
                ?: error("Missing log row for $offset days ago")
            val first = bounds(root, row(0, "0 unlocks"))
            assertTrue(first.top < bounds(root, row(1, "No data")).top)
            assertTrue(bounds(root, row(2, "42 unlocks")).top > first.bottom)
            assertTrue(bounds(root, row(4, "No data")).bottom <= root.height)
            assertNotNull(row(6, "No data"))
            assertFalse(views(root).any { it is HistoryChart })
            click(activity, "Show chart")
            assertTrue(views(root).any { it is HistoryChart })
            click(activity, "Hide chart")
            assertFalse(views(root).any { it is HistoryChart })
        }
    }

    @Test fun customColorDraftSurvivesRecreation() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            refresh(activity)
            click(activity, "Water Drink,")
            click(activity, "Add widget")
            click(activity, "Custom")
            val dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertNotNull(find(activity, "✓ Custom"))
            controller.recreate()
            refresh(controller.get())
            assertNotNull(find(controller.get(), "✓ Custom"))
        }
    }

    @Test fun firstWidgetOpensItsEditorAndBackReturnsToTheFeature() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            refresh(activity)
            click(activity, "Sleep,")
            click(activity, "Add widget")
            assertNotNull(find(activity, "Add to home screen"))
            assertNotNull(find(activity, "Widget theme,"))
            click(activity, "More options")
            assertNotNull(find(activity, "Background opacity"))
            click(activity, "Back to Sleep")
            assertNotNull(find(activity, "Sleep schedule"))
            assertEquals(null, find(activity, "Log"))
            assertTrue(views(activity.window.decorView).any { it is HistoryChart })
        }
    }

    @Test fun awayOpensWideEditorAndLinksToSleep() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            refresh(activity)
            click(activity, "Away,")
            assertNotNull(find(activity, "Screen off since waking"))
            click(activity, "Add widget")
            assertNotNull(find(activity, "Preview size 4 × 2"))
            assertNotNull(find(activity, "Add to home screen"))
            click(activity, "Back to Away")
            click(activity, "Tracking options")
            click(activity, "Sleep,")
            assertNotNull(find(activity, "Sleep schedule"))
        }
    }

    @Test fun directEntryForARemovedWidgetOffersRecovery() {
        val intent = Intent(RuntimeEnvironment.getApplication(), MainActivity::class.java).setAction(EDIT_WIDGET)
        Robolectric.buildActivity(MainActivity::class.java, intent).setup().use { controller ->
            val activity = controller.get()
            assertNotNull(find(activity, "This widget is no longer on your home screen."))
            click(activity, "Back to widgets")
            assertNotNull(find(activity, "Add widget"))
            click(activity, "Back to App Unlocks")
            assertNotNull(find(activity, "Tracking options"))
            assertNotNull(find(activity, "Back to Today"))
        }
    }

    private fun assertHomeFits(activity: MainActivity) {
        val root = layout(activity)
        for (title in listOf("App Unlocks,", "Sleep,", "Away,", "Feed Activity,")) {
            val row = find(activity, title) ?: error("Missing home action $title")
            assertTrue("$title is too small", row.height >= 48 * activity.resources.displayMetrics.density)
            assertTrue("$title is below the fold", bounds(root, row).bottom <= root.height)
        }
    }

    private fun refresh(activity: MainActivity) {
        UnlockRefresh.enqueue(activity).get(10, TimeUnit.SECONDS)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun click(activity: MainActivity, label: String) {
        val view = find(activity, label) ?: error("Missing action $label")
        assertTrue("$label is not clickable", view.performClick())
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun find(activity: MainActivity, label: String): View? =
        views(activity.window.decorView).firstOrNull {
            val description = it.contentDescription?.toString().orEmpty()
            if (label.endsWith(",")) description.startsWith(label)
            else description == label || (it is TextView && it.text.toString() == label)
        }

    private fun views(root: View): Sequence<View> = sequence {
        yield(root)
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) yieldAll(views(root.getChildAt(index)))
        }
    }

    private fun layout(activity: MainActivity): ViewGroup {
        val root = activity.window.decorView as ViewGroup
        val density = activity.resources.displayMetrics.density
        root.measure(View.MeasureSpec.makeMeasureSpec((320 * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((640 * density).toInt(), View.MeasureSpec.EXACTLY))
        root.layout(0, 0, root.measuredWidth, root.measuredHeight)
        return root
    }

    private fun bounds(root: ViewGroup, view: View): Rect = Rect(0, 0, view.width, view.height).also {
        root.offsetDescendantRectToMyCoords(view, it)
    }
}
