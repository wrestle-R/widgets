package com.widgets.gallery

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View

internal class HistoryChart(
    context: Context,
    private val values: List<Int?>,
    private val selected: Int,
    private val ink: Int,
    private val muted: Int,
    private val selection: Int,
    private val chooseDay: (Int) -> Unit,
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val peak = (values.filterNotNull().maxOrNull() ?: 0).coerceAtLeast(1)

    override fun onDraw(canvas: Canvas) {
        val slot = width.toFloat() / values.size
        val bar = minOf(slot * .72f, 22 * resources.displayMetrics.density)
        val floor = height * .94f
        val chartHeight = height * .78f
        val pixel = resources.displayMetrics.density
        paint.color = selection
        canvas.drawRect(slot * selected, 0f, slot * (selected + 1), height.toFloat(), paint)
        values.forEachIndexed { index, value ->
            if (value == null) return@forEachIndexed
            val x = slot * (index + .5f)
            val barHeight = (chartHeight * value / peak).coerceAtLeast(2 * pixel)
            paint.color = if (index == selected) ink else muted
            val radius = minOf(bar / 2, 3 * pixel)
            canvas.drawRoundRect(x - bar / 2, floor - barHeight, x + bar / 2, floor, radius, radius, paint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean = when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> true
        MotionEvent.ACTION_UP -> {
            performClick()
            chooseDay((event.x / width * values.size).toInt().coerceIn(values.indices))
            true
        }
        else -> super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
