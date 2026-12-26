package com.widgets.gallery

import android.appwidget.AppWidgetManager
import android.os.Bundle
import android.util.SizeF
import android.widget.FrameLayout
import android.widget.RemoteViews
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OrientationViewsTest {
    private fun renders(options: Bundle): List<SizeF> {
        val sizes = mutableListOf<SizeF>()
        val context = RuntimeEnvironment.getApplication()
        val views = orientationViews(options) { size ->
            sizes.add(size)
            RemoteViews(context.packageName, R.layout.widget).apply {
                setContentDescription(R.id.widget_art, size.toString())
            }
        }
        val original = RuntimeEnvironment.getQualifiers()
        try {
            for ((orientation, expected) in listOf("+port" to sizes.last(), "+land" to sizes.first())) {
                RuntimeEnvironment.setQualifiers(orientation)
                val view = views.apply(context, FrameLayout(context))
                assertEquals(expected.toString(), view.contentDescription)
            }
        } finally {
            RuntimeEnvironment.setQualifiers(original)
        }
        return sizes
    }

    @Test fun missingAndFixedDimensionsDrawOnlyOnce() {
        assertEquals(listOf(SizeF(64f, 64f)), renders(Bundle()))
        val fixed = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 120)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 120)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 60)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 60)
        }
        assertEquals(listOf(SizeF(120f, 60f)), renders(fixed))
    }

    @Test fun changingDimensionsKeepDistinctLandscapeAndPortraitArtwork() {
        val options = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 72)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 144)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 64)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 132)
        }
        assertEquals(listOf(SizeF(144f, 64f), SizeF(72f, 132f)), renders(options))
    }
}
