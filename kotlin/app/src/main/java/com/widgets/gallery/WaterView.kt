package com.widgets.gallery

import android.content.Context
import android.graphics.Canvas
import android.view.View

internal class WaterView(context: Context, private val water: Water, private val pour: Pour?,
                         private val change: (Boolean) -> Unit) : View(context) {
    private var pendingUndo = false

    init {
        // The adjacent native buttons provide independent keyboard and TalkBack actions.
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        val side = minOf(width, height).toFloat()
        val x = (event.x - (width - side) / 2) / side
        val hit = x in .37f..1f && event.y in 0f..(side * .25f)
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                if (!hit) return false
                pendingUndo = x < .56f
            }
            android.view.MotionEvent.ACTION_UP -> if (hit && pendingUndo == (x < .56f)) performClick()
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        change(pendingUndo)
        return true
    }

    override fun onDraw(canvas: Canvas) {
        val size = minOf(width, height).toFloat()
        canvas.translate((width-size)/2, 0f)
        WaterArt(canvas, size, size, "ocean", water, Appearance(light = true), pour).draw()
        if (pour != null && pour.progress() < 1f) postInvalidateOnAnimation()
    }
}
