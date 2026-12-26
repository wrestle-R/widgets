package com.widgets.gallery

import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.TextView
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp")
class GalleryPreviewTest {
    private fun views(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) repeat(view.childCount) { yieldAll(views(view.getChildAt(it))) }
    }

    @Test fun previewsLoadBeforeTheirFirstVisibleFrame() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            UnlockRefresh.enqueue(activity).get(15, TimeUnit.SECONDS)
            val main = shadowOf(Looper.getMainLooper())
            main.idle()
            val root = activity.window.decorView
            views(root).first { it is TextView && it.text.toString() == "Widgets" && it.isClickable }.performClick()
            main.idle()
            root.viewTreeObserver.dispatchOnPreDraw()
            assertTrue(root.height > 0)
            val strip = views(root).filterIsInstance<HorizontalScrollView>().first()
            val previews = views(strip).filterIsInstance<ImageView>().toList()
            assertTrue(previews.first().getGlobalVisibleRect(Rect()))
            assertNotNull(previews.first().drawable)
            assertNull(previews.last().drawable)
            strip.scrollTo(strip.getChildAt(0).width, 0)
            root.viewTreeObserver.dispatchOnPreDraw()
            assertTrue(previews.last().getGlobalVisibleRect(Rect()))
            assertNotNull(previews.last().drawable)
        }
    }
}
