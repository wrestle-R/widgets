package com.widgets.gallery

import android.content.Context
import android.graphics.Canvas
import android.view.View

internal class WaterView(context: Context, private val water: Water, private val pour: Pour?) : View(context) {
    override fun onDraw(canvas: Canvas) {
        val size = minOf(width, height).toFloat()
        canvas.translate((width-size)/2, 0f)
        WaterArt(canvas, size, size, "ocean", water, Appearance(), pour).draw()
        if (pour != null && pour.progress() < 1f) postInvalidateOnAnimation()
    }
}
